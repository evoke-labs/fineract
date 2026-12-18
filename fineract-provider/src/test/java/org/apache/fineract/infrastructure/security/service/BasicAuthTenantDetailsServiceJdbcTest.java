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
package org.apache.fineract.infrastructure.security.service;

import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;
import static org.mockito.Matchers.any;
import static org.mockito.Matchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import javax.sql.DataSource;

import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.service.SharedProcess;
import org.apache.fineract.infrastructure.security.exception.InvalidTenantIdentiferException;
import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.util.ReflectionTestUtils;

public class BasicAuthTenantDetailsServiceJdbcTest {

    private final FineractPlatformTenant acme = new FineractPlatformTenant(2L, "acme", "Acme", "Asia/Colombo", null);

    // MySQL compares names without regard to case or spaces at the end, so it finds the row for any of them
    @SuppressWarnings("unchecked")
    private BasicAuthTenantDetailsServiceJdbc tenants() {
        final JdbcTemplate list = mock(JdbcTemplate.class);
        when(list.queryForObject(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(this.acme);
        final BasicAuthTenantDetailsServiceJdbc tenants = new BasicAuthTenantDetailsServiceJdbc(mock(DataSource.class));
        ReflectionTestUtils.setField(tenants, "jdbcTemplate", list);
        return tenants;
    }

    @Test
    public void aSharedProcessWantsTheExactName() throws Exception {
        SharedProcess.during(() -> {
            final BasicAuthTenantDetailsServiceJdbc tenants = tenants();
            assertSame(this.acme, tenants.loadTenantById("acme", false));
            for (final String other : new String[] { "ACME", "Acme", "acme ", "acme\t" }) {
                for (final boolean isReport : new boolean[] { true, false }) {
                    try {
                        tenants.loadTenantById(other, isReport);
                        fail("[" + other + "] was served: the gateway does not send it to this company's own process");
                    } catch (final InvalidTenantIdentiferException expected) {
                        // as an unknown one
                    }
                }
            }
        });
    }

    @Test
    public void aProcessForOneCompanyTakesWhatTheDatabaseTakes() {
        assertSame(this.acme, tenants().loadTenantById("ACME", false));
    }
}
