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
package org.apache.fineract.batch.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Matchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.List;

import org.apache.fineract.batch.command.CommandContext;
import org.apache.fineract.batch.command.CommandStrategy;
import org.apache.fineract.batch.command.CommandStrategyProvider;
import org.apache.fineract.batch.domain.BatchRequest;
import org.apache.fineract.batch.domain.BatchResponse;
import org.apache.fineract.infrastructure.core.serialization.FromJsonHelper;
import org.junit.Before;
import org.junit.Test;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

public class BatchApiServiceImplTest {

    private final CommandStrategyProvider strategies = mock(CommandStrategyProvider.class);

    @Before
    public void everyRequestAnswersWithItsOwnBody() {
        when(this.strategies.getCommandStrategy(any(CommandContext.class))).thenReturn((CommandStrategy) (request, uriInfo) -> {
            final BatchResponse response = new BatchResponse();
            response.setRequestId(request.getRequestId());
            response.setStatusCode(request.getBody().contains("error") ? 400 : 200);
            response.setBody(request.getBody());
            return response;
        });
    }

    private static List<BatchRequest> batch(final String body) {
        final BatchRequest request = new BatchRequest();
        request.setRequestId(1L);
        request.setRelativeUrl("clients");
        request.setMethod("POST");
        request.setBody(body);
        return Collections.singletonList(request);
    }

    private BatchApiServiceImpl service(final TransactionTemplate transactions) {
        return new BatchApiServiceImpl(this.strategies, new ResolutionHelper(new FromJsonHelper()), transactions);
    }

    @Test
    public void aSecondBatchDoesNotEmptyTheAnswerOfTheFirst() {
        final BatchApiServiceImpl service = service(new TransactionTemplate());
        final List<BatchResponse> first = service.handleBatchRequestsWithoutEnclosingTransaction(batch("first"), null);
        service.handleBatchRequestsWithoutEnclosingTransaction(batch("second"), null);
        assertEquals(1, first.size());
        assertEquals("first", first.get(0).getBody());
    }

    @Test
    public void aRolledBackBatchNamesItsOwnError() {
        final BatchApiServiceImpl[] service = new BatchApiServiceImpl[1];
        final boolean[] inBetween = new boolean[1];
        service[0] = service(new TransactionTemplate() {

            @Override
            public <T> T execute(final TransactionCallback<T> action) {
                action.doInTransaction(new SimpleTransactionStatus());
                // another company's batch runs before this one is rolled back
                if (!inBetween[0]) {
                    inBetween[0] = true;
                    service[0].handleBatchRequestsWithoutEnclosingTransaction(batch("error of another company"), null);
                }
                throw new TransactionSystemException("rolled back");
            }
        });
        final String body = service[0].handleBatchRequestsWithEnclosingTransaction(batch("error of mine"), null).get(0).getBody();
        assertTrue(body, body.contains("error of mine"));
        assertFalse(body, body.contains("another company"));
    }
}
