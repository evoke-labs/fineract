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
package org.apache.fineract.infrastructure.core.boot.db;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Matchers.any;
import static org.mockito.Matchers.anyString;
import static org.mockito.Matchers.eq;
import static org.mockito.Matchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyZeroInteractions;
import static org.mockito.Mockito.when;

import javax.sql.DataSource;

import org.apache.fineract.infrastructure.core.service.SharedProcess;
import org.junit.Before;
import org.junit.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

public class TenantDataSourcePortFixServiceTest {

    private static final String UPDATE = "UPDATE tenant_server_connections";

    private final JdbcTemplate list = mock(JdbcTemplate.class);
    private final TenantDataSourcePortFixService service = new TenantDataSourcePortFixService(mock(DataSource.class));

    @Before
    public void aListThatCanBeUpdated() {
        ReflectionTestUtils.setField(this.service, "jdbcTemplate", this.list);
        ReflectionTestUtils.setField(this.service, "enabled", true);
        ReflectionTestUtils.setField(this.service, "dsp", mock(DataSourceProperties.class));
    }

    private void listIsForSeveral(final boolean is) {
        when(this.list.queryForObject(anyString(), eq(Integer.class))).thenReturn(is ? 1 : 0);
    }

    private void assertUpdated() {
        verify(this.list).update(startsWith(UPDATE), any(), any(), any(), any());
    }

    @Test
    public void aProcessForOneCompanyDoesNotStartOnAListForSeveral() {
        listIsForSeveral(true);
        for (final boolean enabled : new boolean[] { true, false }) {
            ReflectionTestUtils.setField(this.service, "enabled", enabled);
            try {
                this.service.fixUpTenantsSchemaServerPort();
                fail("it would serve every company from its own database");
            } catch (final IllegalStateException expected) {
                assertTrue(expected.getMessage(), expected.getMessage().contains("EVOKE_ENV_TENANT"));
            }
        }
        verify(this.list, never()).update(anyString(), any(), any(), any(), any());
    }

    @Test
    public void onAnyOtherListItDoesAsBefore() {
        listIsForSeveral(false);
        this.service.fixUpTenantsSchemaServerPort();
        assertUpdated();
    }

    @Test
    public void alsoWhenTheDatabaseDoesNotSay() {
        when(this.list.queryForObject(anyString(), eq(Integer.class))).thenThrow(new DataAccessResourceFailureException("denied"));
        this.service.fixUpTenantsSchemaServerPort();
        assertUpdated();
    }

    @Test
    public void aSharedProcessNeitherAsksNorUpdates() throws Exception {
        SharedProcess.during(this.service::fixUpTenantsSchemaServerPort);
        verifyZeroInteractions(this.list);
    }
}
