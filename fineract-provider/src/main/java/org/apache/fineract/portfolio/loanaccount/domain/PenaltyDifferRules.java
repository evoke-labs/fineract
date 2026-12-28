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
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.List;
import java.util.Locale;
import org.apache.fineract.infrastructure.core.exception.GeneralPlatformDomainRuleException;
import org.apache.fineract.organisation.monetary.domain.MonetaryCurrency;
import org.apache.fineract.portfolio.loanaccount.data.PenaltyDifferRequestData;
import org.joda.time.LocalDate;
import org.joda.time.format.DateTimeFormat;
import org.joda.time.format.DateTimeFormatter;

/**
 * Pure rules for deferring (differing) part of a loan's penalties on a same-day repayment.
 */
public final class PenaltyDifferRules {

    private static final String PREFIX = "error.msg.loan.penalty.differ.";
    private static final String APPROVED = "APPROVED";
    private static final String EXPIRED = "EXPIRED";
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormat.forPattern("d MMMM yyyy").withLocale(Locale.ENGLISH);

    private PenaltyDifferRules() {}

    public static void validateForRepayment(final PenaltyDifferRequestData request, final Long requestId, final Long loanId,
            final LocalDate today, final LocalDate transactionDate) {
        // default messages are shown to the cashier: no internal ids, in the user's terms; the args keep the ids for the logs
        if (request == null) {
            throw new GeneralPlatformDomainRuleException(PREFIX + "not.found",
                    "The penalty differ sent with this repayment was not found. Reopen the repayment and try again.", requestId);
        }
        if (request.getLoanId() == null || !request.getLoanId().equals(loanId)) {
            throw new GeneralPlatformDomainRuleException(PREFIX + "not.for.loan",
                    "The penalty differ sent with this repayment was approved for a different loan.", requestId, loanId);
        }
        if (request.getLoanTransactionId() != null) {
            throw alreadyUsed(requestId);
        }
        // the day-end job marks unused approvals EXPIRED; report that like an approval dated another day
        if (EXPIRED.equals(request.getStatus())) {
            throw expired(request, requestId);
        }
        if (!APPROVED.equals(request.getStatus())) {
            throw new GeneralPlatformDomainRuleException(PREFIX + "not.approved",
                    "The penalty differ for this loan " + describeNotApproved(request.getStatus()) + ", so it cannot be used.",
                    requestId, request.getStatus());
        }
        if (request.getValidOn() == null || !request.getValidOn().equals(today)) {
            throw expired(request, requestId);
        }
        if (transactionDate == null || !transactionDate.equals(today)) {
            throw new GeneralPlatformDomainRuleException(PREFIX + "transaction.date.not.today",
                    "A repayment with a penalty differ must be dated today (" + DATE_FORMAT.print(today) + ").", requestId, today);
        }
    }

    /** The loan's figures must not change while an approver is deciding a differ. {@code action}: "waive interest". */
    public static GeneralPlatformDomainRuleException pendingApproval(final Long loanId, final String action) {
        return new GeneralPlatformDomainRuleException(PREFIX + "pending.approval", "This loan has a penalty differ waiting for approval."
                + " It must be approved, rejected or cancelled before you can " + action + ".", loanId);
    }

    /** Recovery repayments (written-off loans) never carry a differ. */
    public static GeneralPlatformDomainRuleException notAllowedOnRecoveryRepayment(final Long requestId) {
        return new GeneralPlatformDomainRuleException(PREFIX + "not.allowed.for.recovery.repayment",
                "A penalty differ cannot be used on a recovery repayment.", requestId);
    }

    /** The approval was consumed by another repayment (or between the check and the update). */
    public static GeneralPlatformDomainRuleException alreadyUsed(final Long requestId) {
        return new GeneralPlatformDomainRuleException(PREFIX + "already.used",
                "The approved penalty differ for this loan has already been used.", requestId);
    }

    /**
     * A repayment with a differ may not overpay the loan: the deferred penalty is still due, so the excess would be booked as
     * an overpayment and the loan marked OVERPAID. {@code maximumPayable} is the part of the repayment the loan could take.
     */
    public static GeneralPlatformDomainRuleException overpayment(final Long requestId, final BigDecimal maximumPayable,
            final String currencyCode) {
        return new GeneralPlatformDomainRuleException(PREFIX + "overpayment",
                "This repayment is more than the loan's balance after the penalty differ. The most that can be paid with this"
                        + " penalty differ is " + money(currencyCode, maximumPayable) + ".",
                requestId, maximumPayable);
    }

    private static GeneralPlatformDomainRuleException expired(final PenaltyDifferRequestData request, final Long requestId) {
        final String approvedFor = request.getValidOn() == null ? "" : " It was approved for " + DATE_FORMAT.print(request.getValidOn())
                + " only.";
        return new GeneralPlatformDomainRuleException(PREFIX + "expired",
                "The penalty differ for this loan has expired." + approvedFor, requestId, request.getValidOn());
    }

    private static String describeNotApproved(final String status) {
        if ("PENDING".equals(status)) { return "is still waiting for approval"; }
        if ("REJECTED".equals(status)) { return "was rejected"; }
        if ("CANCELLED".equals(status)) { return "was cancelled"; }
        if ("USED".equals(status)) { return "has already been used"; }
        return "is not approved";
    }

    private static String money(final String currencyCode, final BigDecimal amount) {
        final String formatted = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.ENGLISH)).format(amount);
        return currencyCode == null ? formatted : currencyCode + " " + formatted;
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
