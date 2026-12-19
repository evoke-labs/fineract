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
package org.apache.fineract.infrastructure.security.filter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Matchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;

import org.apache.fineract.infrastructure.cache.service.CacheWritePlatformService;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.serialization.ToApiJsonSerializer;
import org.apache.fineract.infrastructure.core.service.SharedProcess;
import org.apache.fineract.infrastructure.core.service.ThreadLocalContextUtil;
import org.apache.fineract.infrastructure.security.data.PlatformRequestLog;
import org.apache.fineract.infrastructure.security.exception.InvalidTenantIdentiferException;
import org.apache.fineract.infrastructure.security.service.BasicAuthTenantDetailsService;
import org.apache.fineract.useradministration.domain.AppUser;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;

public class TenantAwareBasicAuthenticationFilterTest {

    private final FineractPlatformTenant acme = new FineractPlatformTenant(2L, "acme", "Acme", "Asia/Colombo", null);
    private final BasicAuthTenantDetailsService tenants = mock(BasicAuthTenantDetailsService.class);
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private TenantAwareBasicAuthenticationFilter filter;
    private FineractPlatformTenant duringTheRequest;
    private boolean served;

    @Before
    @SuppressWarnings("unchecked")
    public void setUp() {
        final AuthenticationManager users = mock(AuthenticationManager.class);
        when(users.authenticate(any(Authentication.class))).thenReturn(new UsernamePasswordAuthenticationToken(mock(AppUser.class), "x"));
        when(this.tenants.loadTenantById("acme", false)).thenReturn(this.acme);
        when(this.tenants.loadTenantById("nobody", false)).thenThrow(new InvalidTenantIdentiferException("not valid"));
        this.filter = new TenantAwareBasicAuthenticationFilter(users, mock(AuthenticationEntryPoint.class), this.tenants,
                mock(ToApiJsonSerializer.class), null, mock(CacheWritePlatformService.class));
    }

    @After
    public void forget() {
        ThreadLocalContextUtil.clearTenant();
        ThreadLocalContextUtil.setAuthToken(null);
        ThreadLocalContextUtil.clearBypassMakerChecker();
        SecurityContextHolder.clearContext();
    }

    private static MockHttpServletRequest requestOf(final String tenant) {
        final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/fineract-provider/api/v1/clients");
        request.setPathInfo("/clients");
        if (tenant != null) {
            request.addHeader("Fineract-Platform-TenantId", tenant);
        }
        request.addHeader("Authorization", "Basic YTpi");
        request.addHeader("bypassMakerChecker", "true");
        return request;
    }

    private final FilterChain chain = (request, answer) -> {
        this.served = true;
        this.duringTheRequest = ThreadLocalContextUtil.getTenant();
        assertEquals("YTpi", ThreadLocalContextUtil.getAuthToken());
        assertTrue(ThreadLocalContextUtil.isBypassMakerChecker());
    };

    private static void assertNothingIsLeft() {
        assertNull(ThreadLocalContextUtil.getTenant());
        assertNull(ThreadLocalContextUtil.getAuthToken());
        assertFalse(ThreadLocalContextUtil.isBypassMakerChecker());
    }

    @Test
    public void aSharedProcessForgetsTheTenantAfterTheRequest() throws Exception {
        SharedProcess.during(() -> {
            this.filter.doFilter(requestOf("acme"), this.response, this.chain);
            assertEquals(this.acme, this.duringTheRequest);
            assertNothingIsLeft();
        });
    }

    @Test
    public void alsoWhenTheRequestFails() throws Exception {
        SharedProcess.during(() -> {
            try {
                this.filter.doFilter(requestOf("acme"), this.response, (request, answer) -> {
                    throw new ServletException("broken");
                });
                fail("the failure was swallowed");
            } catch (final ServletException expected) {
                assertNothingIsLeft();
            }
        });
    }

    @Test
    public void aSingleCompanyProcessKeepsIt() throws Exception {
        this.filter.doFilter(requestOf("acme"), this.response, this.chain);
        assertEquals(this.acme, ThreadLocalContextUtil.getTenant());
    }

    @Test
    public void aRequestWithoutATenantOrWithAnUnknownOneIsRefused() throws Exception {
        for (final String tenant : new String[] { null, "", " ", "nobody" }) {
            final MockHttpServletResponse refusal = new MockHttpServletResponse();
            this.filter.doFilter(requestOf(tenant), refusal, this.chain);
            assertEquals(400, refusal.getStatus());
            assertFalse(this.served);
        }
    }
}
