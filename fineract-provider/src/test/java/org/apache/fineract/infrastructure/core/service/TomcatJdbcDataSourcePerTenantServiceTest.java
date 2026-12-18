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

import java.sql.SQLException;
import java.util.Collections;
import java.util.Map;

import org.apache.fineract.infrastructure.core.boot.JDBCDriverConfig;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenantConnection;
import org.apache.tomcat.jdbc.pool.ConnectionPool;
import org.apache.tomcat.jdbc.pool.DataSource;
import org.junit.After;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** The pools open no connection before they are asked for one, so these need no database. */
public class TomcatJdbcDataSourcePerTenantServiceTest {

    private static final Map<String, String> SHARED = Collections.singletonMap(TenantEnv.OWNER, "default");
    private static final Map<String, String> ONE_COMPANY = Collections.emptyMap();

    private final DataSource tenantList = new DataSource();

    @After
    public void forgetTheTenant() {
        ThreadLocalContextUtil.clearTenant();
    }

    private TomcatJdbcDataSourcePerTenantService pools(final Map<String, String> env) {
        final TomcatJdbcDataSourcePerTenantService pools = new TomcatJdbcDataSourcePerTenantService(this.tenantList, new TenantEnv(env));
        final JDBCDriverConfig driver = new JDBCDriverConfig();
        ReflectionTestUtils.setField(driver, "driverClassName", "com.mysql.jdbc.Driver");
        ReflectionTestUtils.setField(driver, "protocol", "jdbc");
        ReflectionTestUtils.setField(driver, "subProtocol", "mysql");
        ReflectionTestUtils.setField(pools, "driverConfig", driver);
        return pools;
    }

    private static DataSource poolOf(final TomcatJdbcDataSourcePerTenantService pools, final long connectionId, final String password) {
        final FineractPlatformTenantConnection connection = new FineractPlatformTenantConnection(connectionId, "row_db", "row.host", "3307",
                "row_user", password, true, 0, 0L, false, 0, false, 0, 0, 0, 0, 0, 0, 0, 0, 1, false);
        ThreadLocalContextUtil.setTenant(new FineractPlatformTenant(connectionId, "t" + connectionId, "A tenant", "Asia/Colombo", connection));
        return (DataSource) pools.retrieveDataSource();
    }

    @Test
    public void eachTenantHasItsOwnPool() {
        final TomcatJdbcDataSourcePerTenantService pools = pools(SHARED);
        final DataSource one = poolOf(pools, 1, "a");
        final DataSource two = poolOf(pools, 2, "b");
        assertNotSame(one, two);
        assertSame(one, poolOf(pools, 1, "a"));
        assertEquals("jdbc:mysql://row.host:3307/row_db", one.getUrl());
        assertEquals("row_user", one.getUsername());
    }

    @Test
    public void aSharedProcessTakesTheNewLoginOfAChangedRow() throws SQLException {
        final TomcatJdbcDataSourcePerTenantService pools = pools(SHARED);
        final DataSource before = poolOf(pools, 2, "old");
        final ConnectionPool opened = before.createPool();
        final DataSource after = poolOf(pools, 2, "new");
        assertNotSame(before, after);
        assertTrue("the old pool is closed", opened.isClosed());
        assertSame(after, poolOf(pools, 2, "new"));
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
