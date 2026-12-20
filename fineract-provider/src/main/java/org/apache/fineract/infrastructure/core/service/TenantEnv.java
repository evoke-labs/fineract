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

import java.util.Map;

import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;

/**
 * The settings in this process's own environment that belong to a company: where its database is, whether it is on
 * Vitess, where its files are.
 *
 * One company per process: EVOKE_ENV_TENANT is not set, and the environment speaks for every tenant. Several companies
 * in one process: EVOKE_ENV_TENANT names the only tenant the environment speaks for, or "none". Every other tenant is
 * served from its own rows and gets nothing from here. See docs/several-companies.md.
 */
public final class TenantEnv {

    public static final String OWNER = "EVOKE_ENV_TENANT";
    private static final String NOBODY = "none";

    private static TenantEnv process = new TenantEnv(System.getenv());

    private final Map<String, String> env;
    private final String owner;

    TenantEnv(final Map<String, String> env) {
        this.env = env;
        final String named = env.get(OWNER);
        this.owner = named == null || named.trim().isEmpty() ? null : named.trim();
    }

    public static TenantEnv process() {
        return process;
    }

    /** Several companies are served by this process. */
    public boolean isShared() {
        return this.owner != null;
    }

    public boolean speaksFor(final String tenantIdentifier) {
        return !isShared() || (this.owner.equals(tenantIdentifier) && !NOBODY.equals(this.owner));
    }

    public boolean speaksFor(final FineractPlatformTenant tenant) {
        return speaksFor(tenant == null ? null : tenant.getTenantIdentifier());
    }

    /** The setting, or null when it is not set, is empty, or is another tenant's. */
    public String get(final String name, final String tenantIdentifier) {
        final String value = speaksFor(tenantIdentifier) ? this.env.get(name) : null;
        return value == null || value.isEmpty() ? null : value;
    }

    /** What the app has for all its tenants, like the login of their storage; null in a process for one company. */
    public String shared(final String name) {
        final String value = isShared() ? this.env.get(name) : null;
        return value == null || value.isEmpty() ? null : value;
    }

    public String get(final String name, final FineractPlatformTenant tenant) {
        return get(name, tenant == null ? null : tenant.getTenantIdentifier());
    }
}
