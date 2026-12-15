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
import com.zmops.zeus.iot.server.client.request.PrepareRequest;
import com.zmops.zeus.iot.server.core.storage.IBatchDAO;
import com.zmops.zeus.iot.server.storage.plugin.iotdb.IoTDBWriter;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** The streaming SPI acknowledges enqueueing. The file reader uses the synchronous processor directly. */
@Slf4j
public class IoTDBBatchDAO implements IBatchDAO, AutoCloseable {
    private static final int CAPACITY = 10_000;
    private static final int BATCH_SIZE = 1_000;
    private final IoTDBWriter writer;
    private final ArrayDeque<PrepareRequest> pending = new ArrayDeque<>();
    private final Thread worker;
    private boolean closing;

    public IoTDBBatchDAO(IoTDBWriter writer) {
        this.writer = writer;
        worker = new Thread(this::consume, "iotdb-stream-writer");
        worker.setDaemon(true);
    }

    @Override
    public void insert(InsertRequest request) {
        enqueue(request);
    }

    @Override
    public void flush(List<PrepareRequest> requests) {
        if (requests != null) {
            for (PrepareRequest request : requests) {
                if (!enqueue(request)) {
                    return;
                }
            }
        }
    }

    // Backpressure only when the bounded queue fills. Never hold this lock during I/O.
    private synchronized boolean enqueue(PrepareRequest request) {
        if (request == null) {
            return true;
        }
        try {
            while (pending.size() == CAPACITY && !closing) {
                wait();
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted while queueing IoTDB writes", ex);
            return false;
        }
        if (closing) {
            log.warn("Cannot enqueue IoTDB writes after shutdown");
            return false;
        }
        pending.addLast(request);
        if (worker.getState() == Thread.State.NEW) {
            worker.start();
        }
        notifyAll();
        return true;
    }

    private synchronized List<PrepareRequest> nextBatch() throws InterruptedException {
        while (pending.isEmpty() && !closing) {
            wait();
        }
        List<PrepareRequest> batch = new ArrayList<>(Math.min(pending.size(), BATCH_SIZE));
        while (!pending.isEmpty() && batch.size() < BATCH_SIZE) {
            batch.add(pending.removeFirst());
        }
        notifyAll();
        return batch;
    }

    private void consume() {
        try {
            while (!Thread.currentThread().isInterrupted()) {
                List<PrepareRequest> batch = nextBatch();
                if (batch.isEmpty()) {
                    return;
                }
                long delay = 100;
                while (true) {
                    try {
                        IoTDBBatchProcessor.flush(writer, batch);
                        break;
                    } catch (RuntimeException ex) {
                        log.error("Retrying {} unacknowledged IoTDB rows in {} ms", batch.size(), delay, ex);
                        Thread.sleep(delay);
                        delay = Math.min(5000, delay * 2);
                    }
                }
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        synchronized (this) {
            closing = true;
            notifyAll();
        }
        try {
            worker.join(TimeUnit.SECONDS.toMillis(10));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        if (worker.isAlive()) {
            log.error("IoTDB writer stopped before all queued rows were acknowledged");
            worker.interrupt();
        }
    }
}
