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

import org.apache.iotdb.isession.ITableSession;
import org.apache.iotdb.isession.SessionDataSet;
import org.apache.iotdb.session.TableSessionBuilder;
import org.apache.tsfile.read.common.Field;
import org.apache.tsfile.read.common.RowRecord;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.containers.wait.strategy.WaitAllStrategy;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real IoTDB 2.0.10 integration test. The container startup command mirrors the DataX
 * IoTDB integration test setup (Apache-2.0): the image's hard-coded MEMORY_SIZE is
 * overridden and dn_rpc_address is bound to 0.0.0.0 so the mapped Thrift port works.
 */
@Testcontainers
class IoTDBStorageIT {

    private static final String IMAGE = "apache/iotdb:2.0.10-standalone";

    private static final int THRIFT_PORT = 6667;

    private static final String MEMORY_SIZE = "768M";

    private static final String DATABASE = "zeus_it";

    private static final String DEVICE_ID = "Zabbix server, room A";

    private static final long BASE_MILLIS = 1700000000000L;

    @Container
    private static final GenericContainer<?> IOTDB = new GenericContainer<>(DockerImageName.parse(IMAGE))
            .withExposedPorts(THRIFT_PORT)
            .withCommand("bash", "-c", startupCommand())
            .waitingFor(new WaitAllStrategy()
                    .withStrategy(Wait.forLogMessage(".*Congratulations, IoTDB DataNode is set up successfully.*", 1))
                    .withStrategy(Wait.forListeningPort())
                    .withStartupTimeout(Duration.ofMinutes(3)));

    private static IoTDBClient client;

    private static String startupCommand() {
        return "set -e; "
                + "set_property() { key=\"$1\"; value=\"$2\"; file=\"$3\"; "
                + "sed -i \"/^${key}=/d\" \"$file\"; printf '%s=%s\\n' \"$key\" \"$value\" >> \"$file\"; "
                + "grep -q \"^${key}=${value}$\" \"$file\"; }; "
                + "set_property MEMORY_SIZE " + MEMORY_SIZE + " /iotdb/conf/datanode-env.sh; "
                + "set_property dn_rpc_address 0.0.0.0 /iotdb/conf/iotdb-system.properties; "
                + "exec /iotdb/sbin/entrypoint.sh all";
    }

    @BeforeAll
    static void setUp() throws Exception {
        IoTDBStorageConfig config = new IoTDBStorageConfig();
        config.setHost(IOTDB.getHost());
        config.setPort(IOTDB.getMappedPort(THRIFT_PORT));
        config.setDatabase(DATABASE);
        client = new IoTDBClient(config);
        client.connect();
    }

    @AfterAll
    static void tearDown() throws Exception {
        if (client != null) {
            client.shutdown();
        }
    }

    @Test
    void writesAllFourHistoryModelsAndReadsThemBack(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Path export = dir.resolve("history-history-syncer-1.ndjson");
        String[] values = {"12.5", "42", "\"hello, world\"", "\"text value\"", "18446744073709551615"};
        int[] types = {0, 3, 1, 4, 3};
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < types.length; i++) {
            lines.add("{\"host\":{\"host\":\"" + DEVICE_ID + "\"},\"itemid\":" + (i + 1)
                    + ",\"type\":" + types[i] + ",\"clock\":1700000000,\"ns\":" + ((i + 1) * 1000000)
                    + ",\"value\":" + values[i] + "}");
        }
        java.nio.file.Files.write(export, lines, java.nio.charset.StandardCharsets.UTF_8);
        try (ZabbixHistoryReader reader = new ZabbixHistoryReader(dir, dir.resolve("state"), client)) {
            reader.start();
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            boolean committed = false;
            while (!committed && System.nanoTime() < deadline) {
                try (java.util.stream.Stream<java.nio.file.Path> entries = java.nio.file.Files.list(dir.resolve("state"))) {
                    committed = entries.anyMatch(file -> file.toString().endsWith(".offset"));
                }
                if (!committed) {
                    Thread.sleep(100);
                }
            }
            assertTrue(committed, "Reader must acknowledge a complete export before the deadline");
        }

        ITableSession session = new TableSessionBuilder()
                .nodeUrls(java.util.Collections.singletonList(IOTDB.getHost() + ":" + IOTDB.getMappedPort(THRIFT_PORT)))
                .username("root")
                .password("root")
                .database(DATABASE)
                .build();
        try {
            assertEquals(1L, count(session, "history", 1, BASE_MILLIS + 1));
            assertEquals(1L, count(session, "history_uint", 2, BASE_MILLIS + 2));
            assertEquals(1L, count(session, "history_str", 3, BASE_MILLIS + 3));
            assertEquals(1L, count(session, "history_text", 4, BASE_MILLIS + 4));

            assertEquals(12.5d, singleValue(session, "history", 1, BASE_MILLIS + 1).getDoubleV(), 0.0d);
            SessionDataSet max = session.executeQueryStatement("SELECT value_u64 FROM history_uint WHERE itemid = '5'");
            try {
                assertTrue(max.hasNext());
                assertEquals("18446744073709551615", max.next().getFields().get(0).getStringValue());
            } finally {
                max.close();
            }
            assertEquals(42L, singleValue(session, "history_uint", 2, BASE_MILLIS + 2).getLongV());
            assertEquals("hello, world", singleValue(session, "history_str", 3, BASE_MILLIS + 3).getStringValue());
            assertEquals("text value", singleValue(session, "history_text", 4, BASE_MILLIS + 4).getStringValue());
        } finally {
            session.close();
        }
    }

    private static long count(ITableSession session, String table, int itemId, long time) throws Exception {
        SessionDataSet dataSet = session.executeQueryStatement("SELECT count(*) FROM " + table
                + " WHERE deviceid = '" + DEVICE_ID + "' AND itemid = '" + itemId + "' AND time = " + time);
        try {
            assertTrue(dataSet.hasNext());
            RowRecord row = dataSet.next();
            assertEquals(1, row.getFields().size());
            return row.getFields().get(0).getLongV();
        } finally {
            dataSet.close();
        }
    }

    private static Field singleValue(ITableSession session, String table, int itemId, long time) throws Exception {
        SessionDataSet dataSet = session.executeQueryStatement("SELECT value FROM " + table
                + " WHERE deviceid = '" + DEVICE_ID + "' AND itemid = '" + itemId + "' AND time = " + time);
        try {
            assertTrue(dataSet.hasNext());
            RowRecord row = dataSet.next();
            return row.getFields().get(0);
        } finally {
            dataSet.close();
        }
    }
}
