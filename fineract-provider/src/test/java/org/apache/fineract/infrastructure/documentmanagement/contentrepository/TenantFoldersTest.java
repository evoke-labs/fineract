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
import static org.junit.Assert.fail;

import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.service.SharedProcess;
import org.junit.Test;

public class TenantFoldersTest {

    private static final String HOME = System.getProperty("user.home");

    private static FineractPlatformTenant tenant(final String identifier) {
        return new FineractPlatformTenant(1L, identifier, "Future Life", "Asia/Colombo", null);
    }

    private static void todaysFolders(final String identifier) {
        assertEquals(HOME + "/.mifosx/pentahoReports/Debtor List.prpt", TenantFolders.reportFile(tenant(identifier), "Debtor List"));
        assertEquals(HOME + "/.fineract", TenantFolders.output(tenant(identifier)));
        assertEquals(HOME + "/.fineract/FutureLife", TenantFolders.files(tenant(identifier)));
    }

    @Test
    public void aSingleCompanyProcessKeepsTodaysFolders() {
        todaysFolders("default");
        todaysFolders("anyone");
    }

    @Test
    public void theEnvironmentsTenantKeepsTodaysFolders() throws Exception {
        SharedProcess.during(() -> todaysFolders("default"));
    }

    @Test
    public void everyOtherTenantHasItsOwn() throws Exception {
        SharedProcess.during(() -> {
            assertEquals(HOME + "/.mifosx/tenants/acme/pentahoReports/Debtor List.prpt",
                    TenantFolders.reportFile(tenant("acme"), "Debtor List"));
            assertEquals(HOME + "/.fineract/tenants/acme", TenantFolders.output(tenant("acme")));
            assertEquals(HOME + "/.fineract/tenants/acme", TenantFolders.files(tenant("acme")));
        });
    }

    private static void refused(final Runnable work) {
        try {
            work.run();
        } catch (final RuntimeException expected) {
            return;
        }
        fail("it was accepted");
    }

    @Test
    public void aReportNameCannotLeaveTheFolder() throws Exception {
        SharedProcess.during(() -> {
            refused(() -> TenantFolders.reportFile(tenant("acme"), "../../../pentahoReports/Debtor List"));
            refused(() -> TenantFolders.reportFile(tenant("acme"), "a/../../b"));
            refused(() -> TenantFolders.reportFile(tenant("acme"), "/root/.mifosx/pentahoReports/Debtor List"));
            refused(() -> TenantFolders.reportFile(tenant("acme"), "a\\..\\b"));
        });
    }

    @Test
    public void anIdentifierThatIsNotAFolderNameIsRefused() throws Exception {
        SharedProcess.during(() -> {
            for (final String identifier : new String[] { "a/b", "..", ".", "", "a b" }) {
                refused(() -> TenantFolders.output(tenant(identifier)));
                refused(() -> TenantFolders.files(tenant(identifier)));
                refused(() -> TenantFolders.reportFile(tenant(identifier), "A"));
            }
        });
    }

    @Test
    public void aThreadWithoutATenantHasNoFolderInASharedProcess() throws Exception {
        SharedProcess.during(() -> refused(() -> TenantFolders.output(null)));
    }
}
