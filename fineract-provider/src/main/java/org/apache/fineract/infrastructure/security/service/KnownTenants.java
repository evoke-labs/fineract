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

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.security.exception.InvalidTenantIdentiferException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The tenants that were looked up, so that not every request asks the tenant list.
 *
 * Without a maximum age they are kept until a restart. With one they are read again when they are older, so that a
 * tenant that was changed or taken out of the list is noticed. While the list cannot be reached, the tenants that are
 * known go on being served.
 */
final class KnownTenants {

    private static final Logger logger = LoggerFactory.getLogger(KnownTenants.class);

    private static final class Known {

        private final FineractPlatformTenant tenant;
        private final long readAt;

        Known(final FineractPlatformTenant tenant, final long readAt) {
            this.tenant = tenant;
            this.readAt = readAt;
        }
    }

    private final ConcurrentMap<String, Known> known = new ConcurrentHashMap<>();
    private final Long maxAgeMillis;
    private final LongSupplier clock;

    /** maxAgeMillis: null to keep them for ever. clock: milliseconds that never go back. */
    KnownTenants(final Long maxAgeMillis, final LongSupplier clock) {
        this.maxAgeMillis = maxAgeMillis;
        this.clock = clock;
    }

    /** read throws {@link InvalidTenantIdentiferException} when the list has no such tenant. */
    FineractPlatformTenant find(final String key, final Supplier<FineractPlatformTenant> read) {
        final long now = this.clock.getAsLong();
        final Known before = this.known.get(key);
        if (before != null) {
            final boolean fresh = this.maxAgeMillis == null || now - before.readAt < this.maxAgeMillis;
            // one caller reads it again, the others go on with what is known
            if (fresh || !this.known.replace(key, before, new Known(before.tenant, now))) { return before.tenant; }
        }
        try {
            final FineractPlatformTenant tenant = read.get();
            this.known.put(key, new Known(tenant, now));
            return tenant;
        } catch (final InvalidTenantIdentiferException gone) {
            this.known.remove(key);
            throw gone;
        } catch (final RuntimeException unreachable) {
            if (before == null) { throw unreachable; }
            logger.warn("The tenant list could not be read; going on with what is known of tenant "
                    + before.tenant.getTenantIdentifier(), unreachable);
            return before.tenant;
        }
    }
}
