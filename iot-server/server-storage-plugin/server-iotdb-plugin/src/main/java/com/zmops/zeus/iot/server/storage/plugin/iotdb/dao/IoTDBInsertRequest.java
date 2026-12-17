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
import com.zmops.zeus.iot.server.storage.plugin.iotdb.IoTDBTable;
import org.apache.tsfile.enums.TSDataType;

import java.util.Objects;

/**
 * One row destined for an IoTDB table-model table.
 */
public class IoTDBInsertRequest implements InsertRequest {

    private final IoTDBTable table;

    private final long timestamp;

    private final String deviceId;

    private final String itemId;

    private final Object value;

    public IoTDBInsertRequest(IoTDBTable table, long timestamp, String deviceId, String itemId, Object value) {
        this.table = Objects.requireNonNull(table, "table");
        this.timestamp = timestamp;
        this.deviceId = Objects.requireNonNull(deviceId, "deviceId");
        this.itemId = Objects.requireNonNull(itemId, "itemId");
        this.value = Objects.requireNonNull(value, "value");
    }

    public IoTDBTable getTable() {
        return table;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public String getDeviceId() {
        return deviceId;
    }

    public String getItemId() {
        return itemId;
    }

    public Object getValue() {
        return value;
    }

    public TSDataType getValueType() {
        return table.getValueType();
    }
}
