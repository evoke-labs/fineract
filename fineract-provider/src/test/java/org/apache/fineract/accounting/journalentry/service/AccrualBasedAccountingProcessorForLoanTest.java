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
package org.apache.fineract.accounting.journalentry.service;

import static org.mockito.Matchers.any;
import static org.mockito.Matchers.anyLong;
import static org.mockito.Matchers.anyString;
import static org.mockito.Matchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;

import org.apache.fineract.accounting.common.AccountingConstants.ACCRUAL_ACCOUNTS_FOR_LOAN;
import org.apache.fineract.accounting.glaccount.domain.GLAccount;
import org.apache.fineract.accounting.journalentry.data.ChargePaymentDTO;
import org.apache.fineract.accounting.journalentry.data.LoanDTO;
import org.apache.fineract.accounting.journalentry.data.LoanTransactionDTO;
import org.apache.fineract.organisation.office.domain.Office;
import org.apache.fineract.portfolio.loanaccount.data.LoanTransactionEnumData;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.runners.MockitoJUnitRunner;

/**
 * Penalties must always be recognized on a cash basis - credited to income only when collected, never accrued -
 * regardless of whether the loan product is configured for cash or accrual based accounting.
 */
@RunWith(MockitoJUnitRunner.class)
public class AccrualBasedAccountingProcessorForLoanTest {

    private static final Long LOAN_ID = 1L;
    private static final Long LOAN_PRODUCT_ID = 1L;
    private static final Long OFFICE_ID = 1L;
    private static final String CURRENCY_CODE = "USD";

    private AccountingProcessorHelper helper;
    private AccrualBasedAccountingProcessorForLoan processor;
    private Office office;

    @Before
    public void setUp() {
        this.helper = mock(AccountingProcessorHelper.class);
        this.office = mock(Office.class);
        when(this.helper.getLatestClosureByBranch(anyLong())).thenReturn(null);
        when(this.helper.getOfficeById(anyLong())).thenReturn(this.office);
        this.processor = new AccrualBasedAccountingProcessorForLoan(this.helper);
    }

    private LoanDTO loanDTOWith(final LoanTransactionDTO transaction) {
        final List<LoanTransactionDTO> transactions = new ArrayList<>();
        transactions.add(transaction);
        return new LoanDTO(LOAN_ID, LOAN_PRODUCT_ID, OFFICE_ID, CURRENCY_CODE, false, false, true, transactions);
    }

    @Test
    public void accrualTransactionNeverPostsAJournalEntryForPenalties() {
        final LoanTransactionEnumData accrualType = new LoanTransactionEnumData(10L, "accrual", "Accrual");
        final BigDecimal interest = BigDecimal.TEN;
        final BigDecimal penalties = BigDecimal.valueOf(50);
        final LoanTransactionDTO accrual = new LoanTransactionDTO(OFFICE_ID, null, "T1", new Date(), accrualType, null, null, interest,
                null, penalties, null, false, Collections.<ChargePaymentDTO> emptyList(), Collections.<ChargePaymentDTO> emptyList(),
                false);

        this.processor.createJournalEntriesForLoan(loanDTOWith(accrual));

        // interest is still accrued as usual
        verify(this.helper, org.mockito.Mockito.times(1)).createAccrualBasedJournalEntriesAndReversalsForLoan(eq(this.office),
                eq(CURRENCY_CODE), eq(ACCRUAL_ACCOUNTS_FOR_LOAN.INTEREST_RECEIVABLE.getValue()),
                eq(ACCRUAL_ACCOUNTS_FOR_LOAN.INTEREST_ON_LOANS.getValue()), eq(LOAN_PRODUCT_ID), any(Long.class), eq(LOAN_ID),
                anyString(), any(Date.class), eq(interest), eq(false));

        // no journal entry is ever posted for the penalty component of an accrual transaction
        verify(this.helper, never()).createAccrualBasedJournalEntriesAndReversalsForLoanCharges(any(Office.class), anyString(),
                eq(ACCRUAL_ACCOUNTS_FOR_LOAN.PENALTIES_RECEIVABLE.getValue()), any(Integer.class), any(Long.class), any(Long.class),
                anyString(), any(Date.class), any(BigDecimal.class), any(Boolean.class), any(List.class));
    }

    @Test
    public void repaymentCreditsPenaltyIncomeDirectlyInsteadOfTheReceivable() {
        final LoanTransactionEnumData repaymentType = new LoanTransactionEnumData(2L, "repayment", "Repayment");
        final BigDecimal penalties = BigDecimal.valueOf(25);
        final ChargePaymentDTO penaltyPayment = new ChargePaymentDTO(5L, 6L, penalties);
        final LoanTransactionDTO repayment = new LoanTransactionDTO(OFFICE_ID, null, "T2", new Date(), repaymentType, null, null, null,
                null, penalties, null, false, Collections.<ChargePaymentDTO> emptyList(), Collections.singletonList(penaltyPayment),
                false);

        final GLAccount incomeFromPenalties = mock(GLAccount.class);
        when(this.helper.getChargeSpecificAccountSplits(eq(LOAN_PRODUCT_ID), eq(ACCRUAL_ACCOUNTS_FOR_LOAN.INCOME_FROM_PENALTIES.getValue()),
                any(Long.class), eq(penalties), eq(Collections.singletonList(penaltyPayment))))
                        .thenReturn(Collections.singletonMap(incomeFromPenalties, penalties));

        this.processor.createJournalEntriesForLoan(loanDTOWith(repayment));

        verify(this.helper, never()).getChargeSpecificAccountSplits(eq(LOAN_PRODUCT_ID),
                eq(ACCRUAL_ACCOUNTS_FOR_LOAN.PENALTIES_RECEIVABLE.getValue()), any(Long.class), any(BigDecimal.class), any(List.class));
        verify(this.helper, org.mockito.Mockito.times(1)).createCreditJournalEntryOrReversalForLoan(eq(this.office), eq(CURRENCY_CODE),
                eq(LOAN_ID), eq("T2"), any(Date.class), eq(penalties), eq(false), eq(incomeFromPenalties));
    }

    @Test
    public void writeOffOfAnUncollectedPenaltyPostsNoJournalEntry() {
        final LoanTransactionEnumData writeOffType = new LoanTransactionEnumData(6L, "writeoff", "Write-off");
        final BigDecimal principal = BigDecimal.valueOf(100);
        final BigDecimal penalties = BigDecimal.valueOf(25);
        final LoanTransactionDTO writeOff = new LoanTransactionDTO(OFFICE_ID, null, "T3", new Date(), writeOffType, null, principal, null,
                null, penalties, null, false, Collections.<ChargePaymentDTO> emptyList(), Collections.<ChargePaymentDTO> emptyList(),
                false);

        final GLAccount loanPortfolio = mock(GLAccount.class);
        when(this.helper.getLinkedGLAccountForLoanProduct(eq(LOAN_PRODUCT_ID), eq(ACCRUAL_ACCOUNTS_FOR_LOAN.LOAN_PORTFOLIO.getValue()),
                any(Long.class))).thenReturn(loanPortfolio);

        this.processor.createJournalEntriesForLoan(loanDTOWith(writeOff));

        verify(this.helper, never()).getChargeSpecificAccountSplits(any(Long.class), any(Integer.class), any(Long.class),
                any(BigDecimal.class), any(List.class));
        // only the principal is written off; the uncollected penalty was never accrued, so there is nothing to reverse
        verify(this.helper, org.mockito.Mockito.times(1)).createDebitJournalEntryOrReversalForLoan(eq(this.office), eq(CURRENCY_CODE),
                eq(ACCRUAL_ACCOUNTS_FOR_LOAN.LOSSES_WRITTEN_OFF.getValue()), eq(LOAN_PRODUCT_ID), any(Long.class), eq(LOAN_ID), eq("T3"),
                any(Date.class), eq(principal), eq(false));
    }
}
