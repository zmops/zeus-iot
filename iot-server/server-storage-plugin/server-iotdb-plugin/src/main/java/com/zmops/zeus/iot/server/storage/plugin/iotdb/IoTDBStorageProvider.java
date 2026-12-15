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

import com.zmops.zeus.iot.server.core.CoreModule;
import com.zmops.zeus.iot.server.core.storage.IBatchDAO;
import com.zmops.zeus.iot.server.core.storage.StorageDAO;
import com.zmops.zeus.iot.server.core.storage.StorageException;
import com.zmops.zeus.iot.server.core.storage.StorageModule;
import com.zmops.zeus.iot.server.storage.plugin.iotdb.dao.IoTDBBatchDAO;
import com.zmops.zeus.iot.server.storage.plugin.iotdb.dao.IoTDBStorageDAO;
import com.zmops.zeus.iot.server.telemetry.TelemetryModule;
import com.zmops.zeus.iot.server.telemetry.api.HealthCheckMetrics;
import com.zmops.zeus.iot.server.telemetry.api.MetricsCreator;
import com.zmops.zeus.iot.server.telemetry.api.MetricsTag;
import com.zmops.zeus.server.library.module.ModuleConfig;
import com.zmops.zeus.server.library.module.ModuleDefine;
import com.zmops.zeus.server.library.module.ModuleProvider;
import com.zmops.zeus.server.library.module.ModuleStartException;
import com.zmops.zeus.server.library.module.ServiceNotProvidedException;

/**
 * Built-in storage provider that writes Zeus history records to Apache IoTDB.
 */
public class IoTDBStorageProvider extends ModuleProvider {

    private final IoTDBStorageConfig config = new IoTDBStorageConfig();

    private IoTDBClient client;
    private IoTDBBatchDAO batches;
    private ZabbixHistoryReader reader;

    @Override
    public String name() {
        return "iotdb";
    }

    @Override
    public Class<? extends ModuleDefine> module() {
        return StorageModule.class;
    }

    @Override
    public ModuleConfig createConfigBeanIfAbsent() {
        return config;
    }

    @Override
    public void prepare() throws ServiceNotProvidedException, ModuleStartException {
        client = new IoTDBClient(config);
        batches = new IoTDBBatchDAO(client);
        registerServiceImplementation(IBatchDAO.class, batches);
        registerServiceImplementation(StorageDAO.class, new IoTDBStorageDAO());
    }

    @Override
    public void start() throws ServiceNotProvidedException, ModuleStartException {
        MetricsCreator metricCreator = getManager().find(TelemetryModule.NAME).provider().getService(MetricsCreator.class);
        HealthCheckMetrics healthChecker = metricCreator.createHealthCheckerGauge(
                "storage_iotdb", MetricsTag.EMPTY_KEY, MetricsTag.EMPTY_VALUE);
        client.registerChecker(healthChecker);
        try {
            client.connect();
        } catch (StorageException e) {
            throw new ModuleStartException(e.getMessage(), e);
        }
    }

    @Override
    public void notifyAfterCompleted() throws ServiceNotProvidedException, ModuleStartException {
        if (!"-".equals(config.getExportDir())) {
            reader = new ZabbixHistoryReader(java.nio.file.Paths.get(config.getExportDir()),
                    java.nio.file.Paths.get(config.getCheckpointDir()), client);
            try {
                reader.start();
            } catch (java.io.IOException e) {
                throw new ModuleStartException(e.getMessage(), e);
            }
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (reader != null) {
                reader.close();
            }
            batches.close();
            client.shutdown();
        }, "iotdb-storage-shutdown"));
    }

    @Override
    public String[] requiredModules() {
        return new String[]{CoreModule.NAME};
    }
}
