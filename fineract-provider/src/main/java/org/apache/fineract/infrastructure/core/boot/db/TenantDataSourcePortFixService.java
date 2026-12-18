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
package org.apache.fineract.infrastructure.core.boot.db;

import javax.sql.DataSource;

import org.apache.fineract.infrastructure.core.service.TenantEnv;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Service which "fixes up" the schemaServerPort in the tenants table of the
 * mifosplatform-tenants schema. It sets it to the actual current port of
 * MariaDB4j, instead of the default 3306 which is hard-coded in the initial
 * set-up SQL script (V1__mifos-platform-shared-tenants.sql).
 *
 * This service is called by the TenantDatabaseUpgradeService
 * "just at the right time" during start-up, that is AFTER the initialization of
 * the mifosplatform-tenants but BEFORE Flyway runs on all tenant schemas.
 *
 * It's difficult to achieve the same goal elsewhere, because we cannot do this
 * e.g. in MariaDB4jSetupService, as that's too early
 * (TenantDatabaseUpgradeService has not yet run), nor e.g. in
 * TomcatJdbcDataSourcePerTenantService because in there we do not have access
 * to and should not depend on MariaDB4j configuration.
 */
@Service
public class TenantDataSourcePortFixService {
	private static final Logger logger = LoggerFactory.getLogger(TenantDataSourcePortFixService.class);

	/**
	 * While what this class does is convenient in 96% you may would like to
	 * completely disable it if you've hand tuned your tenants table for an
	 * advanced configuration and use e.g. different databases maybe on
	 * different hosts for different tenants.
	 */
    public final static String ENABLED = "fineract.tenantdb.fixup";
    @Value("${" + ENABLED + ":true}")
    private boolean enabled;

	// required=false is important here, because in
	// WebApplicationInitializerConfiguration for classic WAR there
	// is (intentionally) no MariaDB4j nor a DataSourceProperties
	// bean (because in the WAR we're using a DS from JNDI)
	private @Autowired(required = false) DataSourceProperties dsp;

	private JdbcTemplate jdbcTemplate;

    @Autowired
    public TenantDataSourcePortFixService(@Qualifier("tenantDataSourceJndi") final DataSource dataSource) {
        this.jdbcTemplate = new JdbcTemplate(dataSource);
    }

    /** A table that whoever adds a second company to the list puts there. */
    private static final String SEVERAL = "several_companies";

    private boolean isListForSeveral() {
	try {
		return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = '"
				+ SEVERAL + "'", Integer.class) > 0;
	} catch (final DataAccessException e) {
		logger.warn("Could not see whether the tenant list is for several companies; going on as if it were not", e);
		return false;
	}
    }

    public void fixUpTenantsSchemaServerPort() {
	if (TenantEnv.process().isShared()) {
		// it would give every tenant this process's own host and login
		logger.info("No UPDATE made to tenant_server_connections, because several tenants are served: each row is its tenant's own");
		return;
	}
	if (isListForSeveral()) {
		// this process would serve every company from the one database in its environment, and the UPDATE below would
		// put that database into every row
		throw new IllegalStateException("This tenant list is for processes that serve several companies (it has the table " + SEVERAL
				+ "). Set " + TenantEnv.OWNER + ", see docs/several-companies.md");
	}
	if (!enabled)  {
		logger.info("No schema_server_port UPDATE made to tenant_server_connections table of the mifosplatform-tenants schema, because " + ENABLED + " = false");
		return;
	}
	if (dsp == null) {
		// we don't have any generic mechanism to know the DB port, given just a tenant DataSource
		logger.debug("No schema_server_port UPDATE made to tenant_server_connections table of the mifosplatform-tenants schema (because neither MariaDB4j nor our own Spring Boot DataSourceConfiguration is used in a traditional WAR)");
		return;
	}
		int r = jdbcTemplate
				.update("UPDATE tenant_server_connections SET schema_server = ?, schema_server_port = ?, schema_username = ?, schema_password = ?",
						dsp.getHost(), dsp.getPort(), dsp.getUsername(), dsp.getPassword());
	if ( r == 0 )
		logger.warn("UPDATE tenant_server_connections SET ... did not update ANY rows - something is probably wrong");
	else
			logger.info("Upated "
					+ r
					+ " rows in the tenant_server_connections table of the mifosplatform-tenants schema to the real current host: "
					+ dsp.getHost() + ", port: " + dsp.getPort());
    }

}
