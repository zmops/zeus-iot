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

package com.zmops.zeus.iot.server.storage.plugin.iotdb.dao;

import com.zmops.zeus.iot.server.client.request.PrepareRequest;
import com.zmops.zeus.iot.server.core.storage.StorageException;
import com.zmops.zeus.iot.server.storage.plugin.iotdb.IoTDBTable;
import com.zmops.zeus.iot.server.storage.plugin.iotdb.IoTDBWriter;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IoTDBBatchProcessorTest {

    @Test
    void groupsRowsByTableAndKeepsPerTableOrder() {
        CapturingWriter writer = new CapturingWriter();
        IoTDBInsertRequest firstHistory = request(IoTDBTable.HISTORY, 1L);
        IoTDBInsertRequest uint = request(IoTDBTable.HISTORY_UINT, 2L);
        IoTDBInsertRequest secondHistory = request(IoTDBTable.HISTORY, 3L);
        IoTDBInsertRequest str = request(IoTDBTable.HISTORY_STR, 4L);

        IoTDBBatchProcessor.flush(writer, new ArrayList<PrepareRequest>(
                Arrays.asList(firstHistory, uint, secondHistory, str)));

        assertEquals(3, writer.calls.size());
        assertEquals(Arrays.asList(firstHistory, secondHistory), writer.rows.get(IoTDBTable.HISTORY));
        assertEquals(Arrays.asList(uint), writer.rows.get(IoTDBTable.HISTORY_UINT));
        assertEquals(Arrays.asList(str), writer.rows.get(IoTDBTable.HISTORY_STR));
    }

    @Test
    void ignoresForeignPrepareRequests() {
        CapturingWriter writer = new CapturingWriter();
        PrepareRequest foreignRequest = new PrepareRequest() {
        };
        IoTDBInsertRequest history = request(IoTDBTable.HISTORY, 1L);

        IoTDBBatchProcessor.flush(writer, new ArrayList<PrepareRequest>(Arrays.asList(foreignRequest, history)));

        assertEquals(1, writer.calls.size());
        assertEquals(Arrays.asList(history), writer.rows.get(IoTDBTable.HISTORY));
    }

    @Test
    void continuesWithOtherTablesWhenOneWriteFails() {
        CapturingWriter writer = new CapturingWriter();
        writer.failTables.add(IoTDBTable.HISTORY_UINT);
        IoTDBInsertRequest history = request(IoTDBTable.HISTORY, 1L);
        IoTDBInsertRequest uint = request(IoTDBTable.HISTORY_UINT, 2L);
        IoTDBInsertRequest text = request(IoTDBTable.HISTORY_TEXT, 3L);

        assertThrows(IllegalStateException.class, () -> IoTDBBatchProcessor.flush(writer,
                new ArrayList<PrepareRequest>(Arrays.asList(history, uint, text))));

        assertEquals(Arrays.asList(history), writer.rows.get(IoTDBTable.HISTORY));
        assertFalse(writer.rows.containsKey(IoTDBTable.HISTORY_UINT));
        assertEquals(Arrays.asList(text), writer.rows.get(IoTDBTable.HISTORY_TEXT));
    }

    @Test
    void ignoresEmptyBatch() {
        CapturingWriter writer = new CapturingWriter();
        IoTDBBatchProcessor.flush(writer, new ArrayList<PrepareRequest>());
        IoTDBBatchProcessor.flush(writer, null);
        assertTrue(writer.calls.isEmpty());
    }

    private static IoTDBInsertRequest request(IoTDBTable table, long timestamp) {
        Object value;
        switch (table) {
            case HISTORY:
                value = 1.5d;
                break;
            case HISTORY_UINT:
                value = 42L;
                break;
            default:
                value = "value";
                break;
        }
        return new IoTDBInsertRequest(table, timestamp, "device", "1", value);
    }

    private static class CapturingWriter implements IoTDBWriter {

        private final List<IoTDBTable> calls = new ArrayList<>();

        private final Map<IoTDBTable, List<IoTDBInsertRequest>> rows = new EnumMap<>(IoTDBTable.class);

        private final List<IoTDBTable> failTables = new ArrayList<>();

        @Override
        public void write(IoTDBTable table, List<IoTDBInsertRequest> batch) throws StorageException {
            calls.add(table);
            if (failTables.contains(table)) {
                throw new StorageException("write failed");
            }
            rows.put(table, new ArrayList<>(batch));
        }
    }
}
