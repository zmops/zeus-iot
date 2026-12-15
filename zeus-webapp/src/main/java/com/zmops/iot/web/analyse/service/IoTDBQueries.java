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
import com.zmops.iot.util.LocalDateTimeUtils;
import com.zmops.iot.web.analyse.dto.LatestDto;
import org.apache.iotdb.isession.ITableSession;
import org.apache.iotdb.isession.SessionDataSet;
import org.apache.iotdb.session.TableSessionBuilder;
import org.apache.tsfile.read.common.Field;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

/** Query only the device and item ids resolved by the Zeus services. */
@Service
public class IoTDBQueries {
    private static final int HISTORY_LIMIT = 1000;
    @Value("${ZS_STORAGE:none}") String storage;
    @Value("${ZS_STORAGE_IOTDB_HOST:127.0.0.1}") String host;
    @Value("${ZS_STORAGE_IOTDB_PORT:6667}") int port;
    @Value("${ZS_STORAGE_IOTDB_DATABASE:zeus}") String database;
    @Value("${ZS_STORAGE_IOTDB_USER:root}") String user;
    @Value("${ZS_STORAGE_IOTDB_PASSWORD:root}") String password;

    boolean enabled() {
        return "iotdb".equalsIgnoreCase(storage);
    }

    private ITableSession open() throws Exception {
        return new TableSessionBuilder().nodeUrls(Collections.singletonList(host + ":" + port))
                .database(database).username(user).password(password).build();
    }

    private static String literal(String text) {
        return "'" + Objects.requireNonNull(text).replace("'", "''") + "'";
    }

    private static String table(String type) {
        switch (type) {
            case "0": return "history";
            case "1": return "history_str";
            case "2": return "history_text";
            case "3": return "history_uint";
            case "4": return "history_text";
            default: return null;
        }
    }

    List<LatestDto> read(String device, Map<String, List<ProductAttribute>> byType,
                         Long from, Long till, boolean latest) {
        List<LatestDto> result = new ArrayList<>();
        try (ITableSession session = open()) {
            for (Map.Entry<String, List<ProductAttribute>> group : byType.entrySet()) {
                String table = table(group.getKey());
                if (table == null) {
                    continue;
                }
                List<String> ids = group.getValue().stream().map(ProductAttribute::getZbxId)
                        .filter(Objects::nonNull).distinct().map(IoTDBQueries::literal).collect(Collectors.toList());
                if (ids.isEmpty()) {
                    continue;
                }
                String where = " FROM " + table + " WHERE deviceid = " + literal(device)
                        + " AND itemid IN (" + String.join(",", ids) + ")";
                boolean counter = "history_uint".equals(table);
                String sql;
                if (latest) {
                    sql = "SELECT max(time), itemid, last_by(value,time)"
                            + (counter ? ", last_by(value_u64,time)" : "") + where + " GROUP BY itemid";
                } else {
                    sql = "SELECT time, itemid, value" + (counter ? ", value_u64" : "") + where;
                    if (from != null) {
                        sql += " AND time >= " + Math.multiplyExact(from, 1000L);
                    }
                    if (till != null) {
                        sql += " AND time < " + Math.multiplyExact(Math.addExact(till, 1L), 1000L);
                    }
                    sql += " ORDER BY time DESC, itemid ASC LIMIT " + HISTORY_LIMIT;
                }
                try (SessionDataSet rows = session.executeQueryStatement(sql)) {
                    while (rows.hasNext()) {
                        List<Field> fields = rows.next().getFields();
                        LatestDto row = new LatestDto();
                        row.setClock(Long.toString(fields.get(0).getLongV()));
                        row.setItemid(fields.get(1).getStringValue());
                        Field value = counter && fields.get(3).getDataType() != null ? fields.get(3) : fields.get(2);
                        row.setValue(value.getStringValue());
                        result.add(row);
                    }
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("Cannot read IoTDB history", e);
        }
        result.sort(Comparator.comparingLong((LatestDto row) -> Long.parseLong(row.getClock()))
                .reversed().thenComparing(LatestDto::getItemid));
        result.forEach(row -> row.setClock(LocalDateTimeUtils.convertTimeToString(
                Long.valueOf(row.getClock()), "yyyy-MM-dd HH:mm:ss")));
        return result;
    }

    long count(List<String> devices, Long from) {
        if (devices != null && devices.isEmpty()) {
            return 0;
        }
        long total = 0;
        try (ITableSession session = open()) {
            for (String name : Arrays.asList("history", "history_uint", "history_str", "history_text")) {
                List<String> predicates = new ArrayList<>();
                if (from != null) {
                    predicates.add("time >= " + Math.multiplyExact(from, 1000L));
                }
                if (devices != null) {
                    predicates.add("deviceid IN (" + devices.stream().map(IoTDBQueries::literal)
                            .collect(Collectors.joining(",")) + ")");
                }
                String sql = "SELECT count(*) FROM " + name
                        + (predicates.isEmpty() ? "" : " WHERE " + String.join(" AND ", predicates));
                try (SessionDataSet rows = session.executeQueryStatement(sql)) {
                    if (rows.hasNext()) {
                        total += rows.next().getFields().get(0).getLongV();
                    }
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("Cannot count IoTDB history", e);
        }
        return total;
    }
}
