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

import com.zmops.zeus.iot.server.client.Client;
import com.zmops.zeus.iot.server.client.healthcheck.DelegatedHealthChecker;
import com.zmops.zeus.iot.server.client.healthcheck.HealthCheckable;
import com.zmops.zeus.iot.server.core.storage.StorageException;
import com.zmops.zeus.iot.server.storage.plugin.iotdb.dao.IoTDBInsertRequest;
import com.zmops.zeus.server.library.util.HealthChecker;
import lombok.extern.slf4j.Slf4j;
import org.apache.iotdb.isession.ITableSession;
import org.apache.iotdb.rpc.IoTDBConnectionException;
import org.apache.iotdb.session.TableSessionBuilder;
import org.apache.tsfile.enums.ColumnCategory;
import org.apache.tsfile.enums.TSDataType;
import org.apache.tsfile.write.record.Tablet;

import java.util.Collections;
import java.util.List;

/**
 * Maintains the IoTDB table-model session used by the storage provider.
 */
@Slf4j
public class IoTDBClient implements Client, HealthCheckable, IoTDBWriter {

    private final IoTDBStorageConfig config;

    private final DelegatedHealthChecker healthChecker = new DelegatedHealthChecker();

    private final Object sessionLock = new Object();

    private ITableSession session;

    public IoTDBClient(IoTDBStorageConfig config) {
        this.config = config;
    }

    @Override
    public void registerChecker(HealthChecker healthChecker) {
        this.healthChecker.register(healthChecker);
    }

    @Override
    public void connect() throws StorageException {
        try {
            if (config.getDatabase() == null || !config.getDatabase().matches("[a-zA-Z_][a-zA-Z0-9_]*")) {
                throw new IllegalArgumentException("Invalid IoTDB database identifier");
            }
            createDatabaseIfAbsent();
            createTablesIfAbsent();
            healthChecker.health();
        } catch (Exception e) {
            healthChecker.unHealth(e);
            throw new StorageException("Failed to initialize IoTDB storage", e);
        }
    }

    @Override
    public void shutdown() {
        synchronized (sessionLock) {
            closeSessionLocked();
        }
    }

    @Override
    public void write(IoTDBTable table, List<IoTDBInsertRequest> rows) throws StorageException {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        synchronized (sessionLock) {
            try {
                session().insert(buildTablet(table, rows));
                healthChecker.health();
            } catch (Exception e) {
                healthChecker.unHealth(e);
                closeSessionLocked();
                throw new StorageException("Failed to write " + rows.size()
                        + " rows to IoTDB table " + table.getTableName(), e);
            }
        }
    }

    private void createDatabaseIfAbsent() throws Exception {
        ITableSession adminSession = new TableSessionBuilder()
                .nodeUrls(Collections.singletonList(nodeUrl()))
                .username(config.getUser())
                .password(config.getPassword())
                .build();
        try {
            adminSession.executeNonQueryStatement("CREATE DATABASE IF NOT EXISTS " + config.getDatabase());
        } finally {
            adminSession.close();
        }
    }

    private void createTablesIfAbsent() throws Exception {
        ITableSession databaseSession = new TableSessionBuilder()
                .nodeUrls(Collections.singletonList(nodeUrl()))
                .username(config.getUser())
                .password(config.getPassword())
                .database(config.getDatabase())
                .build();
        try {
            for (IoTDBTable table : IoTDBTable.values()) {
                databaseSession.executeNonQueryStatement(table.createTableStatement());
            }
            databaseSession.executeNonQueryStatement(
                    "ALTER TABLE history_uint ADD COLUMN IF NOT EXISTS value_u64 STRING FIELD");
        } finally {
            databaseSession.close();
        }
    }

    private ITableSession session() throws IoTDBConnectionException {
        if (session == null) {
            session = new TableSessionBuilder()
                    .nodeUrls(Collections.singletonList(nodeUrl()))
                    .username(config.getUser())
                    .password(config.getPassword())
                    .database(config.getDatabase())
                    .build();
        }
        return session;
    }

    private String nodeUrl() {
        return config.getHost() + ":" + config.getPort();
    }

    private Tablet buildTablet(IoTDBTable table, List<IoTDBInsertRequest> rows) {
        List<String> columnNames = table.columnNames();
        List<TSDataType> columnTypes = table.columnTypes();
        List<ColumnCategory> columnCategories = table.columnCategories();
        if (table == IoTDBTable.HISTORY_UINT) {
            columnNames = new java.util.ArrayList<>(columnNames);
            columnTypes = new java.util.ArrayList<>(columnTypes);
            columnCategories = new java.util.ArrayList<>(columnCategories);
            columnNames.add("value_u64");
            columnTypes.add(TSDataType.STRING);
            columnCategories.add(ColumnCategory.FIELD);
        }
        Tablet tablet = new Tablet(table.getTableName(), columnNames, columnTypes, columnCategories, rows.size());
        int rowIndex = 0;
        for (IoTDBInsertRequest row : rows) {
            tablet.addTimestamp(rowIndex, row.getTimestamp());
            tablet.addValue(IoTDBTable.DEVICE_ID_COLUMN, rowIndex, row.getDeviceId());
            tablet.addValue(IoTDBTable.ITEM_ID_COLUMN, rowIndex, row.getItemId());
            if (table == IoTDBTable.HISTORY_UINT) {
                // Old rows have only value. For new rows the decimal text is authoritative.
                tablet.addValue("value_u64", rowIndex, row.getValue().toString());
                tablet.addValue(IoTDBTable.VALUE_COLUMN, rowIndex,
                        row.getValue() instanceof Long ? row.getValue() : null);
            } else {
                tablet.addValue(IoTDBTable.VALUE_COLUMN, rowIndex, row.getValue());
            }
            rowIndex++;
        }
        tablet.setRowSize(rowIndex);
        return tablet;
    }

    private void closeSessionLocked() {
        if (session != null) {
            try {
                session.close();
            } catch (Exception e) {
                log.warn("Failed to close IoTDB session", e);
            }
            session = null;
        }
    }
}
