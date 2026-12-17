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

package com.zmops.iot.web.analyse.service;

import com.zmops.iot.domain.product.ProductAttribute;
import com.zmops.iot.web.analyse.dto.LatestDto;
import org.apache.iotdb.isession.ITableSession;
import org.apache.iotdb.session.TableSessionBuilder;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.containers.wait.strategy.WaitAllStrategy;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.util.*;

import static org.junit.jupiter.api.Assertions.assertEquals;

@Testcontainers
class IoTDBQueriesIT {
    private static final String IMAGE = "apache/iotdb:2.0.10-standalone";

    private static final int THRIFT_PORT = 6667;

    private static final String MEMORY_SIZE = "768M";

    private static final String DATABASE = "zeus_it";



    @Container
    private static final GenericContainer<?> IOTDB = new GenericContainer<>(DockerImageName.parse(IMAGE))
            .withExposedPorts(THRIFT_PORT)
            .withCommand("bash", "-c", startupCommand())
            .waitingFor(new WaitAllStrategy()
                    .withStrategy(Wait.forLogMessage(".*Congratulations, IoTDB DataNode is set up successfully.*", 1))
                    .withStrategy(Wait.forListeningPort())
                    .withStartupTimeout(Duration.ofMinutes(3)));



    private static String startupCommand() {
        return "set -e; "
                + "set_property() { key=\"$1\"; value=\"$2\"; file=\"$3\"; "
                + "sed -i \"/^${key}=/d\" \"$file\"; printf '%s=%s\\n' \"$key\" \"$value\" >> \"$file\"; "
                + "grep -q \"^${key}=${value}$\" \"$file\"; }; "
                + "set_property MEMORY_SIZE " + MEMORY_SIZE + " /iotdb/conf/datanode-env.sh; "
                + "set_property dn_rpc_address 0.0.0.0 /iotdb/conf/iotdb-system.properties; "
                + "exec /iotdb/sbin/entrypoint.sh all";
    }

    @Test
    void readsTenantDevicesLatestAndLegacyValues() throws Exception {
        IoTDBQueries reader = new IoTDBQueries();
        reader.host = IOTDB.getHost();
        reader.port = IOTDB.getMappedPort(THRIFT_PORT);
        reader.user = "root";
        reader.password = "root";
        reader.database = DATABASE;
        try (ITableSession session = new TableSessionBuilder()
                .nodeUrls(Collections.singletonList(reader.host + ":" + reader.port))
                .username(reader.user).password(reader.password).build()) {
            session.executeNonQueryStatement("CREATE DATABASE " + DATABASE);
            session.executeNonQueryStatement("USE " + DATABASE);
            for (String name : Arrays.asList("history", "history_str", "history_text", "history_uint")) {
                String fields = name.equals("history_uint") ? "value INT64 FIELD, value_u64 STRING FIELD"
                        : name.equals("history") ? "value DOUBLE FIELD" : "value STRING FIELD";
                session.executeNonQueryStatement("CREATE TABLE " + name
                        + " (deviceid STRING TAG, itemid STRING TAG, " + fields + ")");
            }
            session.executeNonQueryStatement("INSERT INTO history_uint(time,deviceid,itemid,value,value_u64) VALUES "
                    + "(1000,'a''b','1',7,null),(1999,'a''b','1',null,'18446744073709551615'),"
                    + "(2000,'other','1',5,null),(1000,'a''b','2',10,null)");
            session.executeNonQueryStatement("INSERT INTO history_str(time,deviceid,itemid,value)"
                    + " VALUES (2000,'a''b','3','on')");
        }
        Map<String, List<ProductAttribute>> attrs = new HashMap<>();
        attrs.put("3", Arrays.asList(attr("1"), attr("2")));
        attrs.put("1", Collections.singletonList(attr("3")));
        List<LatestDto> history = reader.read("a'b", attrs, 1L, 1L, false);
        assertEquals(3, history.size());
        assertEquals("18446744073709551615", history.get(0).getValue());
        assertEquals("7", history.get(1).getValue());
        List<LatestDto> latest = reader.read("a'b", attrs, null, null, true);
        assertEquals(3, latest.size());
        assertEquals("on", latest.get(0).getValue());
        assertEquals("18446744073709551615", latest.get(1).getValue());
        assertEquals("10", latest.get(2).getValue());
        assertEquals(5L, reader.count(null, null));
        assertEquals(1L, reader.count(Collections.singletonList("a'b"), 2L));
        assertEquals(0L, reader.count(Collections.emptyList(), null));
    }

    @Test
    void readsZabbixLogHistoryFromHistoryText() throws Exception {
        String database = "zeus_log_it";
        IoTDBQueries reader = new IoTDBQueries();
        reader.host = IOTDB.getHost();
        reader.port = IOTDB.getMappedPort(THRIFT_PORT);
        reader.user = "root";
        reader.password = "root";
        reader.database = database;
        try (ITableSession session = new TableSessionBuilder()
                .nodeUrls(Collections.singletonList(reader.host + ":" + reader.port))
                .username(reader.user).password(reader.password).build()) {
            session.executeNonQueryStatement("CREATE DATABASE " + database);
            session.executeNonQueryStatement("USE " + database);
            session.executeNonQueryStatement("CREATE TABLE history_text (deviceid STRING TAG, "
                    + "itemid STRING TAG, value STRING FIELD)");
            session.executeNonQueryStatement("INSERT INTO history_text(time,deviceid,itemid,value) "
                    + "VALUES (1000,'d','4','log line')");
        }
        Map<String, List<ProductAttribute>> attrs = new HashMap<>();
        attrs.put("2", Collections.singletonList(attr("4")));
        List<LatestDto> history = reader.read("d", attrs, 0L, 10L, false);
        assertEquals(1, history.size());
        assertEquals("log line", history.get(0).getValue());
        List<LatestDto> latest = reader.read("d", attrs, null, null, true);
        assertEquals(1, latest.size());
        assertEquals("log line", latest.get(0).getValue());
    }

    @Test
    void boundsHistoryQueriesLikeTheZabbixPath() throws Exception {
        String database = "zeus_limit_it";
        IoTDBQueries reader = new IoTDBQueries();
        reader.host = IOTDB.getHost();
        reader.port = IOTDB.getMappedPort(THRIFT_PORT);
        reader.user = "root";
        reader.password = "root";
        reader.database = database;
        try (ITableSession session = new TableSessionBuilder()
                .nodeUrls(Collections.singletonList(reader.host + ":" + reader.port))
                .username(reader.user).password(reader.password).build()) {
            session.executeNonQueryStatement("CREATE DATABASE " + database);
            session.executeNonQueryStatement("USE " + database);
            session.executeNonQueryStatement("CREATE TABLE history_uint (deviceid STRING TAG, "
                    + "itemid STRING TAG, value INT64 FIELD, value_u64 STRING FIELD)");
            StringBuilder values = new StringBuilder();
            for (int i = 1; i <= 1500; i++) {
                if (i > 1) {
                    values.append(',');
                }
                values.append('(').append(i).append(",'d','1',").append(i).append(",null)");
            }
            session.executeNonQueryStatement("INSERT INTO history_uint(time,deviceid,itemid,value,value_u64) "
                    + "VALUES " + values);
        }
        Map<String, List<ProductAttribute>> attrs = new HashMap<>();
        attrs.put("3", Collections.singletonList(attr("1")));
        List<LatestDto> rows = reader.read("d", attrs, 0L, 10000L, false);
        assertEquals(1000, rows.size());
    }

    private static ProductAttribute attr(String id) {
        ProductAttribute attribute = new ProductAttribute();
        attribute.setZbxId(id);
        return attribute;
    }
}
