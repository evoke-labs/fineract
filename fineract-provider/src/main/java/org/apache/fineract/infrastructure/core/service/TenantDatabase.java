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

import java.util.Arrays;

import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenantConnection;

/**
 * Where a tenant's database is and how to log in: what its row in the tenant list says, with the parts that this
 * process's environment sets for it ({@link TenantEnv}). The only place that decides this.
 */
public final class TenantDatabase {

    private final String host;
    private final String port;
    private final String name;
    private final String username;
    private final String password;

    private TenantDatabase(final String host, final String port, final String name, final String username, final String password) {
        this.host = host;
        this.port = port;
        this.name = name;
        this.username = username;
        this.password = password;
    }

    public static TenantDatabase of(final FineractPlatformTenant tenant) {
        return of(tenant, TenantEnv.process());
    }

    static TenantDatabase of(final FineractPlatformTenant tenant, final TenantEnv env) {
        final FineractPlatformTenantConnection row = tenant.getConnection();
        return new TenantDatabase(either(env.get("EVOKE_SQL_TENANT_HOST_OVERRIDE", tenant), row.getSchemaServer()),
                either(env.get("EVOKE_SQL_TENANT_PORT_OVERRIDE", tenant), row.getSchemaServerPort()),
                either(env.get("EVOKE_SQL_TENANT_DB_NAME_OVERRIDE", tenant), row.getSchemaName()),
                either(env.get("EVOKE_SQL_TENANT_USERNAME_OVERRIDE", tenant), row.getSchemaUsername()),
                either(env.get("EVOKE_SQL_TENANT_PASSWORD_OVERRIDE", tenant), row.getSchemaPassword()));
    }

    private static String either(final String override, final String own) {
        return override == null ? own : override;
    }

    public String host() {
        return this.host;
    }

    public String port() {
        return this.port;
    }

    public String name() {
        return this.name;
    }

    public String username() {
        return this.username;
    }

    public String password() {
        return this.password;
    }

    private Object[] parts() {
        return new Object[] { this.host, this.port, this.name, this.username, this.password };
    }

    @Override
    public boolean equals(final Object other) {
        return other instanceof TenantDatabase && Arrays.equals(parts(), ((TenantDatabase) other).parts());
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(parts());
    }

    /** Without the password: it may be logged. */
    @Override
    public String toString() {
        return this.username + " at " + this.host + ":" + this.port + "/" + this.name;
    }
}
