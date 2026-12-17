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
import com.zmops.zeus.iot.server.storage.plugin.iotdb.IoTDBTable;
import com.zmops.zeus.iot.server.storage.plugin.iotdb.IoTDBWriter;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Groups raw prepare requests by IoTDB table and hands each group to the writer.
 */
@Slf4j
public final class IoTDBBatchProcessor {

    private IoTDBBatchProcessor() {
    }

    public static void flush(IoTDBWriter writer, List<PrepareRequest> prepareRequests) {
        if (prepareRequests == null || prepareRequests.isEmpty()) {
            return;
        }

        Map<IoTDBTable, List<IoTDBInsertRequest>> rowsByTable = new EnumMap<>(IoTDBTable.class);
        for (PrepareRequest prepareRequest : prepareRequests) {
            if (!(prepareRequest instanceof IoTDBInsertRequest)) {
                log.warn("Ignoring non-IoTDB prepare request: {}",
                        prepareRequest == null ? "null" : prepareRequest.getClass().getName());
                continue;
            }
            IoTDBInsertRequest insertRequest = (IoTDBInsertRequest) prepareRequest;
            rowsByTable.computeIfAbsent(insertRequest.getTable(), key -> new ArrayList<>()).add(insertRequest);
        }

        IllegalStateException failure = null;
        for (Map.Entry<IoTDBTable, List<IoTDBInsertRequest>> entry : rowsByTable.entrySet()) {
            try {
                writer.write(entry.getKey(), entry.getValue());
            } catch (Exception e) {
                if (failure == null) {
                    failure = new IllegalStateException("Unacknowledged IoTDB batch: " + entry.getKey(), e);
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }
}
