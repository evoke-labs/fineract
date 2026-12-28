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
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyZeroInteractions;
import static org.mockito.Mockito.when;

import org.apache.fineract.infrastructure.core.api.JsonCommand;
import org.apache.fineract.infrastructure.core.exception.GeneralPlatformDomainRuleException;
import org.apache.fineract.infrastructure.core.serialization.FromJsonHelper;
import org.apache.fineract.infrastructure.core.service.RoutingDataSource;
import org.apache.fineract.infrastructure.security.service.PlatformSecurityContext;
import org.apache.fineract.portfolio.loanaccount.domain.LoanCharge;
import org.apache.fineract.portfolio.loanaccount.domain.LoanChargeRepository;
import org.apache.fineract.portfolio.loanaccount.serialization.LoanEventApiJsonValidator;
import org.junit.Before;
import org.junit.Test;

/** Prepay, waive interest, waive penalty and foreclosure wait while a penalty differ is waiting for approval. */
public class PenaltyDifferPendingGuardTest {

    private static final Long LOAN_ID = 5L;
    private static final Long CHARGE_ID = 41L;
    private static final Long HELD_COMMAND_ID = 900L;
    private static final String MONEY = "\"locale\":\"en\",\"dateFormat\":\"dd MMMM yyyy\",\"transactionDate\":\"28 December 2026\","
            + "\"transactionAmount\":\"1000\"";

    private final FromJsonHelper fromJsonHelper = new FromJsonHelper();

    private PenaltyDifferRequestJdbcRepository differRepository;
    private LoanAssembler loanAssembler;
    private LoanCharge charge;
    private LoanWritePlatformServiceJpaRepositoryImpl service;

    /** Thrown by the loan lookup that follows the guard: the action was let through. */
    private static class PassedTheGuard extends RuntimeException {}

    private interface Action {

        void run(JsonCommand command);
    }

    @Before
    public void setUp() {
        this.differRepository = mock(PenaltyDifferRequestJdbcRepository.class);
        when(this.differRepository.hasPendingRequest(LOAN_ID)).thenReturn(true);
        this.loanAssembler = mock(LoanAssembler.class);
        when(this.loanAssembler.assembleFrom(LOAN_ID)).thenThrow(new PassedTheGuard());
        this.charge = mock(LoanCharge.class);
        when(this.charge.isPenaltyCharge()).thenReturn(true);
        final LoanChargeRepository chargeRepository = mock(LoanChargeRepository.class);
        when(chargeRepository.findOne(CHARGE_ID)).thenReturn(this.charge);

        // only the collaborators used up to the guard are provided
        this.service = new LoanWritePlatformServiceJpaRepositoryImpl(mock(PlatformSecurityContext.class),
                new LoanEventApiJsonValidator(this.fromJsonHelper, null), null, this.loanAssembler, null, null, null, null,
                chargeRepository, null, null, null, null, null, null, null, null, null, null, null, null, null, this.fromJsonHelper, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, mock(RoutingDataSource.class),
                null, this.differRepository);
    }

    private final Action prepay = new Action() {

        @Override
        public void run(final JsonCommand command) {
            PenaltyDifferPendingGuardTest.this.service.makeLoanRepayment(LOAN_ID, command, false);
        }
    };
    private final Action waiveInterest = new Action() {

        @Override
        public void run(final JsonCommand command) {
            PenaltyDifferPendingGuardTest.this.service.waiveInterestOnLoan(LOAN_ID, command);
        }
    };
    private final Action waiveCharge = new Action() {

        @Override
        public void run(final JsonCommand command) {
            PenaltyDifferPendingGuardTest.this.service.waiveLoanCharge(LOAN_ID, CHARGE_ID, command);
        }
    };
    private final Action waivePenalties = new Action() {

        @Override
        public void run(final JsonCommand command) {
            PenaltyDifferPendingGuardTest.this.service.bulkWaivePenaltyCharges(LOAN_ID, command);
        }
    };
    private final Action foreclose = new Action() {

        @Override
        public void run(final JsonCommand command) {
            PenaltyDifferPendingGuardTest.this.service.forecloseLoan(LOAN_ID, command);
        }
    };

    private JsonCommand submitted(final String json) {
        return command(null, json);
    }

    private JsonCommand command(final Long commandId, final String json) {
        return JsonCommand.fromExistingCommand(commandId, json, this.fromJsonHelper.parse(json), this.fromJsonHelper, null, null, null, null,
                null, LOAN_ID, null, null, null, null, null, null);
    }

    private void assertRefused(final Action action, final String json, final String what) {
        try {
            action.run(submitted(json));
            fail("expected pending.approval for " + what);
        } catch (final GeneralPlatformDomainRuleException e) {
            assertEquals("error.msg.loan.penalty.differ.pending.approval", e.getGlobalisationMessageCode());
            assertTrue(e.getDefaultUserMessage(), e.getDefaultUserMessage().endsWith("before you can " + what + "."));
        }
        verifyZeroInteractions(this.loanAssembler);
    }

    private void assertLetThrough(final Action action, final JsonCommand command) {
        try {
            action.run(command);
            fail("expected the loan to be loaded");
        } catch (final PassedTheGuard e) {
            verify(this.loanAssembler).assembleFrom(LOAN_ID);
        }
    }

    private static final String PREPAY = "{" + MONEY + ",\"paymentTypeId\":1,\"prepayLoan\":true}";
    private static final String REPAY = "{" + MONEY + ",\"paymentTypeId\":1}";
    private static final String INTEREST = "{" + MONEY + "}";
    private static final String PENALTIES = "{\"chargeIds\":[41,42]}";
    private static final String FORECLOSE = "{\"locale\":\"en\",\"dateFormat\":\"dd MMMM yyyy\",\"transactionDate\":\"28 December 2026\"}";

    @Test
    public void prepayIsRefused() {
        assertRefused(this.prepay, PREPAY, "prepay the loan");
    }

    @Test
    public void waiveInterestIsRefused() {
        assertRefused(this.waiveInterest, INTEREST, "waive interest");
    }

    @Test
    public void waivingOnePenaltyIsRefused() {
        assertRefused(this.waiveCharge, "{}", "waive penalty");
    }

    @Test
    public void waivingPenaltiesInBulkIsRefused() {
        assertRefused(this.waivePenalties, PENALTIES, "waive penalty");
    }

    @Test
    public void foreclosureIsRefused() {
        assertRefused(this.foreclose, FORECLOSE, "foreclose the loan");
    }

    @Test
    public void ordinaryRepaymentIsStillPosted() {
        // the field app and cheque realisation post money that was already received
        assertLetThrough(this.prepay, submitted(REPAY));
        verifyZeroInteractions(this.differRepository);
    }

    @Test
    public void aFeeCanStillBeWaived() {
        when(this.charge.isPenaltyCharge()).thenReturn(false);
        assertLetThrough(this.waiveCharge, submitted("{}"));
    }

    @Test
    public void aCheckerCanStillApproveAWaiverSubmittedEarlier() {
        assertLetThrough(this.waiveInterest, command(HELD_COMMAND_ID, INTEREST));
    }

    @Test
    public void everythingIsAllowedOnceTheRequestIsDecided() {
        when(this.differRepository.hasPendingRequest(LOAN_ID)).thenReturn(false);
        assertLetThrough(this.foreclose, submitted(FORECLOSE));
    }
}
