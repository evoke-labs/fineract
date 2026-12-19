/**
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership. The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.fineract.infrastructure.core.service;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;


/** For a test: a process that serves several tenants, whose environment speaks for the tenant "default". */
public final class SharedProcess {

    public interface Work {

        void run() throws Exception;
    }

    private SharedProcess() {}

    /** Several tenants; settings: name, value, name, value ... */
    public static void during(final Work work, final String... settings) throws Exception {
        final String[] all = Arrays.copyOf(settings, settings.length + 2);
        all[settings.length] = TenantEnv.OWNER;
        all[settings.length + 1] = "default";
        withEnvironment(work, all);
    }

    /** One company, unless the settings name an owner. */
    public static void withEnvironment(final Work work, final String... settings) throws Exception {
        final Map<String, String> env = new HashMap<>();
        for (int i = 0; i < settings.length; i += 2) {
            env.put(settings[i], settings[i + 1]);
        }
        final TenantEnv before = TenantEnv.process();
        setStatic(TenantEnv.class, "process", new TenantEnv(env));
        try {
            work.run();
        } finally {
            setStatic(TenantEnv.class, "process", before);
        }
    }

    public static Object getStatic(final Class<?> type, final String name) throws ReflectiveOperationException {
        final Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(null);
    }

    public static void setStatic(final Class<?> type, final String name, final Object value) throws ReflectiveOperationException {
        final Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(null, value);
    }
}
