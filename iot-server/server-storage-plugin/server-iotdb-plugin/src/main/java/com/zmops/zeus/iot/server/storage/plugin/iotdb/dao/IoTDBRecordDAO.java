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

import com.zmops.zeus.iot.server.client.request.InsertRequest;
import com.zmops.zeus.iot.server.core.analysis.manual.history.History;
import com.zmops.zeus.iot.server.core.analysis.manual.history.StrHistory;
import com.zmops.zeus.iot.server.core.analysis.manual.history.TextHistory;
import com.zmops.zeus.iot.server.core.analysis.manual.history.UIntHistory;
import com.zmops.zeus.iot.server.core.analysis.record.Record;
import com.zmops.zeus.iot.server.core.storage.IRecordDAO;
import com.zmops.zeus.iot.server.core.storage.model.Model;
import com.zmops.zeus.iot.server.storage.plugin.iotdb.IoTDBTable;

import java.io.IOException;

/**
 * Converts Zeus history records into IoTDB table-model rows.
 */
public class IoTDBRecordDAO implements IRecordDAO {

    @Override
    public InsertRequest prepareBatchInsert(Model model, Record record) throws IOException {
        if (model == null) {
            throw new IOException("Model must not be null");
        }
        if (record == null) {
            throw new IOException("Record must not be null");
        }
        IoTDBTable table = IoTDBTable.fromModelName(model.getName());
        if (table == null) {
            throw new IOException("Unsupported IoTDB history model: " + model.getName());
        }

        return prepareExport(table, record, requireItemId(record.getItemid()));
    }

    /** Export item ids are unsigned and may exceed the upstream Integer property. */
    public IoTDBInsertRequest prepareExport(IoTDBTable table, Record record, String itemId) throws IOException {
        if (itemId == null || !itemId.matches("[0-9]{1,20}")) {
            throw new IOException("Invalid itemid");
        }
        switch (table) {
            case HISTORY:
                History history = require(record, History.class);
                return new IoTDBInsertRequest(table, requireClock(history.getClock()), requireDeviceId(history.getDeviceId()),
                        itemId, parseDouble(history.getValue()));
            case HISTORY_UINT:
                UIntHistory uintHistory = require(record, UIntHistory.class);
                return new IoTDBInsertRequest(table, requireClock(uintHistory.getClock()), requireDeviceId(uintHistory.getDeviceId()),
                        itemId, parseUnsigned(uintHistory.getValue()));
            case HISTORY_STR:
                StrHistory strHistory = require(record, StrHistory.class);
                return new IoTDBInsertRequest(table, requireClock(strHistory.getClock()), requireDeviceId(strHistory.getDeviceId()),
                        itemId, requireValue(strHistory.getValue()));
            case HISTORY_TEXT:
                TextHistory textHistory = require(record, TextHistory.class);
                return new IoTDBInsertRequest(table, requireClock(textHistory.getClock()), requireDeviceId(textHistory.getDeviceId()),
                        itemId, requireValue(textHistory.getValue()));
            default:
                throw new IOException("Unsupported IoTDB history model: " + table);
        }
    }

    private static <T> T require(Record record, Class<T> type) throws IOException {
        if (!type.isInstance(record)) {
            throw new IOException("Record " + record.getClass().getName() + " does not match model type " + type.getSimpleName());
        }
        return type.cast(record);
    }

    private static long requireClock(Long clock) throws IOException {
        if (clock == null) {
            throw new IOException("Record clock must not be null");
        }
        return clock;
    }

    private static String requireDeviceId(String deviceId) throws IOException {
        if (deviceId == null) {
            throw new IOException("Record deviceId must not be null");
        }
        return deviceId;
    }

    private static String requireItemId(Integer itemId) throws IOException {
        if (itemId == null) {
            throw new IOException("Record itemid must not be null");
        }
        return String.valueOf(itemId);
    }

    private static String requireValue(String value) throws IOException {
        if (value == null) {
            throw new IOException("Record value must not be null");
        }
        return value;
    }

    private static Double parseDouble(String value) throws IOException {
        requireValue(value);
        try {
            return Double.valueOf(value.trim());
        } catch (NumberFormatException e) {
            throw new IOException("Invalid double history value: " + value, e);
        }
    }

    // The legacy INT64 field remains numeric. Preserve larger counters separately.
    private static Object parseUnsigned(String value) throws IOException {
        requireValue(value);
        try {
            String digits = value.trim();
            if (!digits.matches("[0-9]+")) {
                throw new NumberFormatException("Expected unsigned digits");
            }
            long n = Long.parseUnsignedLong(digits);
            if (n < 0) {
                return Long.toUnsignedString(n);
            }
            return n;
        } catch (NumberFormatException e) {
            throw new IOException("Invalid integer history value: " + value, e);
        }
    }
}
