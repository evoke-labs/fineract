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

import java.io.File;
import java.util.regex.Pattern;

import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.exception.PlatformDataIntegrityException;
import org.apache.fineract.infrastructure.core.service.TenantEnv;

/**
 * Where a tenant's files are on this machine's disk. The tenant that the process's environment speaks for has the
 * folders that were always used; every other tenant has its own, under its identifier, and cannot get out of it.
 */
public final class TenantFolders {

    private static final String REPORTS_BASE_DIR = System.getProperty("user.home") + File.separator + ".mifosx";
    private static final Pattern FOLDER_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");
    private static final Pattern LEAVES_THE_FOLDER = Pattern.compile("[/\\\\]");

    private TenantFolders() {}

    /** The Pentaho file of a report. A tenant's folder holds only the files that were put there for it. */
    public static String reportFile(final FineractPlatformTenant tenant, final String reportName) {
        final String file = File.separator + "pentahoReports" + File.separator + reportName + ".prpt";
        if (TenantEnv.process().speaksFor(tenant)) { return REPORTS_BASE_DIR + file; }
        if (LEAVES_THE_FOLDER.matcher(reportName).find()) { throw new PlatformDataIntegrityException("error.msg.invalid.report.name",
                "A report's name cannot hold a slash: " + reportName, reportName); }
        return REPORTS_BASE_DIR + File.separator + ownFolder(tenant) + file;
    }

    /** Where reports are written before they are sent. */
    public static String output(final FineractPlatformTenant tenant) {
        return TenantEnv.process().speaksFor(tenant) ? FileSystemContentRepository.FINERACT_BASE_DIR
                : FileSystemContentRepository.FINERACT_BASE_DIR + File.separator + ownFolder(tenant);
    }

    /** Documents and pictures of a tenant that does not use S3. */
    public static String files(final FineractPlatformTenant tenant) {
        return TenantEnv.process().speaksFor(tenant) ? FileSystemContentRepository.FINERACT_BASE_DIR + File.separator
                + tenant.getName().replaceAll(" ", "").trim() : output(tenant);
    }

    private static String ownFolder(final FineractPlatformTenant tenant) {
        if (tenant == null) { throw new IllegalStateException("This thread has no tenant, so there is no telling whose folder to use"); }
        if (!FOLDER_NAME.matcher(tenant.getTenantIdentifier()).matches()) { throw new IllegalStateException(
                "This tenant identifier cannot be the name of a folder: " + tenant.getTenantIdentifier()); }
        return "tenants" + File.separator + tenant.getTenantIdentifier();
    }
}
