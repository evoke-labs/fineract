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
package org.apache.fineract.infrastructure.core.service;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;

import javax.sql.DataSource;

import org.apache.fineract.infrastructure.core.boot.JDBCDriverConfig;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenantConnection;
import org.apache.tomcat.jdbc.pool.PoolConfiguration;
import org.apache.tomcat.jdbc.pool.PoolProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.stereotype.Service;

/**
 * Implementation that returns a new or existing tomcat 7 jdbc connection pool
 * datasource based on the tenant details stored in a {@link ThreadLocal}
 * variable for this request.
 * 
 * {@link ThreadLocalContextUtil} is used to retrieve the
 * {@link FineractPlatformTenant} for the request.
 */
@Service
public class TomcatJdbcDataSourcePerTenantService implements RoutingDataSourceService, ApplicationListener<ContextRefreshedEvent> {

    private static final Logger logger = LoggerFactory.getLogger(TomcatJdbcDataSourcePerTenantService.class);

    // somebody may have been given a pool just before it was replaced, and using a closed one opens it again
    private static final long CLOSE_AFTER_MILLIS = 60_000L;

    private static final class Pool {

        private final TenantDatabase database;
        private final org.apache.tomcat.jdbc.pool.DataSource dataSource;
        private FineractPlatformTenant newest;
        private long replacedAt;

        Pool(final TenantDatabase database, final org.apache.tomcat.jdbc.pool.DataSource dataSource, final FineractPlatformTenant newest) {
            this.database = database;
            this.dataSource = dataSource;
            this.newest = newest;
        }
    }

    // by tenant and connection: tenants without a database for reports all have the same number for that one
    private final Map<String, Pool> pools = new HashMap<>(1);
    private final Deque<Pool> replaced = new ArrayDeque<>();
    private final DataSource tenantDataSource;
    private final TenantEnv env;
    private final LongSupplier clock;
    private volatile boolean hasStarted = false;

    @Autowired
    private JDBCDriverConfig driverConfig ;
    
    @Autowired
    public TomcatJdbcDataSourcePerTenantService(final @Qualifier("tenantDataSourceJndi") DataSource tenantDataSource) {
        this(tenantDataSource, TenantEnv.process(), () -> System.nanoTime() / 1_000_000L);
    }

    /** clock: milliseconds that never go back. */
    TomcatJdbcDataSourcePerTenantService(final DataSource tenantDataSource, final TenantEnv env, final LongSupplier clock) {
        this.tenantDataSource = tenantDataSource;
        this.env = env;
        this.clock = clock;
    }

    @Override
    public void onApplicationEvent(@SuppressWarnings("unused") final ContextRefreshedEvent started) {
        this.hasStarted = true;
    }

    @Override
    public DataSource retrieveDataSource() {

        final FineractPlatformTenant tenant = ThreadLocalContextUtil.getTenant();
        // default to tenant database datasource
        if (tenant == null) {
            // the list may be reached with one company's login: whoever forgot the tenant must not get that company's data
            if (this.env.isShared() && this.hasStarted) { throw new IllegalStateException("No tenant is set for this thread"); }
            return this.tenantDataSource;
        }

        // if tenantConnection information available switch to appropriate
        // datasource for that tenant.
        final TenantDatabase database = TenantDatabase.of(tenant, this.env);
        final String key = tenant.getId() + "/" + tenant.getConnection().getConnectionId();
        Pool pool;
        Pool toClose;
        synchronized (this.pools) {
            pool = this.pools.get(key);
            if (pool == null) {
                pool = open(key, tenant, database);
            } else if (this.env.isShared() && tenant.isReadAfter(pool.newest)) {
                // a single-company process keeps its pool until it is restarted, as it always did
                pool.newest = tenant;
                if (!pool.database.equals(database)) {
                    pool.replacedAt = this.clock.getAsLong();
                    this.replaced.add(pool);
                    pool = open(key, tenant, database);
                    logger.info("The database or login of tenant " + tenant.getTenantIdentifier() + " changed: " + database);
                }
            }
            toClose = this.replaced.peek();
            if (toClose != null) {
                toClose = this.clock.getAsLong() - toClose.replacedAt > CLOSE_AFTER_MILLIS ? this.replaced.poll() : null;
            }
        }
        // connections in use finish their work, then close
        if (toClose != null) { toClose.dataSource.close(false); }
        return pool.dataSource;
    }

    private Pool open(final String key, final FineractPlatformTenant tenant, final TenantDatabase database) {
        final boolean replicaMode = Boolean.parseBoolean(this.env.get("EVOKE_VITESS_REPLICA_MODE", tenant));
        final Pool pool = new Pool(database, createNewDataSourceFor(tenant.getConnection(), database, replicaMode), tenant);
        this.pools.put(key, pool);
        return pool;
    }

    // creates the data source oltp and report databases
    private org.apache.tomcat.jdbc.pool.DataSource createNewDataSourceFor(final FineractPlatformTenantConnection tenantConnectionObj, final TenantDatabase database,
            final boolean replicaMode) {
        // see
        // http://www.tomcatexpert.com/blog/2010/04/01/configuring-jdbc-pool-high-concurrency

        // see also org.apache.fineract.DataSourceProperties.setDefaults()
    	 String jdbcUrl = this.driverConfig.constructProtocol(database.host(), database.port(), database.nameInUrl()) ;
        //final String jdbcUrl = tenantConnectionObj.databaseURL();
        // reads to the replicas, everything else to the primary, decided each time a connection is handed out
        final PoolConfiguration poolConfiguration = replicaMode ? VitessTabletRouting.poolPropertiesFor(database.keyspace()) : new PoolProperties();
        poolConfiguration.setDriverClassName(this.driverConfig.getDriverClassName());
        poolConfiguration.setName(tenantConnectionObj.getSchemaName() + "_pool");
        poolConfiguration.setUrl(jdbcUrl);
        poolConfiguration.setUsername(database.username());
        poolConfiguration.setPassword(database.password());

        poolConfiguration.setInitialSize(tenantConnectionObj.getInitialSize());

        poolConfiguration.setTestOnBorrow(tenantConnectionObj.isTestOnBorrow());
        poolConfiguration.setValidationQuery("SELECT 1");
        poolConfiguration.setValidationInterval(tenantConnectionObj.getValidationInterval());

        poolConfiguration.setRemoveAbandoned(tenantConnectionObj.isRemoveAbandoned());
        poolConfiguration.setRemoveAbandonedTimeout(tenantConnectionObj.getRemoveAbandonedTimeout());
        poolConfiguration.setLogAbandoned(tenantConnectionObj.isLogAbandoned());
        poolConfiguration.setAbandonWhenPercentageFull(tenantConnectionObj.getAbandonWhenPercentageFull());
        poolConfiguration.setDefaultAutoCommit(true);
        
        /**
         * Vishwas- Do we need to enable the below properties and add
         * ResetAbandonedTimer for long running batch Jobs?
         **/
        // poolConfiguration.setMaxActive(tenant.getMaxActive());
        // poolConfiguration.setMinIdle(tenant.getMinIdle());
        // poolConfiguration.setMaxIdle(tenant.getMaxIdle());

        // poolConfiguration.setSuspectTimeout(tenant.getSuspectTimeout());
        // poolConfiguration.setTimeBetweenEvictionRunsMillis(tenant.getTimeBetweenEvictionRunsMillis());
        // poolConfiguration.setMinEvictableIdleTimeMillis(tenant.getMinEvictableIdleTimeMillis());

        poolConfiguration.setJdbcInterceptors("org.apache.tomcat.jdbc.pool.interceptor.ConnectionState;"
                + "org.apache.tomcat.jdbc.pool.interceptor.StatementFinalizer;org.apache.tomcat.jdbc.pool.interceptor.SlowQueryReport");

        return new org.apache.tomcat.jdbc.pool.DataSource(poolConfiguration);
    }
}