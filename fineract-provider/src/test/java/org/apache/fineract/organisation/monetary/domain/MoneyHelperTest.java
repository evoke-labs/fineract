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
package org.apache.fineract.organisation.monetary.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.RoundingMode;

import org.apache.fineract.infrastructure.configuration.domain.ConfigurationDomainService;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.service.SharedProcess;
import org.apache.fineract.infrastructure.core.service.ThreadLocalContextUtil;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

public class MoneyHelperTest {

    private static final int HALF_UP = 4;
    private static final int HALF_EVEN = 6;

    private RoundingMode before;

    @Before
    public void fliRoundsHalfEvenAndAcmeHalfUp() throws Exception {
        this.before = (RoundingMode) SharedProcess.getStatic(MoneyHelper.class, "roundingMode");
        SharedProcess.setStatic(MoneyHelper.class, "roundingMode", null);
        final ConfigurationDomainService configuration = mock(ConfigurationDomainService.class);
        when(configuration.getRoundingMode()).thenAnswer(
                call -> "rounding-a".equals(ThreadLocalContextUtil.getTenant().getTenantIdentifier()) ? HALF_EVEN : HALF_UP);
        final MoneyHelper helper = new MoneyHelper();
        ReflectionTestUtils.setField(helper, "configurationDomainService", configuration);
        helper.someFunction();
    }

    @After
    public void forget() throws Exception {
        ThreadLocalContextUtil.clearTenant();
        SharedProcess.setStatic(MoneyHelper.class, "roundingMode", this.before);
    }

    private static RoundingMode ruleOf(final String tenant) {
        ThreadLocalContextUtil.setTenant(new FineractPlatformTenant(1L, tenant, tenant, "Asia/Colombo", null));
        return MoneyHelper.getRoundingMode();
    }

    @Test
    public void eachCompanyRoundsByItsOwnRule() {
        assertEquals(RoundingMode.HALF_EVEN, ruleOf("rounding-a"));
        assertEquals(RoundingMode.HALF_UP, ruleOf("rounding-b"));
        assertEquals(RoundingMode.HALF_EVEN, ruleOf("rounding-a"));
    }

    @Test
    public void inASingleCompanyProcessAThreadWithoutACompanyUsesItsRule() {
        assertEquals(RoundingMode.HALF_EVEN, ruleOf("rounding-a"));
        ThreadLocalContextUtil.clearTenant();
        assertEquals(RoundingMode.HALF_EVEN, MoneyHelper.getRoundingMode());
    }

    @Test
    public void inASharedProcessAThreadWithoutACompanyGetsNone() throws Exception {
        SharedProcess.during(() -> {
            assertEquals(RoundingMode.HALF_EVEN, ruleOf("rounding-a"));
            ThreadLocalContextUtil.clearTenant();
            try {
                MoneyHelper.getRoundingMode();
            } catch (final IllegalStateException expected) {
                return;
            }
            fail("a thread without a company got a company's rule");
        });
    }
}
