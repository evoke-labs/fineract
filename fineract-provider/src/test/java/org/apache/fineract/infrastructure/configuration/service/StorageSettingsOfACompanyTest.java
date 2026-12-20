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
package org.apache.fineract.infrastructure.configuration.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

import org.apache.fineract.infrastructure.core.exception.GeneralPlatformDomainRuleException;
import org.apache.fineract.infrastructure.core.service.SharedProcess;
import org.junit.Test;

/**
 * Companies of one process may share the app's storage login. So nobody is shown a storage login there, and nobody can
 * name another bucket, which would be another company's.
 */
public class StorageSettingsOfACompanyTest {

    private static String shown(final String name, final String value) {
        return ExternalServicesPropertiesReadPlatformServiceImpl.shown(name, value);
    }

    private static void change(final String service) {
        new ExternalServiceWritePlatformServiceJpaRepositoryImpl(null, null, null, null, null).updateExternalServicesProperties(service, null);
    }

    @Test
    public void theLoginIsNotShown() throws Exception {
        SharedProcess.during(() -> {
            assertEquals("XXXX", shown("s3_access_key", "KEY"));
            assertEquals("XXXX", shown("s3_secret_key", "secret"));
            assertEquals("", shown("s3_secret_key", ""));
            assertNull(shown("s3_secret_key", null));
            assertEquals("fused-acme", shown("s3_bucket_name", "fused-acme"));
            assertEquals("XXXX", shown("password", "pw"));
        });
    }

    @Test
    public void aProcessForOneCompanyShowsItAsBefore() {
        assertEquals("secret", shown("s3_secret_key", "secret"));
        assertEquals("KEY", shown("s3_access_key", "KEY"));
        assertEquals("XXXX", shown("password", "pw"));
    }

    @Test
    public void aCompanyCannotNameAnotherBucket() throws Exception {
        SharedProcess.during(() -> {
            try {
                change("S3");
                fail("the change was taken");
            } catch (final GeneralPlatformDomainRuleException e) {
                assertEquals("error.msg.externalservice.storage.is.set.by.the.platform", e.getGlobalisationMessageCode());
            }
        });
    }

    @Test
    public void itsMailSettingsItCanChangeAndAloneEverything() throws Exception {
        // no refusal: it goes on to the first service, which this test did not give it
        SharedProcess.during(() -> assertGoesOn("SMTP"));
        assertGoesOn("S3");
    }

    private static void assertGoesOn(final String service) {
        try {
            change(service);
            fail("it did not go on");
        } catch (final NullPointerException expected) {}
    }
}
