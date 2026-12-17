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
import com.zmops.zeus.iot.server.core.storage.StorageException;
import com.zmops.zeus.iot.server.storage.plugin.iotdb.IoTDBTable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class IoTDBBatchDAOTest {
    private IoTDBInsertRequest row(long time) {
        return new IoTDBInsertRequest(IoTDBTable.HISTORY, time, "device", "1", 1.0d);
    }

    @Test
    void bothEntryPointsReturnBeforeTheWriterFinishes() throws Exception {
        for (boolean single : new boolean[]{true, false}) {
            CountDownLatch started = new CountDownLatch(1);
            CountDownLatch returned = new CountDownLatch(1);
            CountDownLatch completed = new CountDownLatch(1);
            try (IoTDBBatchDAO dao = new IoTDBBatchDAO((table, rows) -> {
                started.countDown();
                try {
                    if (returned.await(3, TimeUnit.SECONDS)) {
                        completed.countDown();
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            })) {
                if (single) {
                    dao.insert(row(1));
                } else {
                    dao.flush(Collections.singletonList(row(1)));
                }
                assertTrue(started.await(3, TimeUnit.SECONDS));
                returned.countDown();
                assertTrue(completed.await(3, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void retriesFailedWritesInOrderAndDrainsQueuedRowsOnClose() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        CountDownLatch firstAttempt = new CountDownLatch(1);
        List<Long> written = new ArrayList<>();
        try (IoTDBBatchDAO dao = new IoTDBBatchDAO((table, rows) -> {
            if (attempts.incrementAndGet() == 1) {
                firstAttempt.countDown();
                throw new StorageException("offline");
            }
            rows.forEach(row -> written.add(row.getTimestamp()));
        })) {
            assertDoesNotThrow(() -> dao.insert(row(1)));
            assertTrue(firstAttempt.await(3, TimeUnit.SECONDS));
            List<PrepareRequest> rest = new ArrayList<>(Arrays.asList(row(2), row(3)));
            dao.flush(rest);
            rest.clear();
        }
        assertEquals(Arrays.asList(1L, 2L, 3L), written);
    }
}
