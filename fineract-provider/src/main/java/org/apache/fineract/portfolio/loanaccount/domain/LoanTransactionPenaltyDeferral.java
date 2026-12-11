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

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Date;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.FetchType;
import javax.persistence.Id;
import javax.persistence.JoinColumn;
import javax.persistence.MapsId;
import javax.persistence.OneToOne;
import javax.persistence.Table;
import javax.persistence.Temporal;
import javax.persistence.TemporalType;

/**
 * Records that the officer collected only part of the outstanding penalties on a repayment; the rest is deferred. The
 * row is the deferral history and is read back whenever the transaction is re-processed.
 */
@Entity
@Table(name = "m_loan_transaction_penalty_deferral")
public class LoanTransactionPenaltyDeferral implements Serializable {

    private static final long serialVersionUID = 1L;

    @Id
    @Column(name = "loan_transaction_id", nullable = false)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @MapsId
    @JoinColumn(name = "loan_transaction_id", nullable = false)
    private LoanTransaction loanTransaction;

    @Column(name = "loan_id", nullable = false)
    private Long loanId;

    @Column(name = "penalty_amount_to_collect", scale = 6, precision = 19, nullable = false)
    private BigDecimal penaltyAmountToCollect;

    @Column(name = "penalty_outstanding_before", scale = 6, precision = 19, nullable = false)
    private BigDecimal penaltyOutstandingBefore;

    @Column(name = "deferred_amount", scale = 6, precision = 19, nullable = false)
    private BigDecimal deferredAmount;

    @Column(name = "deferred_by_user_id")
    private Long deferredByUserId;

    @Column(name = "deferred_on", nullable = false)
    @Temporal(TemporalType.TIMESTAMP)
    private Date deferredOn;

    protected LoanTransactionPenaltyDeferral() {}

    public LoanTransactionPenaltyDeferral(final LoanTransaction loanTransaction, final Long loanId, final BigDecimal penaltyAmountToCollect,
            final BigDecimal penaltyOutstandingBefore, final Long deferredByUserId, final Date deferredOn) {
        this.loanTransaction = loanTransaction;
        this.loanId = loanId;
        this.penaltyAmountToCollect = penaltyAmountToCollect;
        this.penaltyOutstandingBefore = penaltyOutstandingBefore;
        this.deferredAmount = penaltyOutstandingBefore.subtract(penaltyAmountToCollect).max(BigDecimal.ZERO);
        this.deferredByUserId = deferredByUserId;
        this.deferredOn = deferredOn;
    }

    public BigDecimal getPenaltyAmountToCollect() {
        return this.penaltyAmountToCollect;
    }

    public BigDecimal getPenaltyOutstandingBefore() {
        return this.penaltyOutstandingBefore;
    }

    public BigDecimal getDeferredAmount() {
        return this.deferredAmount;
    }

    /** Copy for the replacement transaction created when a repayment is re-processed. History values are kept. */
    public LoanTransactionPenaltyDeferral copyFor(final LoanTransaction newOwner) {
        return new LoanTransactionPenaltyDeferral(newOwner, this.loanId, this.penaltyAmountToCollect, this.penaltyOutstandingBefore,
                this.deferredByUserId, this.deferredOn);
    }
}
