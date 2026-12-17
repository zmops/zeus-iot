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

import com.zmops.zeus.iot.server.core.analysis.manual.history.History;
import com.zmops.zeus.iot.server.core.analysis.manual.history.StrHistory;
import com.zmops.zeus.iot.server.core.analysis.manual.history.TextHistory;
import com.zmops.zeus.iot.server.core.analysis.manual.history.UIntHistory;
import com.zmops.zeus.iot.server.core.storage.model.Model;
import com.zmops.zeus.iot.server.storage.plugin.iotdb.IoTDBTable;
import org.apache.tsfile.enums.TSDataType;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class IoTDBRecordDAOTest {

    private final IoTDBRecordDAO recordDAO = new IoTDBRecordDAO();

    @Test
    void mapsDoubleHistoryWithEpochMilliseconds() throws Exception {
        History history = new History();
        history.setItemid(101);
        history.setValue("Zabbix server", "12.5", 1700000000123L);

        IoTDBInsertRequest request = (IoTDBInsertRequest) recordDAO.prepareBatchInsert(new Model("history"), history);

        assertEquals(IoTDBTable.HISTORY, request.getTable());
        assertEquals(1700000000123L, request.getTimestamp());
        assertEquals("Zabbix server", request.getDeviceId());
        assertEquals("101", request.getItemId());
        assertEquals(12.5d, request.getValue());
        assertEquals(TSDataType.DOUBLE, request.getValueType());
    }

    @Test
    void mapsUnsignedIntegerHistoryToInt64() throws Exception {
        UIntHistory history = new UIntHistory();
        history.setItemid(102);
        history.setValue("host-1", "9223372036854775807", 1700000000124L);

        IoTDBInsertRequest request = (IoTDBInsertRequest) recordDAO.prepareBatchInsert(new Model("history_uint"), history);

        assertEquals(IoTDBTable.HISTORY_UINT, request.getTable());
        assertEquals(Long.MAX_VALUE, request.getValue());
        assertEquals(TSDataType.INT64, request.getValueType());
    }

    @Test
    void preservesStringAndTextValuesVerbatim() throws Exception {
        String deviceId = "设备 1, room 'A'";
        String value = "hello, \"world\"\nsecond line";

        StrHistory strHistory = new StrHistory();
        strHistory.setItemid(103);
        strHistory.setValue(deviceId, value, 1700000000125L);
        IoTDBInsertRequest strRequest = (IoTDBInsertRequest) recordDAO.prepareBatchInsert(new Model("history_str"), strHistory);
        assertEquals(IoTDBTable.HISTORY_STR, strRequest.getTable());
        assertEquals(deviceId, strRequest.getDeviceId());
        assertEquals(value, strRequest.getValue());
        assertEquals(TSDataType.STRING, strRequest.getValueType());

        TextHistory textHistory = new TextHistory();
        textHistory.setItemid(104);
        textHistory.setValue(deviceId, value, 1700000000126L);
        IoTDBInsertRequest textRequest = (IoTDBInsertRequest) recordDAO.prepareBatchInsert(new Model("history_text"), textHistory);
        assertEquals(IoTDBTable.HISTORY_TEXT, textRequest.getTable());
        assertEquals(value, textRequest.getValue());
        assertEquals(TSDataType.STRING, textRequest.getValueType());
    }

    @Test
    void rejectsInvalidNumericValues() {
        History history = new History();
        history.setItemid(105);
        history.setValue("host-1", "not-a-double", 1700000000127L);
        assertThrows(IOException.class, () -> recordDAO.prepareBatchInsert(new Model("history"), history));

        UIntHistory uintHistory = new UIntHistory();
        uintHistory.setItemid(106);
        uintHistory.setValue("host-1", "1.5", 1700000000128L);
        assertThrows(IOException.class, () -> recordDAO.prepareBatchInsert(new Model("history_uint"), uintHistory));
    }

    @Test
    void rejectsUnknownModelAndMismatchedRecord() {
        History history = new History();
        history.setItemid(107);
        history.setValue("host-1", "1.0", 1700000000129L);
        assertThrows(IOException.class, () -> recordDAO.prepareBatchInsert(new Model("history_other"), history));
        assertThrows(IOException.class, () -> recordDAO.prepareBatchInsert(new Model("history"), new UIntHistory()));
    }

    @Test
    void rejectsMissingRequiredFields() {
        History missingDevice = new History();
        missingDevice.setItemid(108);
        missingDevice.setValue(null, "1.0", 1700000000130L);
        assertThrows(IOException.class, () -> recordDAO.prepareBatchInsert(new Model("history"), missingDevice));

        History missingClock = new History();
        missingClock.setItemid(109);
        missingClock.setValue("host-1", "1.0", null);
        assertThrows(IOException.class, () -> recordDAO.prepareBatchInsert(new Model("history"), missingClock));

        History missingItem = new History();
        missingItem.setValue("host-1", "1.0", 1700000000131L);
        assertThrows(IOException.class, () -> recordDAO.prepareBatchInsert(new Model("history"), missingItem));

        StrHistory missingValue = new StrHistory();
        missingValue.setItemid(110);
        missingValue.setValue("host-1", null, 1700000000132L);
        assertThrows(IOException.class, () -> recordDAO.prepareBatchInsert(new Model("history_str"), missingValue));
    }
}
