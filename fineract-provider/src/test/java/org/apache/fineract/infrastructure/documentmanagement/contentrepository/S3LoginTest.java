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

import org.apache.fineract.infrastructure.configuration.data.S3CredentialsData;
import org.apache.fineract.infrastructure.core.service.SharedProcess;
import org.junit.Test;

public class S3LoginTest {

    private static final String[] SHARED = { "EVOKE_SHARED_S3_ACCESS_KEY", "APPKEY", "EVOKE_SHARED_S3_SECRET_KEY", "app-secret" };

    private static String login(final String accessKey, final String secretKey) {
        final S3Login login = S3Login.of(new S3CredentialsData("bucket", accessKey, secretKey, null, null));
        return login.accessKey() + "/" + login.secretKey();
    }

    @Test
    public void aCompanyWithoutALoginUsesTheOneOfTheApp() throws Exception {
        SharedProcess.during(() -> {
            assertEquals("APPKEY/app-secret", login(null, null));
            assertEquals("APPKEY/app-secret", login("", " "));
        }, SHARED);
    }

    @Test
    public void aLoginOfItsOwnWinsAndHalfOfOneIsNone() throws Exception {
        SharedProcess.during(() -> {
            assertEquals("OWN/own-secret", login("OWN", "own-secret"));
            assertEquals("APPKEY/app-secret", login("OWN", ""));
        }, SHARED);
    }

    @Test
    public void withoutASharedLoginItIsWhatTheRowsSay() throws Exception {
        SharedProcess.during(() -> assertEquals("/", login("", "")));
    }

    @Test
    public void aProcessForOneCompanyTakesItsRowsAsBefore() throws Exception {
        SharedProcess.withEnvironment(() -> {
            assertEquals("OWN/own-secret", login("OWN", "own-secret"));
            assertEquals("/", login("", ""));
        }, SHARED);
    }
}
