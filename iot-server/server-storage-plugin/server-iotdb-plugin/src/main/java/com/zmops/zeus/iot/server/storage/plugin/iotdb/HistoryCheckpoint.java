/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.zmops.zeus.iot.server.storage.plugin.iotdb;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;

/** One reader owns the directory. Only bytes preceding a committed newline identify a generation. */
final class HistoryCheckpoint {
    private static final int SAMPLE_SIZE = 4096;
    private final Path path;

    private HistoryCheckpoint(Path directory, String identity) {
        UUID key = UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8));
        path = directory.resolve(key + ".offset");
    }

    static HistoryCheckpoint resolve(Path directory, Path file, Object fileKey) throws IOException {
        if (fileKey != null) {
            // The same device/inode follows a rename to .old. JDK 8 timestamps can change on append.
            return new HistoryCheckpoint(directory, "file:" + fileKey);
        }

        // Some providers (including Windows on JDK 8) only give us the path.
        // Transfer the active marker before either file can overwrite it, in either scan order.
        String name = file.getFileName().toString();
        boolean rotated = name.endsWith(".old");
        Path active = file.toAbsolutePath().normalize().resolveSibling(rotated
                ? name.substring(0, name.length() - 4) : name);
        Path old = active.resolveSibling(active.getFileName() + ".old");
        HistoryCheckpoint live = new HistoryCheckpoint(directory, "path:" + active);
        HistoryCheckpoint previous = new HistoryCheckpoint(directory, "path:" + old);
        if (Files.exists(live.path) && Files.isRegularFile(old)) {
            try (FileChannel channel = FileChannel.open(old)) {
                // Consecutive generations may have the same bytes. Prefer the active
                // marker if it now matches only the rotated file.
                if (live.resume(channel) > 0 && (previous.resume(channel) == 0 || !live.matches(active))) {
                    Files.move(live.path, previous.path, StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
        return rotated ? previous : live;
    }

    private boolean matches(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            return false;
        }
        try (FileChannel channel = FileChannel.open(file)) {
            return resume(channel) > 0;
        }
    }

    long resume(FileChannel channel) throws IOException {
        if (!Files.exists(path)) {
            return 0;
        }
        String saved = new String(Files.readAllBytes(path), StandardCharsets.US_ASCII);
        long offset = Long.parseLong(saved.substring(0, saved.indexOf(':')));
        // Check even at EOF. A truncated file can grow back to exactly the same size between polls.
        return offset > 0 && offset <= channel.size() && saved.equals(marker(channel, offset)) ? offset : 0;
    }

    String marker(FileChannel channel, long offset) throws IOException {
        // Bound the work per poll while checking both the start and end of the acknowledged prefix.
        int length = (int) Math.min(offset, 2 * SAMPLE_SIZE);
        ByteBuffer sample = ByteBuffer.allocate(length);
        sample.limit(Math.min(length, SAMPLE_SIZE));
        readSample(channel, sample, 0);
        sample.limit(length);
        readSample(channel, sample, offset - length);
        return offset + ":" + UUID.nameUUIDFromBytes(sample.array());
    }

    private static void readSample(FileChannel channel, ByteBuffer sample, long base) throws IOException {
        while (sample.hasRemaining()) {
            if (channel.read(sample, base + sample.position()) < 0) {
                throw new EOFException("History export truncated during read");
            }
        }
    }

    void commit(String marker) throws IOException {
        Path tmp = Files.createTempFile(path.getParent(), "history-", ".tmp");
        try {
            Files.write(tmp, marker.getBytes(StandardCharsets.US_ASCII));
            Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
