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
package org.apache.fineract.infrastructure.documentmanagement.contentrepository;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.apache.fineract.infrastructure.configuration.data.S3CredentialsData;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.service.SharedProcess;
import org.junit.Test;

public class S3AddressTest {

    private static final String[] ENVIRONMENT = { "FUSED_S3_ENDPOINT", "https://obs.fli", "FUSED_S3_REGION", "fli-region" };

    private static S3Address address(final String tenant, final String endpoint, final String region) {
        return S3Address.of(new S3CredentialsData("bucket", "key", "secret", endpoint, region), new FineractPlatformTenant(1L, tenant, tenant,
                "Asia/Colombo", null));
    }

    private static void assertAddress(final String endpoint, final String region, final S3Address address) {
        assertEquals(endpoint, address.endpoint());
        assertEquals(region, address.region());
    }

    @Test
    public void theTenantsRowsWin() throws Exception {
        SharedProcess.during(() -> {
            assertAddress("https://obs.own", "own-region", address("acme", "https://obs.own", "own-region"));
            assertAddress("https://obs.own", "own-region", address("default", " https://obs.own ", "own-region"));
        }, ENVIRONMENT);
    }

    @Test
    public void theEnvironmentsAddressIsItsTenantsOnly() throws Exception {
        SharedProcess.during(() -> {
            assertAddress("https://obs.fli", "fli-region", address("default", null, null));
            assertNull(address("acme", null, null).endpoint());
            assertNull(address("acme", "", "").region());
        }, ENVIRONMENT);
    }

    @Test
    public void anAddressWithoutARegionUsesUsEast1() throws Exception {
        SharedProcess.during(() -> {
            assertAddress("https://obs.fli", "us-east-1", address("default", null, null));
            assertAddress("https://obs.own", "us-east-1", address("acme", "https://obs.own", null));
        }, "FUSED_S3_ENDPOINT", "https://obs.fli");
    }

    @Test
    public void withoutAnAddressItIsAmazonWhereverTheProcessSays() {
        assertNull(address("default", null, null).endpoint());
        assertNull(address("default", null, null).region());
    }

    @Test
    public void aRegionAloneIsAmazonsRegion() {
        assertNull(address("default", null, "ap-south-1").endpoint());
        assertEquals("ap-south-1", address("default", null, "ap-south-1").region());
    }
}
