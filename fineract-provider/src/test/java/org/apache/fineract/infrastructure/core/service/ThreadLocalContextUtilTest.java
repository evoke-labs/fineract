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

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenantConnection;
import org.junit.After;
import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;

public class ThreadLocalContextUtilTest {

    @After
    public void endOfRequest() {
        ThreadLocalContextUtil.clearRequest();
    }

    private static FineractPlatformTenant tenant() {
        final FineractPlatformTenantConnection connection = new FineractPlatformTenantConnection(1L, "row_db", "row.host", "3307",
                "row_user", "row_pass", true, 0, 0L, false, 0, false, 0, 0, 0, 0, 0, 0, 0, 0, 1, false);
        return new FineractPlatformTenant(1L, "default", "A tenant", "Asia/Colombo", connection);
    }

    @Test
    public void aReadMarksTheThreadWithoutTouchingAConnection() throws Exception {
        SharedProcess.withEnvironment(() -> {
            // no data source: the mark is all it does
            ThreadLocalContextUtil.executeReplicaQuery(null, true);
            assertTrue(ThreadLocalContextUtil.wantsReplica());
            ThreadLocalContextUtil.executeReplicaQuery(null, false);
            assertFalse(ThreadLocalContextUtil.wantsReplica());
        }, "EVOKE_VITESS_REPLICA_MODE", "true");
    }

    @Test
    public void theNextRequestOnTheThreadDoesNotInheritIt() throws Exception {
        SharedProcess.withEnvironment(() -> {
            ThreadLocalContextUtil.executeReplicaQuery(null, true);
            ThreadLocalContextUtil.clearRequest();
            assertFalse(ThreadLocalContextUtil.wantsReplica());
        }, "EVOKE_VITESS_REPLICA_MODE", "true");
    }

    @Test
    public void withoutReplicaModeNothingGoesToTheReplicas() throws Exception {
        SharedProcess.withEnvironment(() -> {
            ThreadLocalContextUtil.executeReplicaQuery(null, true);
            assertFalse(ThreadLocalContextUtil.wantsReplica());
        });
    }

    @Test
    public void usePrimaryHoldsForTheRestOfTheWorkAndKeepsTheKeyspace() throws Exception {
        SharedProcess.withEnvironment(() -> {
            ThreadLocalContextUtil.setTenant(tenant());
            ThreadLocalContextUtil.executeReplicaQuery(null, true);
            final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
            ThreadLocalContextUtil.usePrimary(jdbcTemplate);
            assertFalse(ThreadLocalContextUtil.wantsReplica());
            // the connection this work may already hold
            verify(jdbcTemplate).execute("USE `row_db@primary`");
        }, "EVOKE_VITESS_REPLICA_MODE", "true");
    }
}
