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

import java.util.HashMap;
import java.util.Map;

import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenantConnection;
import org.junit.Test;

public class TenantDatabaseTest {

    private static FineractPlatformTenant tenant(final String identifier, final String password) {
        final FineractPlatformTenantConnection connection = new FineractPlatformTenantConnection(1L, "row_db", "row.host", "3307", "row_user",
                password, true, 0, 0L, false, 0, false, 0, 0, 0, 0, 0, 0, 0, 0, 1, false);
        return new FineractPlatformTenant(1L, identifier, "A tenant", "Asia/Colombo", connection);
    }

    private static TenantEnv env(final String... pairs) {
        final Map<String, String> env = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            env.put(pairs[i], pairs[i + 1]);
        }
        return new TenantEnv(env);
    }

    private static void assertParts(final TenantDatabase db, final String host, final String port, final String name, final String username,
            final String password) {
        assertEquals(host, db.host());
        assertEquals(port, db.port());
        assertEquals(name, db.name());
        assertEquals(username, db.username());
        assertEquals(password, db.password());
    }

    @Test
    public void theRowIsUsedWhenNothingIsOverridden() {
        assertParts(TenantDatabase.of(tenant("default", "row_pass"), env()), "row.host", "3307", "row_db", "row_user", "row_pass");
    }

    @Test
    public void eachOverrideReplacesItsOwnPartOnly() {
        final FineractPlatformTenant tenant = tenant("default", "row_pass");
        assertParts(TenantDatabase.of(tenant, env("EVOKE_SQL_TENANT_HOST_OVERRIDE", "h")), "h", "3307", "row_db", "row_user", "row_pass");
        assertParts(TenantDatabase.of(tenant, env("EVOKE_SQL_TENANT_PORT_OVERRIDE", "1")), "row.host", "1", "row_db", "row_user", "row_pass");
        assertParts(TenantDatabase.of(tenant, env("EVOKE_SQL_TENANT_DB_NAME_OVERRIDE", "d")), "row.host", "3307", "d", "row_user", "row_pass");
        assertParts(TenantDatabase.of(tenant, env("EVOKE_SQL_TENANT_USERNAME_OVERRIDE", "u")), "row.host", "3307", "row_db", "u", "row_pass");
        assertParts(TenantDatabase.of(tenant, env("EVOKE_SQL_TENANT_PASSWORD_OVERRIDE", "p")), "row.host", "3307", "row_db", "row_user", "p");
    }

    @Test
    public void anotherTenantsOverridesAreNotUsed() {
        final TenantEnv env = env(TenantEnv.OWNER, "default", "EVOKE_SQL_TENANT_HOST_OVERRIDE", "h", "EVOKE_SQL_TENANT_PORT_OVERRIDE", "1",
                "EVOKE_SQL_TENANT_DB_NAME_OVERRIDE", "d", "EVOKE_SQL_TENANT_USERNAME_OVERRIDE", "u", "EVOKE_SQL_TENANT_PASSWORD_OVERRIDE", "p");
        assertParts(TenantDatabase.of(tenant("default", "row_pass"), env), "h", "1", "d", "u", "p");
        assertParts(TenantDatabase.of(tenant("acme", "row_pass"), env), "row.host", "3307", "row_db", "row_user", "row_pass");
    }

    @Test
    public void theKeyspaceIsTheNameWithoutATabletType() {
        assertEquals("row_db", TenantDatabase.of(tenant("default", "row_pass"), env()).keyspace());
        assertEquals("acme_ks",
                TenantDatabase.of(tenant("default", "row_pass"), env("EVOKE_SQL_TENANT_DB_NAME_OVERRIDE", "acme_ks@primary")).keyspace());
    }

    @Test
    public void aKeyspaceSetForTheTenantWinsOverItsDatabaseName() {
        // the database in the address need not be a keyspace: the vtgate takes it at login and finds tables by name
        assertEquals("acme_ks", TenantDatabase.of(tenant("default", "row_pass"), env("EVOKE_VITESS_KEYSPACE", "acme_ks")).keyspace());
        assertEquals("row_db", TenantDatabase.of(tenant("acme", "row_pass"),
                env(TenantEnv.OWNER, "default", "EVOKE_VITESS_KEYSPACE", "acme_ks")).keyspace());
    }

    @Test
    public void twoAreEqualOnlyWhenEveryPartIs() {
        final TenantDatabase one = TenantDatabase.of(tenant("acme", "row_pass"), env());
        assertEquals(one, TenantDatabase.of(tenant("acme", "row_pass"), env()));
        assertFalse(one.equals(TenantDatabase.of(tenant("acme", "another"), env())));
        assertFalse(one.equals(TenantDatabase.of(tenant("acme", "row_pass"), env("EVOKE_SQL_TENANT_HOST_OVERRIDE", "h"))));
    }

    @Test
    public void aDatabaseThatDoesNotAnswerHoldsNobodyUpInASharedProcess() {
        final TenantEnv shared = env(TenantEnv.OWNER, "default");
        assertEquals("row_db?connectTimeout=10000", TenantDatabase.of(tenant("acme", "row_pass"), shared).nameInUrl());
        assertEquals("row_db", TenantDatabase.of(tenant("default", "row_pass"), shared).nameInUrl());
        assertEquals("row_db", TenantDatabase.of(tenant("acme", "row_pass"), env()).nameInUrl());
    }

    @Test
    public void itsTextDoesNotHoldThePassword() {
        assertEquals("row_user at row.host:3307/row_db", TenantDatabase.of(tenant("acme", "row_pass"), env()).toString());
    }
}
