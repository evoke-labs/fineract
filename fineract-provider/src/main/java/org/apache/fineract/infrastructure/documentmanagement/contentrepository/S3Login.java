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

import org.apache.commons.lang.StringUtils;
import org.apache.fineract.infrastructure.configuration.data.S3CredentialsData;
import org.apache.fineract.infrastructure.core.service.TenantEnv;

/**
 * Whose login opens a company's storage: its own, from its rows, or else in a process for several companies the one that
 * the app has for all of them. That one is not in any company's database.
 */
final class S3Login {

    private final String accessKey;
    private final String secretKey;

    private S3Login(final String accessKey, final String secretKey) {
        this.accessKey = accessKey;
        this.secretKey = secretKey;
    }

    static S3Login of(final S3CredentialsData rows) {
        final boolean hasItsOwn = StringUtils.isNotBlank(rows.getAccessKey()) && StringUtils.isNotBlank(rows.getSecretKey());
        final String accessKey = TenantEnv.process().shared("EVOKE_SHARED_S3_ACCESS_KEY");
        final String secretKey = TenantEnv.process().shared("EVOKE_SHARED_S3_SECRET_KEY");
        if (hasItsOwn || accessKey == null || secretKey == null) { return new S3Login(rows.getAccessKey(), rows.getSecretKey()); }
        return new S3Login(accessKey, secretKey);
    }

    String accessKey() {
        return this.accessKey;
    }

    String secretKey() {
        return this.secretKey;
    }
}
