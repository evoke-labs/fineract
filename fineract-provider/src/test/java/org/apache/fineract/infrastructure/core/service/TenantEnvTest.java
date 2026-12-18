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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.HashMap;
import java.util.Map;

import org.junit.Test;

public class TenantEnvTest {

    private static final String HOST = "EVOKE_SQL_TENANT_HOST_OVERRIDE";

    private static TenantEnv env(final String... pairs) {
        final Map<String, String> env = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            env.put(pairs[i], pairs[i + 1]);
        }
        return new TenantEnv(env);
    }

    @Test
    public void oneCompanyPerProcessTheEnvironmentSpeaksForEveryTenant() {
        final TenantEnv env = env(HOST, "db.fli");
        assertFalse(env.isShared());
        assertEquals("db.fli", env.get(HOST, "default"));
        assertEquals("db.fli", env.get(HOST, "anyone"));
        assertEquals("db.fli", env.get(HOST, (String) null));
    }

    @Test
    public void withAnOwnerItSpeaksForThatTenantOnly() {
        final TenantEnv env = env(HOST, "db.fli", TenantEnv.OWNER, "default");
        assertTrue(env.isShared());
        assertEquals("db.fli", env.get(HOST, "default"));
        assertNull(env.get(HOST, "acme"));
        assertNull("a thread without a tenant gets nothing", env.get(HOST, (String) null));
    }

    @Test
    public void noneMeansNobody() {
        final TenantEnv env = env(HOST, "db.fli", TenantEnv.OWNER, "none");
        assertTrue(env.isShared());
        assertFalse(env.speaksFor("default"));
        assertFalse(env.speaksFor("none"));
    }

    @Test
    public void aBlankOwnerIsNoOwner() {
        assertFalse(env(TenantEnv.OWNER, "").isShared());
        assertFalse(env(TenantEnv.OWNER, "  ").isShared());
    }

    @Test
    public void spacesAroundTheOwnerDoNotCount() {
        assertTrue(env(TenantEnv.OWNER, " default ").speaksFor("default"));
    }

    @Test
    public void anEmptySettingIsNotSet() {
        assertNull(env(HOST, "").get(HOST, "default"));
        assertNull(env().get(HOST, "default"));
    }
}
