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
package org.apache.fineract.portfolio.loanaccount.guarantor.service;

import static org.junit.Assert.assertEquals;
import static org.mockito.Matchers.any;
import static org.mockito.Matchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.apache.fineract.organisation.monetary.domain.Money;
import org.apache.fineract.portfolio.account.data.AccountTransferDTO;
import org.apache.fineract.portfolio.account.service.AccountTransfersWritePlatformService;
import org.apache.fineract.portfolio.common.BusinessEventNotificationConstants.BUSINESS_ENTITY;
import org.apache.fineract.portfolio.common.BusinessEventNotificationConstants.BUSINESS_EVENTS;
import org.apache.fineract.portfolio.common.service.BusinessEventListner;
import org.apache.fineract.portfolio.common.service.BusinessEventNotifierService;
import org.apache.fineract.portfolio.loanaccount.domain.Loan;
import org.apache.fineract.portfolio.loanaccount.domain.LoanTransaction;
import org.apache.fineract.portfolio.loanaccount.guarantor.domain.Guarantor;
import org.apache.fineract.portfolio.loanaccount.guarantor.domain.GuarantorFundStatusType;
import org.apache.fineract.portfolio.loanaccount.guarantor.domain.GuarantorFundingDetails;
import org.apache.fineract.portfolio.loanaccount.guarantor.domain.GuarantorFundingRepository;
import org.apache.fineract.portfolio.loanaccount.guarantor.domain.GuarantorRepository;
import org.apache.fineract.portfolio.savings.domain.SavingsAccount;
import org.junit.Before;
import org.junit.Test;

/** A guarantor pays for loan 5 of one company (its funding is number 77) while loan 5 of another company is repaid. */
public class GuarantorDomainServiceImplTest {

    private final AccountTransfersWritePlatformService transfers = mock(AccountTransfersWritePlatformService.class);
    private final GuarantorFundingRepository fundings = mock(GuarantorFundingRepository.class);
    private final GuarantorRepository guarantors = mock(GuarantorRepository.class);
    private final List<Long> bookedAgainst = new ArrayList<>();
    private BusinessEventListner onRepayment;
    private GuarantorDomainServiceImpl service;
    private final Loan recovered = loan(new BigDecimal(100));

    private static Loan loan(final BigDecimal guarantee) {
        final Loan loan = mock(Loan.class);
        when(loan.getId()).thenReturn(5L);
        when(loan.getGuaranteeAmount()).thenReturn(guarantee);
        final Money principal = mock(Money.class);
        when(principal.getAmount()).thenReturn(new BigDecimal(1000));
        when(loan.getPrincpal()).thenReturn(principal);
        return loan;
    }

    @Before
    public void setUp() {
        final BusinessEventNotifierService events = mock(BusinessEventNotifierService.class);
        doAnswer(call -> {
            if (call.getArguments()[0] == BUSINESS_EVENTS.LOAN_MAKE_REPAYMENT) {
                this.onRepayment = (BusinessEventListner) call.getArguments()[1];
            }
            return null;
        }).when(events).addBusinessEventPostListners(any(BUSINESS_EVENTS.class), any(BusinessEventListner.class));
        final SavingsAccount savings = mock(SavingsAccount.class);
        final GuarantorFundingDetails funding = mock(GuarantorFundingDetails.class);
        when(funding.getId()).thenReturn(77L);
        when(funding.getStatus()).thenReturn(GuarantorFundStatusType.ACTIVE);
        when(funding.getLinkedSavingsAccount()).thenReturn(savings);
        when(funding.getAmountRemaining()).thenReturn(new BigDecimal(100));
        final Guarantor guarantor = mock(Guarantor.class);
        when(guarantor.getGuarantorFundDetails()).thenReturn(Collections.singletonList(funding));
        when(this.guarantors.findByLoan(any(Loan.class))).thenReturn(Collections.singletonList(guarantor));
        when(this.fundings.findOne(anyLong())).thenAnswer(call -> {
            this.bookedAgainst.add((Long) call.getArguments()[0]);
            return null;
        });
        this.service = new GuarantorDomainServiceImpl(this.guarantors, this.fundings, null, this.transfers, events, null, null);
        this.service.addListners();
    }

    private void repaid(final Loan loan) {
        final LoanTransaction repayment = mock(LoanTransaction.class);
        when(repayment.getLoan()).thenReturn(loan);
        this.onRepayment.businessEventWasExecuted(Collections.<BUSINESS_ENTITY, Object> singletonMap(BUSINESS_ENTITY.LOAN_TRANSACTION, repayment));
    }

    @Test
    public void theGuarantorsPaymentIsBookedAgainstItsFunding() {
        when(this.transfers.transferFunds(any(AccountTransferDTO.class))).thenAnswer(call -> {
            repaid(this.recovered);
            return 1L;
        });
        this.service.transaferFundsFromGuarantor(this.recovered);
        assertEquals(Collections.singletonList(77L), this.bookedAgainst);
    }

    @Test
    public void aRepaymentOfAnotherCompanysLoanWithTheSameNumberIsNot() {
        when(this.transfers.transferFunds(any(AccountTransferDTO.class))).thenAnswer(call -> {
            final Thread another = new Thread(() -> repaid(loan(BigDecimal.ZERO)));
            another.start();
            another.join();
            return 1L;
        });
        this.service.transaferFundsFromGuarantor(this.recovered);
        assertEquals(Collections.emptyList(), this.bookedAgainst);
    }
}
