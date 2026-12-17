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

import com.zmops.zeus.iot.server.core.storage.StorageException;
import com.zmops.zeus.iot.server.storage.plugin.iotdb.dao.IoTDBInsertRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class ZabbixHistoryReaderTest {
    @TempDir Path dir;

    private String line(String value) {
        return "{\"host\":{\"host\":\"车间一\"},\"itemid\":4294967296,\"clock\":1700000000,"
                + "\"ns\":123999999,\"type\":3,\"value\":" + value + "}";
    }

    @Test
    void retriesAfterRestartAndWaitsForNewline() throws Exception {
        Path file = dir.resolve("history-history-syncer-1.ndjson");
        Files.write(file, (line("18446744073709551615") + "\n" + line("5")).getBytes(UTF_8));
        IoTDBWriter offline = (t, rows) -> { throw new StorageException("offline"); };
        try (ZabbixHistoryReader first = new ZabbixHistoryReader(dir, dir, offline)) {
            assertThrows(IllegalStateException.class, () -> first.readBatch(file));
        }
        List<IoTDBInsertRequest> received = new ArrayList<>();
        IoTDBWriter online = (t, rows) -> received.addAll(rows);
        try (ZabbixHistoryReader next = new ZabbixHistoryReader(dir, dir, online)) {
            assertEquals(1, next.readBatch(file));
            assertEquals(0, next.readBatch(file));
            Files.write(file, "\r\n".getBytes(UTF_8), StandardOpenOption.APPEND);
        }
        try (ZabbixHistoryReader restarted = new ZabbixHistoryReader(dir, dir, online)) {
            assertEquals(1, restarted.readBatch(file));
            assertEquals(0, restarted.readBatch(file));
        }
        assertEquals(2, received.size());
        assertEquals("18446744073709551615", received.get(0).getValue());
        assertEquals(1700000000123L, received.get(0).getTimestamp());
        assertEquals("4294967296", received.get(0).getItemId());
        assertEquals("车间一", received.get(0).getDeviceId());
        assertEquals(5L, received.get(1).getValue());
    }

    @Test
    void resumesRotatedFileIndependentlyOfNewExport() throws Exception {
        Path live = dir.resolve("history-2.ndjson");
        Path old = dir.resolve("history-2.ndjson.old");
        List<IoTDBInsertRequest> received = new ArrayList<>();
        IoTDBWriter writer = (table, rows) -> received.addAll(rows);
        for (boolean activeFirst : new boolean[]{true, false}) {
            Files.write(live, (line("1") + "\n").getBytes(UTF_8));
            try (ZabbixHistoryReader first = new ZabbixHistoryReader(dir, dir, writer)) {
                assertEquals(1, first.readBatch(live));
            }
            Files.write(live, (line("2") + "\n").getBytes(UTF_8), StandardOpenOption.APPEND);
            Files.move(live, old, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Files.write(live, (line("3") + "\n").getBytes(UTF_8));
            try (ZabbixHistoryReader next = new ZabbixHistoryReader(dir, dir, writer)) {
                assertEquals(1, next.readBatch(activeFirst ? live : old));
                assertEquals(1, next.readBatch(activeFirst ? old : live));
                assertEquals(0, next.readBatch(live));
                assertEquals(0, next.readBatch(old));
            }
            assertEquals(3, received.size());
            assertEquals(1L, received.get(0).getValue());
            assertEquals(2L, received.get(activeFirst ? 2 : 1).getValue());
            assertEquals(3L, received.get(activeFirst ? 1 : 2).getValue());
            received.clear();
        }
    }

    @Test
    void detectsTruncationEvenWhenFileRegrowsToTheSameSize() throws Exception {
        Path file = dir.resolve("history-3.ndjson");
        List<IoTDBInsertRequest> received = new ArrayList<>();
        try (ZabbixHistoryReader reader = new ZabbixHistoryReader(dir, dir, (table, rows) -> received.addAll(rows))) {
            StringBuilder prefix = new StringBuilder();
            for (int i = 0; i < 100; i++) {
                prefix.append(line("1")).append('\n');
            }
            Files.write(file, (prefix.toString() + line("2") + "\n").getBytes(UTF_8));
            assertEquals(101, reader.readBatch(file));
            Files.write(file, (prefix.toString() + line("3") + "\n").getBytes(UTF_8));
            assertEquals(101, reader.readBatch(file));
            assertEquals(3L, received.get(201).getValue());
            Files.write(file, (line("4") + "\n").getBytes(UTF_8));
            assertEquals(1, reader.readBatch(file));
            assertEquals(4L, received.get(202).getValue());
            assertEquals(0, reader.readBatch(file));
        }
    }

    @Test
    void failedAppendKeepsLastAcknowledgedPosition() throws Exception {
        Path file = dir.resolve("history-4.ndjson");
        List<IoTDBInsertRequest> received = new ArrayList<>();
        IoTDBWriter writer = (table, rows) -> received.addAll(rows);
        Files.write(file, (line("1") + "\n").getBytes(UTF_8));
        try (ZabbixHistoryReader reader = new ZabbixHistoryReader(dir, dir, writer)) {
            assertEquals(1, reader.readBatch(file));
        }
        Files.write(file, (line("2") + "\n").getBytes(UTF_8), StandardOpenOption.APPEND);
        IoTDBWriter offline = (table, rows) -> { throw new StorageException("offline"); };
        try (ZabbixHistoryReader reader = new ZabbixHistoryReader(dir, dir, offline)) {
            assertThrows(IllegalStateException.class, () -> reader.readBatch(file));
        }
        try (ZabbixHistoryReader reader = new ZabbixHistoryReader(dir, dir, writer)) {
            assertEquals(1, reader.readBatch(file));
        }
        assertEquals(2, received.size());
        assertEquals(2L, received.get(1).getValue());
        try (java.util.stream.Stream<Path> files = Files.list(dir)) {
            assertEquals(1, files.filter(p -> p.toString().endsWith(".offset")).count());
        }
    }

    @Test
    void keepsZabbixLogHistoryInHistoryText() throws Exception {
        Path file = dir.resolve("history-log.ndjson");
        String logLine = "{\"host\":{\"host\":\"host\"},\"itemid\":1,\"clock\":1700000000,"
                + "\"ns\":0,\"type\":2,\"value\":\"log entry\"}";
        String textLine = "{\"host\":{\"host\":\"host\"},\"itemid\":2,\"clock\":1700000001,"
                + "\"ns\":0,\"type\":4,\"value\":\"text entry\"}";
        Files.write(file, (logLine + "\n" + textLine + "\n").getBytes(UTF_8));
        List<IoTDBInsertRequest> received = new ArrayList<>();
        try (ZabbixHistoryReader reader = new ZabbixHistoryReader(dir, dir, (table, rows) -> received.addAll(rows))) {
            assertEquals(2, reader.readBatch(file));
            assertEquals(0, reader.readBatch(file));
        }
        assertEquals(2, received.size());
        assertEquals(IoTDBTable.HISTORY_TEXT, received.get(0).getTable());
        assertEquals("log entry", received.get(0).getValue());
        assertEquals(IoTDBTable.HISTORY_TEXT, received.get(1).getTable());
        assertEquals("text entry", received.get(1).getValue());
    }

    @Test
    void invalidCounterDoesNotAdvanceCheckpoint() throws Exception {
        Path file = dir.resolve("history-1.ndjson");
        IoTDBWriter dao = (t, rows) -> fail("invalid row sent");
        try (ZabbixHistoryReader reader = new ZabbixHistoryReader(dir, dir, dao)) {
            for (String value : new String[]{"-1", "18446744073709551616"}) {
                Files.write(file, (line(value) + "\n").getBytes(UTF_8));
                assertThrows(IOException.class, () -> reader.readBatch(file));
                assertThrows(IOException.class, () -> reader.readBatch(file));
            }
        }
    }
}
