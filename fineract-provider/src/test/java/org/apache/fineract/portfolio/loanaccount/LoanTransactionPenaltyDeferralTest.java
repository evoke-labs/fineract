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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.math.RoundingMode;

import org.apache.fineract.organisation.monetary.domain.MonetaryCurrency;
import org.apache.fineract.organisation.monetary.domain.Money;
import org.apache.fineract.organisation.monetary.domain.MoneyHelper;
import org.apache.fineract.portfolio.loanaccount.domain.LoanTransaction;
import org.joda.time.LocalDate;
import org.joda.time.LocalDateTime;
import org.junit.Before;
import org.junit.Test;

public class LoanTransactionPenaltyDeferralTest {

    private final MonetaryCurrency lkr = new MonetaryCurrencyBuilder().withCode("LKR").withDigitsAfterDecimal(2).build();

    @Before
    public void setUp() throws Exception {
        Field field = MoneyHelper.class.getDeclaredField("roundingMode");
        field.setAccessible(true);
        field.set(null, RoundingMode.HALF_EVEN);
    }

    private LoanTransaction repayment() {
        return LoanTransaction.repayment(null, Money.of(lkr, new BigDecimal("1000")), null, new LocalDate(2026, 12, 11), null,
                new LocalDateTime(2026, 12, 11, 10, 0), null);
    }

    @Test
    public void withoutDeferralNothingIsCapped() {
        final LoanTransaction txn = repayment();
        txn.resetPenaltyBudget();
        assertFalse(txn.hasPenaltyDeferral());
        assertEquals(new BigDecimal("700.00"), txn.capPenaltyPayment(Money.of(lkr, new BigDecimal("700"))).getAmount());
    }

    @Test
    public void deferralCapsPenaltyAcrossInstallmentsAndRecordsDeferredAmount() {
        final LoanTransaction txn = repayment();
        txn.deferPenalty(1L, new BigDecimal("300"), new BigDecimal("800"), 5L);
        assertEquals(0, new BigDecimal("500").compareTo(txn.getPenaltyDeferral().getDeferredAmount()));

        txn.resetPenaltyBudget();
        // first installment could take 200 of penalties, all allowed
        Money first = txn.capPenaltyPayment(Money.of(lkr, new BigDecimal("200")));
        assertEquals(new BigDecimal("200.00"), first.getAmount());
        txn.penaltyPaid(first);
        // second installment offers 600, only 100 of the budget is left
        Money second = txn.capPenaltyPayment(Money.of(lkr, new BigDecimal("600")));
        assertEquals(new BigDecimal("100.00"), second.getAmount());
        txn.penaltyPaid(second);
        // budget exhausted
        assertTrue(txn.capPenaltyPayment(Money.of(lkr, new BigDecimal("50"))).isZero());
    }

    @Test
    public void reprocessingStartsFromTheFullBudgetAgain() {
        final LoanTransaction txn = repayment();
        txn.deferPenalty(1L, new BigDecimal("300"), new BigDecimal("800"), 5L);
        txn.resetPenaltyBudget();
        txn.penaltyPaid(txn.capPenaltyPayment(Money.of(lkr, new BigDecimal("900"))));
        txn.resetPenaltyBudget();
        assertEquals(new BigDecimal("300.00"), txn.capPenaltyPayment(Money.of(lkr, new BigDecimal("900"))).getAmount());
    }

    @Test
    public void copyKeepsTheDeferralSoReplayHonoursIt() {
        final LoanTransaction txn = repayment();
        txn.deferPenalty(1L, new BigDecimal("300"), new BigDecimal("800"), 5L);
        final LoanTransaction copy = LoanTransaction.copyTransactionProperties(txn);
        assertTrue(copy.hasPenaltyDeferral());
        copy.resetPenaltyBudget();
        assertEquals(new BigDecimal("300.00"), copy.capPenaltyPayment(Money.of(lkr, new BigDecimal("900"))).getAmount());
    }

    @Test
    public void adjustedRepaymentKeepsTheCap() {
        final LoanTransaction original = repayment();
        original.deferPenalty(1L, new BigDecimal("300"), new BigDecimal("800"), 5L);
        final LoanTransaction replacement = repayment();
        assertFalse(replacement.hasPenaltyDeferral());
        replacement.copyPenaltyDeferralFrom(original);
        assertTrue(replacement.hasPenaltyDeferral());
        assertTrue(original.hasPenaltyDeferral());
        replacement.resetPenaltyBudget();
        assertEquals(new BigDecimal("300.00"), replacement.capPenaltyPayment(Money.of(lkr, new BigDecimal("900"))).getAmount());
    }

    @Test
    public void copyFromTransactionWithoutDeferralChangesNothing() {
        final LoanTransaction replacement = repayment();
        replacement.copyPenaltyDeferralFrom(repayment());
        assertFalse(replacement.hasPenaltyDeferral());
    }
}
