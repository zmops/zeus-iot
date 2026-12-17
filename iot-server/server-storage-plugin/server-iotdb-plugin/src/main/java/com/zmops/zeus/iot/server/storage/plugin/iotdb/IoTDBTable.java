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

import java.util.Arrays;
import java.util.List;

/**
 * Maps the four Zeus history streams to IoTDB 2.x table-model tables.
 */
public enum IoTDBTable {

    HISTORY("history", TSDataType.DOUBLE),

    HISTORY_UINT("history_uint", TSDataType.INT64),

    HISTORY_STR("history_str", TSDataType.STRING),

    HISTORY_TEXT("history_text", TSDataType.STRING);

    public static final String DEVICE_ID_COLUMN = "deviceid";

    public static final String ITEM_ID_COLUMN = "itemid";

    public static final String VALUE_COLUMN = "value";

    private final String tableName;

    private final TSDataType valueType;

    IoTDBTable(String tableName, TSDataType valueType) {
        this.tableName = tableName;
        this.valueType = valueType;
    }

    public String getTableName() {
        return tableName;
    }

    public TSDataType getValueType() {
        return valueType;
    }

    public static IoTDBTable fromModelName(String modelName) {
        if (modelName == null) {
            return null;
        }
        for (IoTDBTable table : values()) {
            if (table.tableName.equals(modelName)) {
                return table;
            }
        }
        return null;
    }

    public List<String> columnNames() {
        return Arrays.asList(DEVICE_ID_COLUMN, ITEM_ID_COLUMN, VALUE_COLUMN);
    }

    public List<TSDataType> columnTypes() {
        return Arrays.asList(TSDataType.STRING, TSDataType.STRING, valueType);
    }

    public List<ColumnCategory> columnCategories() {
        return Arrays.asList(ColumnCategory.TAG, ColumnCategory.TAG, ColumnCategory.FIELD);
    }

    public String createTableStatement() {
        return "CREATE TABLE IF NOT EXISTS " + tableName
                + " (" + DEVICE_ID_COLUMN + " STRING TAG, "
                + ITEM_ID_COLUMN + " STRING TAG, "
                + VALUE_COLUMN + " " + valueType.name() + " FIELD)";
    }
}
