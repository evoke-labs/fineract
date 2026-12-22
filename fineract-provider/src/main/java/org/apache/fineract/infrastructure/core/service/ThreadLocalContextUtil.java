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

import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.Assert;

/**
 *
 */
public class ThreadLocalContextUtil {

    public static final String CONTEXT_TENANTS = "tenants";
    private static final String TENANT_IN_LOG = "tenant";

    private static final ThreadLocal<String> contextHolder = new ThreadLocal<>();

    private static final ThreadLocal<FineractPlatformTenant> tenantcontext = new ThreadLocal<>();
    
    private static final ThreadLocal<String> authTokenContext = new ThreadLocal<>();

    private static final ThreadLocal<Boolean> bypassMakerCheckerContext = new ThreadLocal<>();

    // what the work of this thread is: read from the replicas or not; the pool sends each connection it hands out
    private static final ThreadLocal<Boolean> replicaContext = new ThreadLocal<>();

    public static void setTenant(final FineractPlatformTenant tenant) {
        Assert.notNull(tenant, "tenant cannot be null");
        tenantcontext.set(tenant);
        if (TenantEnv.process().isShared()) {
            // logback.xml writes this before the message
            MDC.put(TENANT_IN_LOG, "[" + tenant.getTenantIdentifier() + "] ");
        }
    }

    public static FineractPlatformTenant getTenant() {
        return tenantcontext.get();
    }

    /** Whether the tenant of this thread is on Vitess, where reads are sent to the replicas. */
    public static Boolean getVTReplicaMode() {
        String replicaMode = TenantEnv.process().get("EVOKE_VITESS_REPLICA_MODE", getTenant());

        if (replicaMode != null && !replicaMode.isEmpty()) {
            try {
                return Boolean.parseBoolean(replicaMode);
            } catch (NumberFormatException e) {
                System.err.println("Invalid EVOKE_VITESS_REPLICA_MODE env value: " + replicaMode + ", falling back to false");
            }
        }

        return false;
    }

    /**
     * Says what the request does: a read goes to the replicas, anything else to the primary. It touches no connection:
     * {@link VitessTabletRouting} sends each one the pool hands out on this thread. The data source is not used.
     */
    public static void executeReplicaQuery(@SuppressWarnings("unused") final RoutingDataSource dataSource, final boolean readOnly) {
        if (!ThreadLocalContextUtil.getVTReplicaMode()) return;
        replicaContext.set(readOnly);
    }

    /** Whether the connections of this thread go to the replicas; without a word, to the primary. */
    public static boolean wantsReplica() {
        return Boolean.TRUE.equals(replicaContext.get());
    }

    /**
     * The rest of this work reads and writes on the primary: the connections it is handed from now on, and the one it
     * may hold already, through which the statement goes when the template takes part in its transaction.
     */
    public static void usePrimary(final JdbcTemplate jdbcTemplate) {
        replicaContext.set(false);
        final FineractPlatformTenant tenant = getTenant();
        if (tenant == null || tenant.getConnection() == null || !getVTReplicaMode()) return;
        jdbcTemplate.execute(VitessTabletRouting.useStatement(TenantDatabase.of(tenant).keyspace(), false));
    }

    public static void clearTenant() {
        tenantcontext.remove();
        MDC.remove(TENANT_IN_LOG);
    }

    /** At the end of a request: the thread goes on to a request of another tenant, and takes nothing along. */
    public static void clearRequest() {
        clearTenant();
        authTokenContext.remove();
        clearBypassMakerChecker();
        replicaContext.remove();
    }

    public static String getDataSourceContext() {
        return contextHolder.get();
    }

    public static void setDataSourceContext(final String dataSourceContext) {
        contextHolder.set(dataSourceContext);
    }

    public static void clearDataSourceContext() {
        contextHolder.remove();
    }
    
    public static void setAuthToken(final String authToken) {
    	authTokenContext.set(authToken);
    }

    public static String getAuthToken() {
        return authTokenContext.get();
    }

    public static void setBypassMakerChecker(final boolean bypassMakerChecker) {
        bypassMakerCheckerContext.set(bypassMakerChecker);
    }

    public static boolean isBypassMakerChecker() {
        return Boolean.TRUE.equals(bypassMakerCheckerContext.get());
    }

    public static void clearBypassMakerChecker() {
        bypassMakerCheckerContext.remove();
    }

}