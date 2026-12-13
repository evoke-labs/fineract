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
import static org.junit.Assert.assertSame;
import static org.mockito.Matchers.any;
import static org.mockito.Matchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

import org.apache.fineract.organisation.monetary.domain.MonetaryCurrency;
import org.apache.fineract.organisation.monetary.domain.Money;
import org.apache.fineract.organisation.monetary.domain.MoneyHelper;
import org.apache.fineract.portfolio.loanaccount.domain.Loan;
import org.apache.fineract.portfolio.loanaccount.domain.LoanRepaymentScheduleInstallment;
import org.joda.time.LocalDate;
import org.junit.Before;
import org.junit.Test;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.stubbing.Answer;

/**
 * Penalties applied after the last due date sit on an extra installment that is replaced on every run. What was
 * already accrued on it must survive, or the next periodic accrual posts it again and fails.
 */
public class PenaltyInstallmentAccrualTest {

    private static final LocalDate LAST_DUE_DATE = new LocalDate(2026, 11, 20);

    private final MonetaryCurrency currency = new MonetaryCurrency("LKR", 2, 0);
    private final List<LoanRepaymentScheduleInstallment> installments = new ArrayList<>();
    private Loan loan;

    @Before
    public void setUp() throws Exception {
        final Field roundingMode = MoneyHelper.class.getDeclaredField("roundingMode");
        roundingMode.setAccessible(true);
        roundingMode.set(null, RoundingMode.HALF_EVEN);

        this.loan = mock(Loan.class);
        when(this.loan.getCurrency()).thenReturn(this.currency);
        when(this.loan.getRepaymentScheduleInstallments()).thenReturn(this.installments);
        when(this.loan.fetchRepaymentScheduleInstallment(anyInt())).thenAnswer(new Answer<LoanRepaymentScheduleInstallment>() {

            @Override
            public LoanRepaymentScheduleInstallment answer(final InvocationOnMock invocation) {
                return PenaltyInstallmentAccrualTest.this.installments.get((Integer) invocation.getArguments()[0] - 1);
            }
        });
        doAnswer(new Answer<Void>() {

            @Override
            public Void answer(final InvocationOnMock invocation) {
                PenaltyInstallmentAccrualTest.this.installments.add((LoanRepaymentScheduleInstallment) invocation.getArguments()[0]);
                return null;
            }
        }).when(this.loan).addLoanRepaymentScheduleInstallment(any(LoanRepaymentScheduleInstallment.class));
        this.installments.add(installment(1, LAST_DUE_DATE.minusMonths(1), LAST_DUE_DATE, false));
    }

    @Test
    public void replacedPenaltyInstallmentKeepsItsAccruals() {
        final LoanRepaymentScheduleInstallment extra = installment(2, LAST_DUE_DATE, LAST_DUE_DATE.plusDays(6), true);
        extra.updateAccrualPortion(money("3"), money("5"), money("846"));
        this.installments.add(extra);

        apply(LAST_DUE_DATE.plusDays(12));

        assertEquals(2, this.installments.size());
        final LoanRepaymentScheduleInstallment replacement = this.installments.get(1);
        assertEquals(LAST_DUE_DATE, replacement.getFromDate());
        assertEquals(LAST_DUE_DATE.plusDays(12), replacement.getDueDate());
        assertAccrued("3", replacement.getInterestAccrued(this.currency));
        assertAccrued("5", replacement.getFeeAccrued(this.currency));
        assertAccrued("846", replacement.getPenaltyAccrued(this.currency));
    }

    @Test
    public void firstPenaltyInstallmentStartsWithNothingAccrued() {
        this.installments.get(0).updateAccrualPortion(money("442"), money("0"), money("4034"));

        apply(LAST_DUE_DATE.plusDays(1));

        assertEquals(2, this.installments.size());
        assertAccrued("0", this.installments.get(1).getInterestAccrued(this.currency));
        assertAccrued("0", this.installments.get(1).getPenaltyAccrued(this.currency));
        assertAccrued("4034", this.installments.get(0).getPenaltyAccrued(this.currency));
    }

    @Test
    public void installmentIsNotReplacedWhenItAlreadyCoversTheCharge() {
        final LoanRepaymentScheduleInstallment extra = installment(2, LAST_DUE_DATE, LAST_DUE_DATE.plusDays(6), true);
        this.installments.add(extra);

        apply(LAST_DUE_DATE.plusDays(6));

        assertEquals(2, this.installments.size());
        assertSame(extra, this.installments.get(1));
    }

    private void apply(final LocalDate lastChargeDate) {
        LoanWritePlatformServiceJpaRepositoryImpl.addInstallmentIfPenaltyAppliedAfterLastDueDate(this.loan, lastChargeDate);
    }

    private LoanRepaymentScheduleInstallment installment(final int number, final LocalDate from, final LocalDate due,
            final boolean extra) {
        return new LoanRepaymentScheduleInstallment(this.loan, number, from, due, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ONE, extra, null);
    }

    private Money money(final String amount) {
        return Money.of(this.currency, new BigDecimal(amount));
    }

    private void assertAccrued(final String expected, final Money actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual.getAmount()));
    }
}
