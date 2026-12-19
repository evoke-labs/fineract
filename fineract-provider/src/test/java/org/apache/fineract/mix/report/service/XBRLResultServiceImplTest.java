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
package org.apache.fineract.mix.report.service;

import static org.junit.Assert.assertEquals;
import static org.mockito.Matchers.anyLong;
import static org.mockito.Matchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.sql.Date;

import org.apache.fineract.infrastructure.core.service.RoutingDataSource;
import org.apache.fineract.mix.data.MixTaxonomyData;
import org.apache.fineract.mix.data.MixTaxonomyMappingData;
import org.apache.fineract.mix.service.MixTaxonomyMappingReadPlatformService;
import org.apache.fineract.mix.service.MixTaxonomyReadPlatformService;
import org.apache.fineract.mix.service.XBRLResultServiceImpl;
import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.rowset.SqlRowSet;
import org.springframework.test.util.ReflectionTestUtils;

public class XBRLResultServiceImplTest {

    private static SqlRowSet balanceOfAccount100(final int balance) {
        final SqlRowSet rows = mock(SqlRowSet.class);
        when(rows.next()).thenReturn(true, false);
        when(rows.getString("glcode")).thenReturn("100");
        when(rows.getBigDecimal("balance")).thenReturn(new BigDecimal(balance));
        return rows;
    }

    @Test
    public void balancesAreReadForEachReport() {
        final MixTaxonomyMappingData mapping = mock(MixTaxonomyMappingData.class);
        when(mapping.getConfig()).thenReturn("{\"1\":\"{100}\"}");
        final MixTaxonomyMappingReadPlatformService mappings = mock(MixTaxonomyMappingReadPlatformService.class);
        when(mappings.retrieveTaxonomyMapping()).thenReturn(mapping);
        final MixTaxonomyReadPlatformService taxonomies = mock(MixTaxonomyReadPlatformService.class);
        when(taxonomies.retrieveOne(anyLong())).thenReturn(mock(MixTaxonomyData.class));
        final SqlRowSet fli = balanceOfAccount100(5000);
        final SqlRowSet acme = balanceOfAccount100(7);
        final JdbcTemplate database = mock(JdbcTemplate.class);
        when(database.queryForRowSet(anyString())).thenReturn(fli, acme);
        final XBRLResultServiceImpl service = new XBRLResultServiceImpl(mock(RoutingDataSource.class), mappings, taxonomies);
        ReflectionTestUtils.setField(service, "jdbcTemplate", database);

        assertEquals(5000, onlyValue(service));
        assertEquals("the second company's own balance", 7, onlyValue(service));
    }

    private static int onlyValue(final XBRLResultServiceImpl service) {
        return service.getXBRLResult(Date.valueOf("2026-01-01"), Date.valueOf("2026-12-31"), "LKR").getResultMap().values().iterator().next()
                .intValue();
    }
}
