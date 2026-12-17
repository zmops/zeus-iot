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

import org.apache.tsfile.enums.ColumnCategory;
import org.apache.tsfile.enums.TSDataType;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class IoTDBTableTest {

    @Test
    void mapsHistoryModelNamesToTables() {
        assertSame(IoTDBTable.HISTORY, IoTDBTable.fromModelName("history"));
        assertSame(IoTDBTable.HISTORY_UINT, IoTDBTable.fromModelName("history_uint"));
        assertSame(IoTDBTable.HISTORY_STR, IoTDBTable.fromModelName("history_str"));
        assertSame(IoTDBTable.HISTORY_TEXT, IoTDBTable.fromModelName("history_text"));
        assertNull(IoTDBTable.fromModelName("history_unknown"));
        assertNull(IoTDBTable.fromModelName(null));
    }

    @Test
    void usesCorrectIoTDBValueTypes() {
        assertEquals(TSDataType.DOUBLE, IoTDBTable.HISTORY.getValueType());
        assertEquals(TSDataType.INT64, IoTDBTable.HISTORY_UINT.getValueType());
        assertEquals(TSDataType.STRING, IoTDBTable.HISTORY_STR.getValueType());
        assertEquals(TSDataType.STRING, IoTDBTable.HISTORY_TEXT.getValueType());
    }

    @Test
    void buildsTableSchemaForTabletModel() {
        assertEquals(Arrays.asList("deviceid", "itemid", "value"), IoTDBTable.HISTORY.columnNames());
        assertEquals(Arrays.asList(TSDataType.STRING, TSDataType.STRING, TSDataType.DOUBLE),
                IoTDBTable.HISTORY.columnTypes());
        assertEquals(Arrays.asList(ColumnCategory.TAG, ColumnCategory.TAG, ColumnCategory.FIELD),
                IoTDBTable.HISTORY.columnCategories());

        assertEquals("CREATE TABLE IF NOT EXISTS history (deviceid STRING TAG, itemid STRING TAG, value DOUBLE FIELD)",
                IoTDBTable.HISTORY.createTableStatement());
        assertEquals("CREATE TABLE IF NOT EXISTS history_uint (deviceid STRING TAG, itemid STRING TAG, value INT64 FIELD)",
                IoTDBTable.HISTORY_UINT.createTableStatement());
        assertEquals("CREATE TABLE IF NOT EXISTS history_str (deviceid STRING TAG, itemid STRING TAG, value STRING FIELD)",
                IoTDBTable.HISTORY_STR.createTableStatement());
        assertEquals("CREATE TABLE IF NOT EXISTS history_text (deviceid STRING TAG, itemid STRING TAG, value STRING FIELD)",
                IoTDBTable.HISTORY_TEXT.createTableStatement());
    }
}
