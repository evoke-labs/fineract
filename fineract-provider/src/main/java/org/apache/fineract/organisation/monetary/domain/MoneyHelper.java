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
package org.apache.fineract.organisation.monetary.domain;

import java.math.RoundingMode;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import javax.annotation.PostConstruct;

import org.apache.fineract.infrastructure.configuration.domain.ConfigurationDomainService;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.service.TenantEnv;
import org.apache.fineract.infrastructure.core.service.ThreadLocalContextUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class MoneyHelper {
    
    // each tenant's rule, by tenant identifier
    private static final ConcurrentMap<String, RoundingMode> roundingModes = new ConcurrentHashMap<>();
    // the rule of a single-company process, for a thread that does not know its tenant
    private static RoundingMode roundingMode = null;
    private static ConfigurationDomainService staticConfigurationDomainService;
    
    @Autowired
    private ConfigurationDomainService configurationDomainService;

    @PostConstruct
    public void someFunction () {
        staticConfigurationDomainService = configurationDomainService;
    }

    
    /** The rounding rule of the tenant on this thread; read once from its configuration. */
    public static RoundingMode getRoundingMode() {
        final FineractPlatformTenant tenant = ThreadLocalContextUtil.getTenant();
        if (tenant == null) { return roundingModeWithoutATenant(); }
        RoundingMode own = roundingModes.get(tenant.getTenantIdentifier());
        if (own == null) {
            own = configuredRoundingMode();
            roundingModes.put(tenant.getTenantIdentifier(), own);
            if (roundingMode == null) {
                roundingMode = own;
            }
        }
        return own;
    }

    private static RoundingMode roundingModeWithoutATenant() {
        if (TenantEnv.process().isShared()) { throw new IllegalStateException(
                "This thread has no tenant, so there is no telling whose rounding rule to use"); }
        if (roundingMode == null) {
            roundingMode = configuredRoundingMode();
        }
        return roundingMode;
    }

    private static RoundingMode configuredRoundingMode() {
        return RoundingMode.valueOf(staticConfigurationDomainService.getRoundingMode());
    }

}
