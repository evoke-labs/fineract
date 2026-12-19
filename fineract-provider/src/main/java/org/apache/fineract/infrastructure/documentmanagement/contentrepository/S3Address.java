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
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.service.TenantEnv;

/**
 * Where a tenant's storage is: what its own rows say (s3_endpoint and s3_region of the external service S3), or else
 * what this process's environment says when that speaks for the tenant.
 */
final class S3Address {

    private static final String ANY_REGION = "us-east-1";

    private final String endpoint;
    private final String region;

    private S3Address(final String endpoint, final String region) {
        this.endpoint = endpoint;
        this.region = region;
    }

    static S3Address of(final S3CredentialsData rows, final FineractPlatformTenant tenant) {
        final String own = StringUtils.trimToNull(rows.getEndpoint());
        final String ownRegion = StringUtils.trimToNull(rows.getRegion());
        if (own != null) { return new S3Address(own, ownRegion == null ? ANY_REGION : ownRegion); }
        final String endpoint = StringUtils.trimToNull(TenantEnv.process().get("FUSED_S3_ENDPOINT", tenant));
        if (endpoint == null) { return new S3Address(null, ownRegion); }
        final String region = StringUtils.trimToNull(TenantEnv.process().get("FUSED_S3_REGION", tenant));
        return new S3Address(endpoint, region == null ? ANY_REGION : region);
    }

    /** null: Amazon's own. */
    String endpoint() {
        return this.endpoint;
    }

    /** null: the region that the process is set to. */
    String region() {
        return this.region;
    }
}
