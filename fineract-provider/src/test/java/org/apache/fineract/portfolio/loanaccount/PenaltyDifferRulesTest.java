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
package org.apache.fineract.portfolio.loanaccount;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import java.math.BigDecimal;
import org.apache.fineract.infrastructure.core.exception.GeneralPlatformDomainRuleException;
import org.apache.fineract.portfolio.loanaccount.data.PenaltyDifferRequestData;
import org.apache.fineract.portfolio.loanaccount.domain.PenaltyDifferRules;
import org.joda.time.LocalDate;
import org.junit.Test;

public class PenaltyDifferRulesTest {

    private static final String PREFIX = "error.msg.loan.penalty.differ.";
    private static final LocalDate TODAY = new LocalDate(2026, 12, 15);

    private static PenaltyDifferRequestData req(Long loanId, String status, LocalDate validOn, Long txnId) {
        return new PenaltyDifferRequestData(12L, loanId, status, validOn, new BigDecimal("20.00"), txnId);
    }

    private static void assertRejected(String code, PenaltyDifferRequestData req, Long loanId, LocalDate txnDate) {
        try {
            PenaltyDifferRules.validateForRepayment(req, 12L, loanId, TODAY, txnDate);
            fail("expected " + code);
        } catch (GeneralPlatformDomainRuleException e) {
            assertEquals(PREFIX + code, e.getGlobalisationMessageCode());
        }
    }

    @Test
    public void amountToCollectSubtractsDiffer() {
        assertEquals(0, new BigDecimal("80").compareTo(PenaltyDifferRules.amountToCollect(new BigDecimal("100"), new BigDecimal("20"))));
    }

    @Test
    public void amountToCollectNeverNegative() {
        assertEquals(0, BigDecimal.ZERO.compareTo(PenaltyDifferRules.amountToCollect(new BigDecimal("15"), new BigDecimal("20"))));
    }

    @Test
    public void amountToCollectWithZeroDifferIsFullOutstanding() {
        assertEquals(0, new BigDecimal("100").compareTo(PenaltyDifferRules.amountToCollect(new BigDecimal("100"), BigDecimal.ZERO)));
    }

    @Test
    public void validRequestPasses() {
        PenaltyDifferRules.validateForRepayment(req(5L, "APPROVED", TODAY, null), 12L, 5L, TODAY, TODAY);
    }

    @Test
    public void missingRequestIsNotFound() {
        assertRejected("not.found", null, 5L, TODAY);
    }

    @Test
    public void otherLoanIsRejected() {
        assertRejected("not.for.loan", req(6L, "APPROVED", TODAY, null), 5L, TODAY);
    }

    @Test
    public void usedRequestIsRejected() {
        assertRejected("already.used", req(5L, "USED", TODAY, 99L), 5L, TODAY);
        assertRejected("already.used", req(5L, "APPROVED", TODAY, 99L), 5L, TODAY);
    }

    @Test
    public void nonApprovedStatusesAreRejected() {
        for (String status : new String[] { "PENDING", "REJECTED", "USED", "CANCELLED" }) {
            assertRejected("not.approved", req(5L, status, TODAY, null), 5L, TODAY);
        }
    }

    @Test
    public void requestFromAnotherDayIsExpired() {
        assertRejected("expired", req(5L, "APPROVED", TODAY.minusDays(1), null), 5L, TODAY);
    }

    @Test
    public void requestExpiredByTheDayEndJobIsExpired() {
        // the 23:55 job sets yesterday's unused approvals to EXPIRED; a late checker approval must still say "expired"
        assertRejected("expired", req(5L, "EXPIRED", TODAY.minusDays(1), null), 5L, TODAY);
    }

    @Test
    public void backdatedOrFutureTransactionIsRejected() {
        assertRejected("transaction.date.not.today", req(5L, "APPROVED", TODAY, null), 5L, TODAY.minusDays(1));
        assertRejected("transaction.date.not.today", req(5L, "APPROVED", TODAY, null), 5L, TODAY.plusDays(1));
    }
}
