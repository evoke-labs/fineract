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
import static org.junit.Assert.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Date;
import java.sql.ResultSet;
import java.util.TimeZone;
import org.apache.fineract.portfolio.loanaccount.data.PenaltyDifferRequestData;
import org.joda.time.DateTimeZone;
import org.joda.time.LocalDate;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class PenaltyDifferRequestJdbcRepositoryTest {

    private TimeZone jvmZone;
    private DateTimeZone jodaZone;

    @Before
    public void rememberZones() {
        this.jvmZone = TimeZone.getDefault();
        this.jodaZone = DateTimeZone.getDefault();
    }

    @After
    public void restoreZones() {
        TimeZone.setDefault(this.jvmZone);
        DateTimeZone.setDefault(this.jodaZone);
    }

    private static ResultSet row(final Object loanTransactionId) throws Exception {
        final ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id")).thenReturn(12L);
        when(rs.getObject("loan_id")).thenReturn(BigInteger.valueOf(5));
        when(rs.getString("status")).thenReturn("APPROVED");
        when(rs.getDate("valid_on")).thenReturn(Date.valueOf("2026-12-16"));
        when(rs.getBigDecimal("differ_amount")).thenReturn(new BigDecimal("20.50"));
        when(rs.getObject("loan_transaction_id")).thenReturn(loanTransactionId);
        return rs;
    }

    @Test
    public void mapsAnUnusedRow() throws Exception {
        final PenaltyDifferRequestData data = PenaltyDifferRequestJdbcRepository.toData(row(null));
        assertEquals(Long.valueOf(12), data.getId());
        assertEquals(Long.valueOf(5), data.getLoanId());
        assertEquals("APPROVED", data.getStatus());
        assertEquals(new LocalDate(2026, 12, 16), data.getValidOn());
        assertEquals(new BigDecimal("20.50"), data.getDifferAmount());
        assertNull("NULL loan_transaction_id must stay null, not 0", data.getLoanTransactionId());
    }

    @Test
    public void mapsTheLoanTransactionIdOfAUsedRow() throws Exception {
        assertEquals(Long.valueOf(99), PenaltyDifferRequestJdbcRepository.toData(row(99L)).getLoanTransactionId());
    }

    @Test
    public void validOnKeepsTheCalendarDateWhenJodaAndJvmZonesDiffer() throws Exception {
        // the driver builds DATE values at JVM-zone midnight; reading them in another zone must not shift the day
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Colombo"));
        DateTimeZone.setDefault(DateTimeZone.UTC);
        assertEquals(new LocalDate(2026, 12, 16), PenaltyDifferRequestJdbcRepository.toData(row(null)).getValidOn());
    }
}
