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
package org.apache.fineract.portfolio.loanaccount.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Matchers.anyInt;
import static org.mockito.Matchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.service.RoutingDataSource;
import org.apache.fineract.infrastructure.core.service.ThreadLocalContextUtil;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.jdbc.UncategorizedSQLException;

/** The job on a database that has loans up to id 25000, so three ranges, and that answers each statement as told. */
public class LoanArrearsAgeingJobTest {

    private static final int LOCK_WAIT_TIMEOUT = 1205;

    private final RoutingDataSource database = mock(RoutingDataSource.class);
    private final Connection connection = mock(Connection.class);
    /** Each statement sent, as "INSERT 10000" for the one of the range that starts there. */
    private final List<String> sent = new ArrayList<>();
    /** How often a statement still fails, and with which error of MySQL. */
    private final Map<String, Integer> failures = new HashMap<>();
    private int errorCode = LOCK_WAIT_TIMEOUT;

    private final LoanArrearsAgingServiceImpl service = new LoanArrearsAgingServiceImpl(this.database, null, null);

    @Before
    public void aDatabase() throws SQLException {
        ThreadLocalContextUtil.setTenant(new FineractPlatformTenant(1L, "default", "Default", "Asia/Colombo", null));
        final DatabaseMetaData mysql = mock(DatabaseMetaData.class);
        when(mysql.getDatabaseProductName()).thenReturn("MySQL");
        when(this.connection.getMetaData()).thenReturn(mysql);
        when(this.database.getConnection()).thenReturn(this.connection);

        final Statement statement = mock(Statement.class);
        when(this.connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery(anyString())).thenAnswer(call -> ((String) call.getArguments()[0]).contains("max(id)") ? rows(25000L)
                : rows());
        when(statement.execute(anyString())).thenAnswer(call -> this.sent.add((String) call.getArguments()[0]));

        when(this.connection.prepareStatement(anyString())).thenAnswer(call -> {
            final String kind = ((String) call.getArguments()[0]).split(" ")[0];
            final PreparedStatement prepared = mock(PreparedStatement.class);
            final Object[] arguments = new Object[3];
            doAnswer(set -> arguments[(Integer) set.getArguments()[0]] = set.getArguments()[1]).when(prepared).setObject(anyInt(),
                    org.mockito.Matchers.any());
            when(prepared.executeUpdate()).thenAnswer(run -> {
                final String name = kind + " " + arguments[1];
                this.sent.add(name);
                final int left = this.failures.containsKey(name) ? this.failures.get(name) : 0;
                if (left > 0) {
                    this.failures.put(name, left - 1);
                    throw new SQLException("refused", "HY000", this.errorCode);
                }
                return 1;
            });
            return prepared;
        });
    }

    @After
    public void noTenant() {
        ThreadLocalContextUtil.clearRequest();
    }

    private static ResultSet rows(final Long... values) throws SQLException {
        final ResultSet rows = mock(ResultSet.class);
        final ResultSetMetaData columns = mock(ResultSetMetaData.class);
        when(columns.getColumnCount()).thenReturn(1);
        when(rows.getMetaData()).thenReturn(columns);
        final int[] row = { -1 };
        when(rows.next()).thenAnswer(call -> ++row[0] < values.length);
        when(rows.getLong(1)).thenAnswer(call -> values[row[0]]);
        when(rows.getObject(1)).thenAnswer(call -> values[row[0]]);
        return rows;
    }

    @Test
    public void refreshesRangeByRangeAndNeverEmptiesTheTable() {
        this.service.updateLoanArrearsAgeingDetails();

        assertEquals(Arrays.asList("INSERT 0", "DELETE 0", "INSERT 10000", "DELETE 10000", "INSERT 20000", "DELETE 20000"), this.sent);
    }

    @Test
    public void triesAgainWhenAUserHoldsALoan() {
        this.failures.put("INSERT 10000", 2);

        this.service.updateLoanArrearsAgeingDetails();

        assertEquals(Arrays.asList("INSERT 0", "DELETE 0", "INSERT 10000", "INSERT 10000", "INSERT 10000", "DELETE 10000", "INSERT 20000",
                "DELETE 20000"), this.sent);
    }

    @Test
    public void aRangeThatStaysLockedDoesNotStopTheOthersButTheRunFails() {
        this.failures.put("INSERT 10000", 99);
        try {
            this.service.updateLoanArrearsAgeingDetails();
            fail("the run has to be reported as failed");
        } catch (final IllegalStateException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("1 of 3") && e.getMessage().contains("10000-19999"));
        }
        assertFalse("nothing may be removed where the figures were not refreshed", this.sent.contains("DELETE 10000"));
        assertTrue(this.sent.contains("DELETE 20000"));
    }

    @Test
    public void anyOtherErrorEndsTheRunAtOnce() {
        this.errorCode = 3024;
        this.failures.put("INSERT 0", 99);
        try {
            this.service.updateLoanArrearsAgeingDetails();
            fail("the run has to be reported as failed");
        } catch (final UncategorizedSQLException e) {
            assertEquals(3024, e.getSQLException().getErrorCode());
        }
        assertEquals(Arrays.asList("INSERT 0"), this.sent);
    }
}
