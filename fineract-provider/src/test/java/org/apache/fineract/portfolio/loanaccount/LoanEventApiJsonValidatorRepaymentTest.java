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
import static org.junit.Assert.fail;

import org.apache.fineract.infrastructure.core.exception.PlatformApiDataValidationException;
import org.apache.fineract.infrastructure.core.exception.UnsupportedParameterException;
import org.apache.fineract.infrastructure.core.serialization.FromJsonHelper;
import org.apache.fineract.portfolio.loanaccount.serialization.LoanEventApiJsonValidator;
import org.junit.Test;

public class LoanEventApiJsonValidatorRepaymentTest {

    private final LoanEventApiJsonValidator validator = new LoanEventApiJsonValidator(new FromJsonHelper(), null);

    private static final String BASE = "\"locale\":\"en\",\"dateFormat\":\"dd MMMM yyyy\",\"transactionDate\":\"16 December 2026\","
            + "\"transactionAmount\":\"1000\",\"paymentTypeId\":1";

    private static String json(final String extra) {
        return "{" + BASE + extra + "}";
    }

    @Test
    public void acceptsRepaymentWithoutDiffer() {
        this.validator.validateNewRepaymentTransaction(json(""));
    }

    @Test
    public void acceptsRepaymentWithPenaltyDifferId() {
        this.validator.validateNewRepaymentTransaction(json(",\"penaltyDifferId\":12"));
    }

    @Test
    public void rejectsNonPositivePenaltyDifferId() {
        assertValidationError(json(",\"penaltyDifferId\":0"), "penaltyDifferId");
        assertValidationError(json(",\"penaltyDifferId\":-1"), "penaltyDifferId");
    }

    @Test
    public void acceptsThePrepayMark() {
        this.validator.validateNewRepaymentTransaction(json(",\"prepayLoan\":true"));
    }

    @Test(expected = UnsupportedParameterException.class)
    public void rejectsPenaltyAmountToCollect() {
        this.validator.validateNewRepaymentTransaction(json(",\"penaltyAmountToCollect\":\"100\""));
    }

    private void assertValidationError(final String json, final String parameter) {
        try {
            this.validator.validateNewRepaymentTransaction(json);
            fail("expected validation error for " + json);
        } catch (final PlatformApiDataValidationException e) {
            assertEquals(parameter, e.getErrors().get(0).getParameterName());
        }
    }
}
