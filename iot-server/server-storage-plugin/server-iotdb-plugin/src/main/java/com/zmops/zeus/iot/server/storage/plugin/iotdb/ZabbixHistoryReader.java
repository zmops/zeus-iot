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

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zmops.zeus.iot.server.client.request.PrepareRequest;
import com.zmops.zeus.iot.server.core.analysis.manual.history.History;
import com.zmops.zeus.iot.server.core.analysis.manual.history.StrHistory;
import com.zmops.zeus.iot.server.core.analysis.manual.history.TextHistory;
import com.zmops.zeus.iot.server.core.analysis.manual.history.UIntHistory;
import com.zmops.zeus.iot.server.core.analysis.record.Record;
import com.zmops.zeus.iot.server.storage.plugin.iotdb.dao.IoTDBBatchProcessor;
import com.zmops.zeus.iot.server.storage.plugin.iotdb.dao.IoTDBRecordDAO;
import lombok.extern.slf4j.Slf4j;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Zabbix history exports remain the replay source until each Tablet is acknowledged. */
@Slf4j
final class ZabbixHistoryReader implements AutoCloseable {
    private final Path directory;
    private final Path checkpoints;
    private final IoTDBWriter writer;
    private final IoTDBRecordDAO records = new IoTDBRecordDAO();
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "iotdb-zabbix-history");
        t.setDaemon(true);
        return t;
    });

    ZabbixHistoryReader(Path directory, Path checkpoints, IoTDBWriter writer) {
        this.directory = directory;
        this.checkpoints = checkpoints;
        this.writer = writer;
    }

    void start() throws IOException {
        if (!Files.isDirectory(directory) || !Files.isReadable(directory)) {
            throw new IOException("Zabbix export directory is not readable: " + directory);
        }
        Files.createDirectories(checkpoints);
        if (!Files.isWritable(checkpoints)) {
            throw new IOException("Checkpoint directory is not writable: " + checkpoints);
        }
        executor.scheduleWithFixedDelay(this::poll, 0, 1, TimeUnit.SECONDS);
    }

    private void poll() {
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "history-*.ndjson*")) {
            for (Path path : files) {
                if (executor.isShutdown()) {
                    break;
                }
                String name = path.getFileName().toString();
                if (!name.endsWith(".ndjson") && !name.endsWith(".ndjson.old")) {
                    continue;
                }
                try {
                    // Drain backlogs fairly without imposing a 1,000 rows/s ceiling.
                    for (int i = 0; i < 16 && !executor.isShutdown(); i++) {
                        if (readBatch(path) < 1000) {
                            break;
                        }
                    }
                } catch (Exception ex) {
                    log.error("Failed to import {}. Will replay from the last checkpoint", path, ex);
                }
            }
        } catch (Exception ex) {
            log.error("Cannot list Zabbix history exports in {}", directory, ex);
        }
    }

    // Single consumer. Do not checkpoint a partial line or a failed write.
    int readBatch(Path file) throws IOException {
        BasicFileAttributes attr = Files.readAttributes(file, BasicFileAttributes.class);
        List<PrepareRequest> rows = new ArrayList<>();
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ);
             InputStream in = new BufferedInputStream(java.nio.channels.Channels.newInputStream(channel))) {
            BasicFileAttributes current = Files.readAttributes(file, BasicFileAttributes.class);
            if (!java.util.Objects.equals(current.fileKey(), attr.fileKey())) {
                return 0; // Rotated between stat and open.
            }
            HistoryCheckpoint checkpoint = HistoryCheckpoint.resolve(checkpoints, file, current.fileKey());
            long offset = checkpoint.resume(channel);
            if (channel.size() == offset) {
                return 0;
            }
            long end = offset;
            channel.position(offset);
            ByteArrayOutputStream line = new ByteArrayOutputStream();
            int ch;
            while (rows.size() < 1000 && end - offset < 4 * 1024 * 1024 && (ch = in.read()) != -1) {
                if (ch != '\n') {
                    if (line.size() >= 1024 * 1024) {
                        throw new IOException("Oversize history line at offset " + end);
                    }
                    line.write(ch);
                    continue;
                }
                try {
                    PrepareRequest row = parse(new String(line.toByteArray(), StandardCharsets.UTF_8));
                    if (row != null) {
                        rows.add(row);
                    }
                } catch (RuntimeException | IOException badRow) {
                    if (!rows.isEmpty()) {
                        break; // Commit the valid prefix first.
                    }
                    throw new IOException("Invalid history line at offset " + end, badRow);
                }
                end += line.size() + 1L;
                line.reset();
            }
            if (end > offset) {
                String marker = checkpoint.marker(channel, end);
                // A streaming DAO only acknowledges enqueueing. The file requires a successful write.
                if (!rows.isEmpty()) {
                    IoTDBBatchProcessor.flush(writer, rows);
                }
                checkpoint.commit(marker);
            }
        }
        return rows.size();
    }

    private PrepareRequest parse(String line) throws IOException {
        if (line.trim().isEmpty()) {
            return null;
        }
        JsonObject json = JsonParser.parseString(line).getAsJsonObject();
        Record record;
        IoTDBTable table;
        int type = Integer.parseInt(json.get("type").getAsString());
        switch (type) {
            case 0: record = new History(); table = IoTDBTable.HISTORY; break;
            case 1: record = new StrHistory(); table = IoTDBTable.HISTORY_STR; break;
            case 2: record = new TextHistory(); table = IoTDBTable.HISTORY_TEXT; break;
            case 3: record = new UIntHistory(); table = IoTDBTable.HISTORY_UINT; break;
            case 4: record = new TextHistory(); table = IoTDBTable.HISTORY_TEXT; break;
            default:
                log.warn("Skipping unsupported Zabbix history type {}", type);
                return null;
        }
        long seconds = Long.parseLong(json.get("clock").getAsString());
        int ns = json.has("ns") ? Integer.parseInt(json.get("ns").getAsString()) : 0;
        if (ns < 0 || ns >= 1_000_000_000) {
            throw new IOException("Invalid nanoseconds");
        }
        long millis = Math.addExact(Math.multiplyExact(seconds, 1000L), ns / 1_000_000);
        String host = json.getAsJsonObject("host").get("host").getAsString();
        String item = json.get("itemid").getAsString();
        String value = json.get("value").getAsString();
        record.setValue(host, value, millis);
        return records.prepareExport(table, record, item);
    }

    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException ex) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
