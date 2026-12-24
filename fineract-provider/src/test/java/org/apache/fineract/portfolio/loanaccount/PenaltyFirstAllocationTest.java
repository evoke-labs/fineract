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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import org.apache.fineract.organisation.monetary.domain.MonetaryCurrency;
import org.apache.fineract.organisation.monetary.domain.Money;
import org.apache.fineract.organisation.monetary.domain.MoneyHelper;
import org.apache.fineract.portfolio.loanaccount.domain.LoanCharge;
import org.apache.fineract.portfolio.loanaccount.domain.LoanRepaymentScheduleInstallment;
import org.apache.fineract.portfolio.loanaccount.domain.LoanTransaction;
import org.apache.fineract.portfolio.loanaccount.domain.LoanTransactionToRepaymentScheduleMapping;
import org.apache.fineract.portfolio.loanaccount.domain.transactionprocessor.AbstractLoanRepaymentScheduleTransactionProcessor;
import org.apache.fineract.portfolio.loanaccount.domain.transactionprocessor.impl.FineractStyleLoanRepaymentScheduleTransactionProcessor;
import org.apache.fineract.portfolio.loanaccount.domain.transactionprocessor.impl.InterestPrincipalPenaltyFeesOrderLoanRepaymentScheduleTransactionProcessor;
import org.joda.time.LocalDate;
import org.joda.time.LocalDateTime;
import org.junit.Before;
import org.junit.Test;

/**
 * A repayment with a penalty differ collects the approved penalty first, oldest instalment first, and only then pays
 * the instalments in the strategy's order. Schedule shape taken from a QA Leasing loan: penalty outstanding 3,542,
 * differ 2,500, so 1,042 of penalty is collected.
 */
public class PenaltyFirstAllocationTest {

    private static final LocalDate TODAY = new LocalDate(2026, 12, 24);

    private final MonetaryCurrency lkr = new MonetaryCurrencyBuilder().withCode("LKR").withDigitsAfterDecimal(2).build();
    private List<LoanRepaymentScheduleInstallment> installments;

    @Before
    public void setUp() throws Exception {
        final Field roundingMode = MoneyHelper.class.getDeclaredField("roundingMode");
        roundingMode.setAccessible(true);
        roundingMode.set(null, RoundingMode.HALF_EVEN);

        // {principal, interest, penalty}; #1-#4 overdue, #5 not yet due
        final String[][] schedule = { { "8888", "2661", "46" }, { "9493", "2056", "897" }, { "9968", "1581", "1702" },
                { "10466", "1083", "897" }, { "11185", "559", "0" } };
        this.installments = new ArrayList<>();
        for (int i = 0; i < schedule.length; i++) {
            final LocalDate due = TODAY.minusMonths(3 - i).minusDays(1);
            this.installments.add(new LoanRepaymentScheduleInstallment(null, i + 1, due.minusMonths(1), due,
                    new BigDecimal(schedule[i][0]), new BigDecimal(schedule[i][1]), BigDecimal.ZERO, new BigDecimal(schedule[i][2]),
                    false, null));
        }
    }

    private LoanTransaction repayment(final String amount, final boolean withDiffer) {
        final LoanTransaction txn = LoanTransaction.repayment(null, Money.of(this.lkr, new BigDecimal(amount)), null, TODAY, null,
                new LocalDateTime(2026, 12, 24, 10, 0), null);
        if (withDiffer) {
            txn.deferPenalty(1L, new BigDecimal("1042"), new BigDecimal("3542"), 5L);
        }
        return txn;
    }

    private LoanTransaction pay(final AbstractLoanRepaymentScheduleTransactionProcessor processor, final String amount,
            final boolean withDiffer) {
        final LoanTransaction txn = repayment(amount, withDiffer);
        processor.handleTransaction(txn, this.lkr, this.installments, new HashSet<LoanCharge>());
        return txn;
    }

    private LoanTransaction pay(final String amount, final boolean withDiffer) {
        return pay(new FineractStyleLoanRepaymentScheduleTransactionProcessor(), amount, withDiffer);
    }

    private static void assertMoney(final String expected, final Money actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual.getAmount()));
    }

    private void assertComponents(final LoanTransaction txn, final String penalty, final String interest, final String principal) {
        assertMoney(penalty, txn.getPenaltyChargesPortion(this.lkr));
        assertMoney(interest, txn.getInterestPortion(this.lkr));
        assertMoney(principal, txn.getPrincipalPortion(this.lkr));
    }

    private void assertPenaltyOutstanding(final String... expected) {
        for (int i = 0; i < expected.length; i++) {
            assertMoney(expected[i], this.installments.get(i).getPenaltyChargesOutstanding(this.lkr));
        }
    }

    private LoanTransactionToRepaymentScheduleMapping mappingFor(final LoanTransaction txn, final int installmentNumber) {
        LoanTransactionToRepaymentScheduleMapping found = null;
        for (final LoanTransactionToRepaymentScheduleMapping mapping : txn.getLoanTransactionToRepaymentScheduleMappings()) {
            if (mapping.getLoanRepaymentScheduleInstallment() == this.installments.get(installmentNumber - 1)) {
                assertNull("one mapping per instalment", found);
                found = mapping;
            }
        }
        return found;
    }

    private static void assertMapping(final LoanTransactionToRepaymentScheduleMapping mapping, final String penalty,
            final String interest, final String principal) {
        assertNotNull(mapping);
        assertEquals(0, new BigDecimal(penalty).compareTo(zeroIfNull(mapping.getPenaltyChargesPortion())));
        assertEquals(0, new BigDecimal(interest).compareTo(zeroIfNull(mapping.getInterestPortion())));
        assertEquals(0, new BigDecimal(principal).compareTo(zeroIfNull(mapping.getPrincipalPortion())));
    }

    private static BigDecimal zeroIfNull(final BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    @Test
    public void approvedPenaltyIsCollectedFirstThenTheOldestRental() {
        final LoanTransaction txn = pay("11595", true);

        assertComponents(txn, "1042", "2661", "7892");
        assertPenaltyOutstanding("0", "0", "1603", "897", "0");
        // the oldest rental is left part-paid: 996 of its principal is still due
        assertMoney("996", this.installments.get(0).getPrincipalOutstanding(this.lkr));
        assertEquals(3, txn.getLoanTransactionToRepaymentScheduleMappings().size());
        assertMapping(mappingFor(txn, 1), "46", "2661", "7892");
        assertMapping(mappingFor(txn, 2), "897", "0", "0");
        assertMapping(mappingFor(txn, 3), "99", "0", "0");
    }

    @Test
    public void paymentSmallerThanTheApprovedPenaltyGoesEntirelyToPenalty() {
        final LoanTransaction txn = pay("500", true);

        assertComponents(txn, "500", "0", "0");
        assertPenaltyOutstanding("0", "443", "1702", "897", "0");
        assertMoney("2661", this.installments.get(0).getInterestOutstanding(this.lkr));
        assertEquals(2, txn.getLoanTransactionToRepaymentScheduleMappings().size());
    }

    @Test
    public void largePaymentAllocatesTheSameAsInstalmentByInstalment() {
        // above the amount the old walk needed to reach all of the approved penalty (24,140) both orders agree
        final LoanTransaction txn = pay("30000", true);

        assertComponents(txn, "1042", "6298", "22660");
        assertPenaltyOutstanding("0", "0", "1603", "897", "0");
        assertMoney("5689", this.installments.get(2).getPrincipalOutstanding(this.lkr));
        assertMapping(mappingFor(txn, 1), "46", "2661", "8888");
        assertMapping(mappingFor(txn, 2), "897", "2056", "9493");
        assertMapping(mappingFor(txn, 3), "99", "1581", "4279");
    }

    @Test
    public void repaymentWithoutDifferIsUnchanged() {
        final LoanTransaction txn = pay("11595", false);

        assertComponents(txn, "46", "2661", "8888");
        assertPenaltyOutstanding("0", "897", "1702", "897", "0");
        assertEquals(1, txn.getLoanTransactionToRepaymentScheduleMappings().size());
    }

    @Test
    public void otherRepaymentStrategiesAlsoCollectTheApprovedPenaltyFirst() {
        final LoanTransaction txn = pay(new InterestPrincipalPenaltyFeesOrderLoanRepaymentScheduleTransactionProcessor(), "3000", true);

        assertMoney("1042", txn.getPenaltyChargesPortion(this.lkr));
        assertPenaltyOutstanding("0", "0", "1603", "897", "0");
        // the rest follows that strategy's own order: interest before principal
        assertMoney("1958", txn.getInterestPortion(this.lkr));
        assertMoney("0", txn.getPrincipalPortion(this.lkr));
    }

    @Test
    public void scheduleRegenerationAppliesTheSameCap() {
        // interest-recalculation runs transactions through handleRepaymentSchedule, without handleTransaction first
        final LoanTransaction txn = repayment("11595", true);

        new FineractStyleLoanRepaymentScheduleTransactionProcessor().handleRepaymentSchedule(Collections.singletonList(txn), this.lkr,
                this.installments);

        assertComponents(txn, "1042", "2661", "7892");
        assertPenaltyOutstanding("0", "0", "1603", "897", "0");
    }
}
