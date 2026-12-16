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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Matchers.any;
import static org.mockito.Matchers.anyBoolean;
import static org.mockito.Matchers.anyString;
import static org.mockito.Matchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyZeroInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import org.apache.fineract.infrastructure.core.api.JsonCommand;
import org.apache.fineract.infrastructure.core.data.CommandProcessingResult;
import org.apache.fineract.infrastructure.core.data.CommandProcessingResultBuilder;
import org.apache.fineract.infrastructure.core.exception.GeneralPlatformDomainRuleException;
import org.apache.fineract.infrastructure.core.serialization.FromJsonHelper;
import org.apache.fineract.infrastructure.core.service.DateUtils;
import org.apache.fineract.infrastructure.core.service.RoutingDataSource;
import org.apache.fineract.organisation.monetary.domain.MonetaryCurrency;
import org.apache.fineract.organisation.monetary.domain.Money;
import org.apache.fineract.organisation.monetary.domain.MoneyHelper;
import org.apache.fineract.portfolio.loanaccount.MonetaryCurrencyBuilder;
import org.apache.fineract.portfolio.loanaccount.data.HolidayDetailDTO;
import org.apache.fineract.portfolio.loanaccount.data.PenaltyDifferRequestData;
import org.apache.fineract.portfolio.loanaccount.domain.Loan;
import org.apache.fineract.portfolio.loanaccount.domain.LoanAccountDomainService;
import org.apache.fineract.portfolio.loanaccount.domain.LoanRepaymentScheduleInstallment;
import org.apache.fineract.portfolio.loanaccount.domain.LoanStatus;
import org.apache.fineract.portfolio.loanaccount.domain.LoanTransaction;
import org.apache.fineract.portfolio.loanaccount.serialization.LoanEventApiJsonValidator;
import org.apache.fineract.portfolio.paymentdetail.domain.PaymentDetail;
import org.apache.fineract.portfolio.paymentdetail.service.PaymentDetailWritePlatformService;
import org.joda.time.LocalDate;
import org.joda.time.format.DateTimeFormat;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

/** The repayment write path locks, checks and consumes a penalty differ approval. */
public class PenaltyDifferRepaymentTest {

    private static final Long LOAN_ID = 5L;
    private static final Long DIFFER_ID = 12L;
    private static final Long REPAYMENT_ID = 555L;

    private final MonetaryCurrency lkr = new MonetaryCurrencyBuilder().withCode("LKR").withDigitsAfterDecimal(2).build();
    private final FromJsonHelper fromJsonHelper = new FromJsonHelper();

    private PenaltyDifferRequestJdbcRepository differRepository;
    private LoanAccountDomainService domainService;
    private PaymentDetailWritePlatformService paymentDetailService;
    private Loan loan;
    private LoanTransaction repayment;
    private LoanWritePlatformServiceJpaRepositoryImpl service;
    private LocalDate today;

    @Before
    public void setUp() throws Exception {
        final Field roundingMode = MoneyHelper.class.getDeclaredField("roundingMode");
        roundingMode.setAccessible(true);
        roundingMode.set(null, RoundingMode.HALF_EVEN);

        this.today = DateUtils.getLocalDateOfTenant();
        this.differRepository = mock(PenaltyDifferRequestJdbcRepository.class);
        this.domainService = mock(LoanAccountDomainService.class);
        this.paymentDetailService = mock(PaymentDetailWritePlatformService.class);

        this.loan = mock(Loan.class);
        when(this.loan.getCurrency()).thenReturn(this.lkr);
        when(this.loan.getCurrencyCode()).thenReturn("LKR");
        when(this.loan.status()).thenReturn(LoanStatus.ACTIVE);
        withPenaltyOutstanding("60", "40");
        final LoanAssembler loanAssembler = mock(LoanAssembler.class);
        when(loanAssembler.assembleFrom(LOAN_ID)).thenReturn(this.loan);

        this.repayment = mock(LoanTransaction.class);
        when(this.repayment.getId()).thenReturn(REPAYMENT_ID);
        when(this.repayment.getOverPaymentPortion(this.lkr)).thenReturn(Money.zero(this.lkr));
        when(this.domainService.makeRepayment(any(Loan.class), any(CommandProcessingResultBuilder.class), any(LocalDate.class),
                any(BigDecimal.class), any(PaymentDetail.class), anyString(), anyString(), anyBoolean(), anyBoolean(),
                any(HolidayDetailDTO.class), anyBoolean(), anyBoolean(), any(BigDecimal.class))).thenReturn(this.repayment);

        // only the collaborators makeLoanRepayment touches are provided
        this.service = new LoanWritePlatformServiceJpaRepositoryImpl(null, new LoanEventApiJsonValidator(this.fromJsonHelper, null),
                null, loanAssembler, this.domainService, null, null, null, null, null, null, null, this.paymentDetailService, null,
                null, null, null, null, null, null, null, null, this.fromJsonHelper, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, mock(RoutingDataSource.class), null, this.differRepository);
    }

    private void withPenaltyOutstanding(final String... penalties) {
        final LoanRepaymentScheduleInstallment[] installments = new LoanRepaymentScheduleInstallment[penalties.length];
        for (int i = 0; i < penalties.length; i++) {
            installments[i] = new LoanRepaymentScheduleInstallment(this.loan, i + 1, this.today.minusMonths(2 - i),
                    this.today.minusMonths(1 - i), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal(penalties[i]), false,
                    null);
        }
        when(this.loan.getRepaymentScheduleInstallments()).thenReturn(Arrays.asList(installments));
    }

    private PenaltyDifferRequestData request(final String status, final LocalDate validOn, final Long loanTransactionId) {
        return new PenaltyDifferRequestData(DIFFER_ID, LOAN_ID, status, validOn, new BigDecimal("30.00"), loanTransactionId);
    }

    private CommandProcessingResult repay(final String extraJson) {
        return repay(extraJson, false);
    }

    private CommandProcessingResult repay(final String extraJson, final boolean isRecoveryRepayment) {
        final String json = "{\"locale\":\"en\",\"dateFormat\":\"dd MMMM yyyy\",\"transactionDate\":\""
                + DateTimeFormat.forPattern("dd MMMM yyyy").print(this.today) + "\",\"transactionAmount\":\"1000\",\"paymentTypeId\":1"
                + extraJson + "}";
        final JsonCommand command = JsonCommand.from(json, this.fromJsonHelper.parse(json), this.fromJsonHelper, null, null, null, null,
                null, LOAN_ID, null, null, null, null, null, null);
        return this.service.makeLoanRepayment(LOAN_ID, command, isRecoveryRepayment);
    }

    private CommandProcessingResult repayWithDiffer() {
        return repay(",\"penaltyDifferId\":" + DIFFER_ID);
    }

    private void assertRefusedBeforePosting(final String code) {
        try {
            repayWithDiffer();
            fail("expected " + code);
        } catch (final GeneralPlatformDomainRuleException e) {
            assertEquals("error.msg.loan.penalty.differ." + code, e.getGlobalisationMessageCode());
        }
        verifyZeroInteractions(this.domainService, this.paymentDetailService);
        verify(this.differRepository, never()).markUsed(any(Long.class), any(Long.class));
    }

    private BigDecimal capPassedToMakeRepayment() {
        final ArgumentCaptor<BigDecimal> cap = ArgumentCaptor.forClass(BigDecimal.class);
        verify(this.domainService).makeRepayment(eq(this.loan), any(CommandProcessingResultBuilder.class), eq(this.today),
                any(BigDecimal.class), any(PaymentDetail.class), anyString(), anyString(), anyBoolean(), anyBoolean(),
                any(HolidayDetailDTO.class), anyBoolean(), anyBoolean(), cap.capture());
        return cap.getValue();
    }

    @Test
    public void usedRequestIsRefusedBeforeAnythingIsPosted() {
        when(this.differRepository.findForUpdate(DIFFER_ID)).thenReturn(request("USED", this.today, 99L));
        assertRefusedBeforePosting("already.used");
    }

    @Test
    public void expiredRequestIsRefusedBeforeAnythingIsPosted() {
        when(this.differRepository.findForUpdate(DIFFER_ID)).thenReturn(request("APPROVED", this.today.minusDays(1), null));
        assertRefusedBeforePosting("expired");
    }

    @Test
    public void checkerApprovalAfterTheDayEndJobIsRefusedAsExpired() {
        // maker-checker re-runs the repayment at approval time; by then the 23:55 job has set the request to EXPIRED
        when(this.differRepository.findForUpdate(DIFFER_ID)).thenReturn(request("EXPIRED", this.today.minusDays(1), null));
        assertRefusedBeforePosting("expired");
    }

    @Test
    public void missingRequestIsRefusedBeforeAnythingIsPosted() {
        assertRefusedBeforePosting("not.found");
    }

    @Test
    public void repaymentCollectsOutstandingMinusDifferThenConsumesTheRequest() {
        when(this.differRepository.findForUpdate(DIFFER_ID)).thenReturn(request("APPROVED", this.today, null));
        when(this.differRepository.markUsed(DIFFER_ID, REPAYMENT_ID)).thenReturn(1);

        final CommandProcessingResult result = repayWithDiffer();

        assertEquals(0, new BigDecimal("70").compareTo(capPassedToMakeRepayment()));
        final InOrder order = inOrder(this.differRepository, this.domainService);
        order.verify(this.differRepository).findForUpdate(DIFFER_ID);
        order.verify(this.domainService).makeRepayment(any(Loan.class), any(CommandProcessingResultBuilder.class), any(LocalDate.class),
                any(BigDecimal.class), any(PaymentDetail.class), anyString(), anyString(), anyBoolean(), anyBoolean(),
                any(HolidayDetailDTO.class), anyBoolean(), anyBoolean(), any(BigDecimal.class));
        order.verify(this.differRepository).markUsed(DIFFER_ID, REPAYMENT_ID);
        assertEquals(DIFFER_ID, result.getChanges().get("penaltyDifferId"));
    }

    @Test
    public void requestIsStillConsumedWhenNoPenaltyIsOutstanding() {
        withPenaltyOutstanding("0");
        when(this.differRepository.findForUpdate(DIFFER_ID)).thenReturn(request("APPROVED", this.today, null));
        when(this.differRepository.markUsed(DIFFER_ID, REPAYMENT_ID)).thenReturn(1);

        repayWithDiffer();

        assertEquals(0, BigDecimal.ZERO.compareTo(capPassedToMakeRepayment()));
        verify(this.differRepository).markUsed(DIFFER_ID, REPAYMENT_ID);
    }

    @Test
    public void repaymentFailsWhenTheRequestWasConsumedMeanwhile() {
        when(this.differRepository.findForUpdate(DIFFER_ID)).thenReturn(request("APPROVED", this.today, null));
        when(this.differRepository.markUsed(DIFFER_ID, REPAYMENT_ID)).thenReturn(0);
        try {
            repayWithDiffer();
            fail("expected already.used");
        } catch (final GeneralPlatformDomainRuleException e) {
            assertEquals("error.msg.loan.penalty.differ.already.used", e.getGlobalisationMessageCode());
        }
    }

    @Test
    public void repaymentAboveTheBalanceAfterTheDifferIsRefusedWithTheMaximumPayable() {
        // the penalty budget is spent and Rs 20 of the Rs 1,000 is left over: it would become an overpayment (loan OVERPAID)
        // while the deferred penalty is still due
        when(this.differRepository.findForUpdate(DIFFER_ID)).thenReturn(request("APPROVED", this.today, null));
        when(this.differRepository.markUsed(DIFFER_ID, REPAYMENT_ID)).thenReturn(1);
        when(this.repayment.getOverPaymentPortion(this.lkr)).thenReturn(Money.of(this.lkr, new BigDecimal("20")));
        try {
            repayWithDiffer();
            fail("expected overpayment");
        } catch (final GeneralPlatformDomainRuleException e) {
            assertEquals("error.msg.loan.penalty.differ.overpayment", e.getGlobalisationMessageCode());
            assertTrue(e.getDefaultUserMessage(), e.getDefaultUserMessage().contains("LKR 980.00"));
            assertFalse(e.getDefaultUserMessage(), e.getDefaultUserMessage().contains(String.valueOf(DIFFER_ID)));
        }
        verify(this.differRepository, never()).markUsed(any(Long.class), any(Long.class));
    }

    @Test
    public void repaymentThatLeavesTheLoanOverpaidIsRefused() {
        when(this.differRepository.findForUpdate(DIFFER_ID)).thenReturn(request("APPROVED", this.today, null));
        when(this.loan.status()).thenReturn(LoanStatus.OVERPAID);
        try {
            repayWithDiffer();
            fail("expected overpayment");
        } catch (final GeneralPlatformDomainRuleException e) {
            assertEquals("error.msg.loan.penalty.differ.overpayment", e.getGlobalisationMessageCode());
        }
        verify(this.differRepository, never()).markUsed(any(Long.class), any(Long.class));
    }

    @Test
    public void overpaymentWithoutDifferIsLeftToFineract() {
        when(this.repayment.getOverPaymentPortion(this.lkr)).thenReturn(Money.of(this.lkr, new BigDecimal("20")));

        repay("");

        verifyZeroInteractions(this.differRepository);
    }

    @Test
    public void recoveryRepaymentRefusesADiffer() {
        try {
            repay(",\"penaltyDifferId\":" + DIFFER_ID, true);
            fail("expected not.allowed.for.recovery.repayment");
        } catch (final GeneralPlatformDomainRuleException e) {
            assertEquals("error.msg.loan.penalty.differ.not.allowed.for.recovery.repayment", e.getGlobalisationMessageCode());
        }
        verifyZeroInteractions(this.differRepository, this.domainService, this.paymentDetailService);
    }

    @Test
    public void repaymentWithoutDifferIsUnchanged() {
        final CommandProcessingResult result = repay("");

        assertNull(capPassedToMakeRepayment());
        verifyZeroInteractions(this.differRepository);
        assertFalse(result.getChanges().containsKey("penaltyDifferId"));
    }
}
