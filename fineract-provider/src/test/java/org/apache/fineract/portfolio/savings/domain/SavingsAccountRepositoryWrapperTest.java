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
package org.apache.fineract.portfolio.savings.domain;

import static org.junit.Assert.assertFalse;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyZeroInteractions;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.Statement;

import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenantConnection;
import org.apache.fineract.infrastructure.core.service.RoutingDataSource;
import org.apache.fineract.infrastructure.core.service.SharedProcess;
import org.apache.fineract.infrastructure.core.service.ThreadLocalContextUtil;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.InOrder;
import org.springframework.data.domain.PageRequest;

/**
 * "USE `keyspace@primary`" and "SET workload" are statements for vtgate. Plain MySQL refuses them, so they are sent only for
 * a company that is on replica mode. "USE @primary" without the keyspace would take the company's database off the
 * connection behind a vtgate with several keyspaces: it is never sent.
 */
public class SavingsAccountRepositoryWrapperTest {

    private static final String[] REPLICA_MODE = { "EVOKE_VITESS_REPLICA_MODE", "true" };

    private final SavingsAccountRepository repository = mock(SavingsAccountRepository.class);
    private final RoutingDataSource dataSource = mock(RoutingDataSource.class);
    private final Connection connection = mock(Connection.class);
    private final Statement statement = mock(Statement.class);
    private SavingsAccountRepositoryWrapper wrapper;

    @Before
    public void aDatabaseThatNotesWhatItIsSent() throws Exception {
        when(this.dataSource.getConnection()).thenReturn(this.connection);
        when(this.connection.createStatement()).thenReturn(this.statement);
        this.wrapper = new SavingsAccountRepositoryWrapper(this.repository, this.dataSource);
    }

    @After
    public void noTenantIsLeftOnTheThread() {
        ThreadLocalContextUtil.clearRequest();
    }

    private void askForIds() {
        this.wrapper.findIdsByStatus(300, new PageRequest(0, 10));
        verify(this.repository).findIdsByStatus(300, new PageRequest(0, 10));
    }

    private static void runFor(final String tenant) {
        final FineractPlatformTenantConnection connection = new FineractPlatformTenantConnection(1L, "acme_ks", "row.host", "3307",
                "row_user", "row_pass", true, 0, 0L, false, 0, false, 0, 0, 0, 0, 0, 0, 0, 0, 1, false);
        ThreadLocalContextUtil.setTenant(new FineractPlatformTenant(1L, tenant, tenant, "Asia/Colombo", connection));
    }

    @Test
    public void aCompanyThatIsNotOnReplicaModeIsSentNoVitessStatement() throws Exception {
        SharedProcess.withEnvironment(() -> {
            askForIds();
            verifyZeroInteractions(this.dataSource);
        });
    }

    @Test
    public void aCompanyOnReplicaModeIsSentBothAsBefore() throws Exception {
        SharedProcess.withEnvironment(() -> {
            runFor("default");
            askForIds();
            final InOrder sent = inOrder(this.statement);
            sent.verify(this.statement).execute("SET workload = OLAP");
            sent.verify(this.statement).execute("USE `acme_ks@primary`");
            verify(this.statement, never()).execute("USE @primary");
            assertFalse("the rest of the job is on the primary too", ThreadLocalContextUtil.wantsReplica());
        }, REPLICA_MODE);
    }

    @Test
    public void inASharedProcessOnlyTheCompanyOfTheEnvironmentIsOnReplicaMode() throws Exception {
        SharedProcess.during(() -> {
            runFor("acme");
            askForIds();
            verifyZeroInteractions(this.dataSource);
        }, REPLICA_MODE);
    }

    @Test
    public void andThatCompanyIsSentThem() throws Exception {
        SharedProcess.during(() -> {
            runFor("default");
            askForIds();
            verify(this.statement).execute("USE `acme_ks@primary`");
        }, REPLICA_MODE);
    }
}
