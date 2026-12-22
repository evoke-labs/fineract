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
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.sql.SQLException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import org.apache.fineract.infrastructure.core.boot.JDBCDriverConfig;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenantConnection;
import org.apache.tomcat.jdbc.pool.ConnectionPool;
import org.apache.tomcat.jdbc.pool.DataSource;
import org.apache.tomcat.jdbc.pool.PoolProperties.InterceptorDefinition;
import org.junit.After;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** The pools open no connection before they are asked for one, so these need no database. */
public class TomcatJdbcDataSourcePerTenantServiceTest {

    private static final Map<String, String> SHARED = Collections.singletonMap(TenantEnv.OWNER, "default");
    private static final Map<String, String> ONE_COMPANY = Collections.emptyMap();

    private final DataSource tenantList = new DataSource();
    private long now = 0;

    @After
    public void forgetTheTenant() {
        ThreadLocalContextUtil.clearTenant();
    }

    private TomcatJdbcDataSourcePerTenantService pools(final Map<String, String> env) {
        final TomcatJdbcDataSourcePerTenantService pools = new TomcatJdbcDataSourcePerTenantService(this.tenantList, new TenantEnv(env),
                () -> this.now);
        final JDBCDriverConfig driver = new JDBCDriverConfig();
        ReflectionTestUtils.setField(driver, "driverClassName", "com.mysql.jdbc.Driver");
        ReflectionTestUtils.setField(driver, "protocol", "jdbc");
        ReflectionTestUtils.setField(driver, "subProtocol", "mysql");
        ReflectionTestUtils.setField(pools, "driverConfig", driver);
        return pools;
    }

    private static FineractPlatformTenant row(final long tenantId, final long connectionId, final String password) {
        final FineractPlatformTenantConnection connection = new FineractPlatformTenantConnection(connectionId, "row_db", "row.host", "3307",
                "row_user", password, true, 0, 0L, false, 0, false, 0, 0, 0, 0, 0, 0, 0, 0, 1, false);
        return new FineractPlatformTenant(tenantId, "t" + tenantId, "A tenant", "Asia/Colombo", connection);
    }

    private static DataSource poolOf(final TomcatJdbcDataSourcePerTenantService pools, final FineractPlatformTenant tenant) {
        ThreadLocalContextUtil.setTenant(tenant);
        return (DataSource) pools.retrieveDataSource();
    }

    private static DataSource poolOf(final TomcatJdbcDataSourcePerTenantService pools, final long connectionId, final String password) {
        return poolOf(pools, row(connectionId, connectionId, password));
    }

    private static Map<String, String> env(final String... settings) {
        final Map<String, String> env = new HashMap<>();
        for (int i = 0; i < settings.length; i += 2) {
            env.put(settings[i], settings[i + 1]);
        }
        return env;
    }

    private static boolean routed(final DataSource pool) {
        boolean routed = false;
        boolean others = false;
        for (final InterceptorDefinition definition : pool.getPoolProperties().getJdbcInterceptorsAsArray()) {
            others = others || definition.getClassName().endsWith("SlowQueryReport");
            routed = routed || (definition.getClassName().equals(VitessTabletRouting.class.getName())
                    && "row_db".equals(definition.getProperties().get(VitessTabletRouting.KEYSPACE).getValue()));
        }
        assertTrue("keeps the others", others);
        return routed;
    }

    @Test
    public void onReplicaModeEachConnectionIsSentToTheTabletTheThreadNeeds() {
        assertTrue(routed(poolOf(pools(env("EVOKE_VITESS_REPLICA_MODE", "true")), 1, "a")));
        assertFalse(routed(poolOf(pools(env("EVOKE_VITESS_REPLICA_MODE", "false")), 1, "a")));
        assertFalse(routed(poolOf(pools(ONE_COMPANY), 1, "a")));
    }

    @Test
    public void inASharedProcessReplicaModeIsTheOwnersOnly() {
        final TomcatJdbcDataSourcePerTenantService pools = pools(env(TenantEnv.OWNER, "t1", "EVOKE_VITESS_REPLICA_MODE", "true"));
        assertTrue(routed(poolOf(pools, 1, "a")));
        assertFalse(routed(poolOf(pools, 2, "b")));
    }

    @Test
    public void eachTenantHasItsOwnPool() {
        final TomcatJdbcDataSourcePerTenantService pools = pools(SHARED);
        final DataSource one = poolOf(pools, 1, "a");
        final DataSource two = poolOf(pools, 2, "b");
        assertNotSame(one, two);
        assertSame(one, poolOf(pools, 1, "a"));
        assertEquals("jdbc:mysql://row.host:3307/row_db?connectTimeout=10000", one.getUrl());
        assertEquals("row_user", one.getUsername());
    }

    @Test
    public void aSharedProcessTakesTheNewLoginOfAChangedRow() throws SQLException {
        final TomcatJdbcDataSourcePerTenantService pools = pools(SHARED);
        final DataSource before = poolOf(pools, 2, "old");
        final ConnectionPool opened = before.createPool();
        final DataSource after = poolOf(pools, 2, "new");
        assertNotSame(before, after);
        assertSame(after, poolOf(pools, 2, "new"));
        // somebody may have been given the old one a moment ago, and would open it again
        this.now += 59_000;
        poolOf(pools, 1, "a");
        assertFalse(opened.isClosed());
        this.now += 2_000;
        poolOf(pools, 1, "a");
        assertTrue("the old pool is closed a minute later, at the next call of any tenant", opened.isClosed());
    }

    @Test
    public void aThreadWithAnOlderRowGetsTheNewPoolAndDoesNotBringTheOldOneBack() {
        final TomcatJdbcDataSourcePerTenantService pools = pools(SHARED);
        final FineractPlatformTenant older = row(2, 2, "old"); // a job that began before the change still has it
        poolOf(pools, older);
        final DataSource after = poolOf(pools, row(2, 2, "new"));
        for (int i = 0; i < 3; i++) {
            assertSame(after, poolOf(pools, older));
            assertSame(after, poolOf(pools, row(2, 2, "new")));
        }
        assertEquals("new", after.getPoolProperties().getPassword());
    }

    @Test
    public void twoTenantsNeverShareAPool() {
        for (final Map<String, String> env : Arrays.asList(SHARED, ONE_COMPANY)) {
            final TomcatJdbcDataSourcePerTenantService pools = pools(env);
            // tenants without a database for reports all have 0 as the number of that connection
            final FineractPlatformTenant one = row(1, 0, "a");
            final FineractPlatformTenant two = row(2, 0, "b");
            assertEquals("b", poolOf(pools, two).getPoolProperties().getPassword());
            assertEquals("a", poolOf(pools, one).getPoolProperties().getPassword());
            assertEquals("b", poolOf(pools, two).getPoolProperties().getPassword());
        }
    }

    @Test
    public void aThreadWithoutATenantIsRefusedOnceASharedProcessHasStarted() {
        final TomcatJdbcDataSourcePerTenantService shared = pools(SHARED);
        final TomcatJdbcDataSourcePerTenantService single = pools(ONE_COMPANY);
        ThreadLocalContextUtil.clearTenant();
        assertSame("while it starts, the ORM looks at the list's database", this.tenantList, shared.retrieveDataSource());
        shared.onApplicationEvent(null);
        single.onApplicationEvent(null);
        assertSame(this.tenantList, single.retrieveDataSource());
        try {
            shared.retrieveDataSource();
            fail("it was given a database");
        } catch (final IllegalStateException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("No tenant"));
        }
    }

    @Test
    public void aSingleCompanyProcessKeepsItsPool() throws SQLException {
        final TomcatJdbcDataSourcePerTenantService pools = pools(ONE_COMPANY);
        final DataSource before = poolOf(pools, 1, "old");
        final ConnectionPool opened = before.createPool();
        assertSame(before, poolOf(pools, 1, "new"));
        assertFalse(opened.isClosed());
        before.close(true);
    }
}
