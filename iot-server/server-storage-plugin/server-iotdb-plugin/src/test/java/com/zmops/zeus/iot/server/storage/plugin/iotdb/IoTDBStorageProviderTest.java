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
import com.zmops.zeus.iot.server.core.storage.StorageModule;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IoTDBStorageProviderTest {

    @Test
    void registersAsAnIotdbStorageProvider() {
        IoTDBStorageProvider provider = new IoTDBStorageProvider();
        assertEquals("iotdb", provider.name());
        assertEquals(StorageModule.class, provider.module());
        assertArrayEquals(new String[]{CoreModule.NAME}, provider.requiredModules());
        assertTrue(provider.createConfigBeanIfAbsent() instanceof IoTDBStorageConfig);
    }

    @Test
    void exposesDocumentedDefaults() {
        IoTDBStorageConfig config = new IoTDBStorageConfig();
        assertEquals("127.0.0.1", config.getHost());
        assertEquals(6667, config.getPort());
        assertEquals("root", config.getUser());
        assertEquals("root", config.getPassword());
        assertEquals("zeus", config.getDatabase());
    }
}
