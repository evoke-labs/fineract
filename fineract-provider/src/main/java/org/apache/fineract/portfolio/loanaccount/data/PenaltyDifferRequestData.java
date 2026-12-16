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
package org.apache.fineract.portfolio.loanaccount.data;

import java.math.BigDecimal;
import org.joda.time.LocalDate;

/**
 * A row of the penalty differ request table, as needed to validate a repayment that uses it.
 */
public class PenaltyDifferRequestData {

    private final Long id;
    private final Long loanId;
    private final String status;
    private final LocalDate validOn;
    private final BigDecimal differAmount;
    private final Long loanTransactionId;

    public PenaltyDifferRequestData(final Long id, final Long loanId, final String status, final LocalDate validOn,
            final BigDecimal differAmount, final Long loanTransactionId) {
        this.id = id;
        this.loanId = loanId;
        this.status = status;
        this.validOn = validOn;
        this.differAmount = differAmount;
        this.loanTransactionId = loanTransactionId;
    }

    public Long getId() {
        return this.id;
    }

    public Long getLoanId() {
        return this.loanId;
    }

    public String getStatus() {
        return this.status;
    }

    public LocalDate getValidOn() {
        return this.validOn;
    }

    public BigDecimal getDifferAmount() {
        return this.differAmount;
    }

    public Long getLoanTransactionId() {
        return this.loanTransactionId;
    }
}
