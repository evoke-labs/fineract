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

import java.math.BigDecimal;
import java.util.List;
import org.apache.fineract.infrastructure.core.exception.GeneralPlatformDomainRuleException;
import org.apache.fineract.organisation.monetary.domain.MonetaryCurrency;
import org.apache.fineract.portfolio.loanaccount.data.PenaltyDifferRequestData;
import org.joda.time.LocalDate;

/**
 * Pure rules for deferring (differing) part of a loan's penalties on a same-day repayment.
 */
public final class PenaltyDifferRules {

    private static final String PREFIX = "error.msg.loan.penalty.differ.";
    private static final String APPROVED = "APPROVED";
    private static final String EXPIRED = "EXPIRED";

    private PenaltyDifferRules() {}

    public static void validateForRepayment(final PenaltyDifferRequestData request, final Long requestId, final Long loanId,
            final LocalDate today, final LocalDate transactionDate) {
        if (request == null) {
            throw new GeneralPlatformDomainRuleException(PREFIX + "not.found", "Penalty differ request " + requestId + " was not found",
                    requestId);
        }
        if (request.getLoanId() == null || !request.getLoanId().equals(loanId)) {
            throw new GeneralPlatformDomainRuleException(PREFIX + "not.for.loan",
                    "Penalty differ request " + requestId + " does not belong to loan " + loanId, requestId, loanId);
        }
        if (request.getLoanTransactionId() != null) {
            throw new GeneralPlatformDomainRuleException(PREFIX + "already.used",
                    "Penalty differ request " + requestId + " has already been used", requestId);
        }
        // the day-end job marks unused approvals EXPIRED; report that like an approval dated another day
        if (EXPIRED.equals(request.getStatus())) {
            throw expired(request, requestId);
        }
        if (!APPROVED.equals(request.getStatus())) {
            throw new GeneralPlatformDomainRuleException(PREFIX + "not.approved", "Penalty differ request " + requestId
                    + " is not approved (status " + request.getStatus() + ")", requestId, request.getStatus());
        }
        if (request.getValidOn() == null || !request.getValidOn().equals(today)) {
            throw expired(request, requestId);
        }
        if (transactionDate == null || !transactionDate.equals(today)) {
            throw new GeneralPlatformDomainRuleException(PREFIX + "transaction.date.not.today",
                    "Penalty differ request " + requestId + " can only be used for a repayment dated " + today, requestId, today);
        }
    }

    private static GeneralPlatformDomainRuleException expired(final PenaltyDifferRequestData request, final Long requestId) {
        return new GeneralPlatformDomainRuleException(PREFIX + "expired",
                "Penalty differ request " + requestId + " was valid only on " + request.getValidOn(), requestId, request.getValidOn());
    }

    /** Penalty to collect: outstanding minus the deferred amount, never below zero. */
    public static BigDecimal amountToCollect(final BigDecimal penaltyOutstanding, final BigDecimal differAmount) {
        final BigDecimal collect = penaltyOutstanding.subtract(differAmount);
        return collect.signum() < 0 ? BigDecimal.ZERO : collect;
    }

    /** Total penalty charges outstanding across all installments. */
    public static BigDecimal penaltyOutstanding(final List<LoanRepaymentScheduleInstallment> installments,
            final MonetaryCurrency currency) {
        BigDecimal penaltyOutstanding = BigDecimal.ZERO;
        for (final LoanRepaymentScheduleInstallment installment : installments) {
            penaltyOutstanding = penaltyOutstanding.add(installment.getPenaltyChargesOutstanding(currency).getAmount());
        }
        return penaltyOutstanding;
    }
}
