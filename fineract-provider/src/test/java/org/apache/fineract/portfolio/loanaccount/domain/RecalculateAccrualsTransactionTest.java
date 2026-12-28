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
package org.apache.fineract.portfolio.loanaccount.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Matchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.apache.fineract.infrastructure.configuration.domain.ConfigurationDomainService;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.exception.GeneralPlatformDomainRuleException;
import org.apache.fineract.infrastructure.core.service.RoutingDataSource;
import org.apache.fineract.infrastructure.core.service.ThreadLocalContextUtil;
import org.apache.fineract.organisation.monetary.domain.ApplicationCurrency;
import org.apache.fineract.organisation.monetary.domain.ApplicationCurrencyRepositoryWrapper;
import org.apache.fineract.organisation.monetary.domain.MonetaryCurrency;
import org.apache.fineract.organisation.monetary.domain.MoneyHelper;
import org.apache.fineract.portfolio.loanaccount.service.LoanAccrualPlatformService;
import org.apache.fineract.portfolio.loanaccount.service.LoanAccrualPlatformServiceImpl;
import org.apache.fineract.portfolio.loanaccount.service.LoanAccrualWritePlatformService;
import org.apache.fineract.portfolio.loanaccount.service.LoanReadPlatformService;
import org.apache.fineract.portfolio.loanproduct.domain.LoanProductRelatedDetail;
import org.joda.time.LocalDate;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.InjectMocks;
import org.mockito.MockitoAnnotations;
import org.mockito.stubbing.Answer;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * A repayment, its undo and the other requests that change a loan recalculate its accruals before they commit. That belongs
 * in their own transaction: another connection waits for the rows they have locked, until the lock limit ends the request.
 */
public class RecalculateAccrualsTransactionTest {

    private static final LocalDate ACCRUED_TILL = new LocalDate(2026, 11, 20);
    private static final FineractPlatformTenant TENANT = new FineractPlatformTenant(1L, "accruals", "accruals", "Asia/Colombo",
            null);

    private final List<String> steps = new ArrayList<>();
    private Thread writtenOn;
    private boolean writtenInTheTransaction;
    private Exception failure;

    private final LoanAccrualWritePlatformService accruals = mock(LoanAccrualWritePlatformService.class,
            (Answer<Object>) invocation -> {
                this.steps.add("accruals");
                this.writtenOn = Thread.currentThread();
                this.writtenInTheTransaction = TransactionSynchronizationManager.isActualTransactionActive();
                if (this.failure != null) { throw this.failure; }
                return null;
            });
    // the service of the jobs, which gives each loan to another thread; here for a recalculation that goes through it
    private final LoanAccrualPlatformService jobs = spy(new LoanAccrualPlatformServiceImpl(mock(LoanReadPlatformService.class),
            this.accruals, mock(RoutingDataSource.class)));
    private final LoanRepositoryWrapper loans = mock(LoanRepositoryWrapper.class);
    private final LoanTransactionRepository transactions = mock(LoanTransactionRepository.class);
    private final ConfigurationDomainService configuration = mock(ConfigurationDomainService.class);
    private final ApplicationCurrencyRepositoryWrapper currencies = mock(ApplicationCurrencyRepositoryWrapper.class);
    private final Loan loan = mock(Loan.class);

    @InjectMocks
    private LoanAccountDomainServiceJpa service;

    @Before
    public void aRequestThatHasChangedALoanWithAccruals() {
        MockitoAnnotations.initMocks(this);
        when(this.configuration.getRoundingMode()).thenReturn(BigDecimal.ROUND_HALF_EVEN);
        final MoneyHelper rounding = new MoneyHelper();
        ReflectionTestUtils.setField(rounding, "configurationDomainService", this.configuration);
        rounding.someFunction();
        doAnswer(invocation -> this.steps.add("flush")).when(this.loans).flush();
        when(this.currencies.findOneWithNotFoundDetection(any(MonetaryCurrency.class))).thenReturn(mock(ApplicationCurrency.class));

        final LoanProductRelatedDetail terms = mock(LoanProductRelatedDetail.class);
        when(terms.isInterestRecalculationEnabled()).thenReturn(true);
        when(this.loan.getId()).thenReturn(7L);
        when(this.loan.repaymentScheduleDetail()).thenReturn(terms);
        when(this.loan.isPeriodicAccrualAccountingEnabledOnLoanProduct()).thenReturn(true);
        when(this.loan.status()).thenReturn(LoanStatus.ACTIVE);
        when(this.loan.getAccruedTill()).thenReturn(ACCRUED_TILL);
        when(this.loan.getMaturityDate()).thenReturn(ACCRUED_TILL.plusMonths(1));
        when(this.loan.getCurrency()).thenReturn(new MonetaryCurrency("LKR", 2, 0));
        when(this.loan.getRepaymentScheduleInstallments()).thenReturn(
                Collections.singletonList(new LoanRepaymentScheduleInstallment(this.loan, 1, ACCRUED_TILL.minusMonths(1), ACCRUED_TILL,
                        BigDecimal.TEN, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, false, null)));

        ThreadLocalContextUtil.setTenant(TENANT);
        TransactionSynchronizationManager.setActualTransactionActive(true);
    }

    @After
    public void nothingIsLeftOnTheThread() {
        TransactionSynchronizationManager.setActualTransactionActive(false);
        ThreadLocalContextUtil.clearRequest();
    }

    @Test
    public void theAccrualsAreWrittenInTheTransactionOfTheRequest() {
        this.service.recalculateAccruals(this.loan);

        assertSame("another thread has another connection", Thread.currentThread(), this.writtenOn);
        assertTrue(this.writtenInTheTransaction);
        assertSame(TENANT, ThreadLocalContextUtil.getTenant());
    }

    @Test
    public void whatJpaStillHoldsBackIsWrittenBeforeThem() {
        this.service.recalculateAccruals(this.loan);

        assertEquals(Arrays.asList("flush", "accruals"), this.steps);
    }

    @Test
    public void anAccrualThatFailsEndsTheRequest() {
        this.failure = new IllegalStateException("the books are closed");
        try {
            this.service.recalculateAccruals(this.loan);
            fail("the request would commit without its accruals");
        } catch (final GeneralPlatformDomainRuleException e) {
            assertEquals("error.msg.accrual.exception", e.getGlobalisationMessageCode());
            assertEquals("failed to add accrual transaction for loan 7 with message the books are closed", e.getDefaultUserMessage()
                    .trim());
        }
    }

    @Test
    public void accrualsThatTheLoanInMemoryDoesNotKnowAreNotBookedAgain() {
        when(this.transactions.countNotReversed(7L, LoanTransactionType.ACCRUAL.getValue())).thenReturn(1L);
        try {
            this.service.recalculateAccruals(this.loan);
            fail("the accruals of the first recalculation in this transaction would be booked twice");
        } catch (final GeneralPlatformDomainRuleException e) {
            assertEquals("error.msg.accrual.exception", e.getGlobalisationMessageCode());
            assertEquals(Collections.singletonList("flush"), this.steps);
        }
    }
}
