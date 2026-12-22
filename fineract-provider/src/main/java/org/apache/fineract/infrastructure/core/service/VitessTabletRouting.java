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

import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.Map;

import org.apache.tomcat.jdbc.pool.ConnectionPool;
import org.apache.tomcat.jdbc.pool.JdbcInterceptor;
import org.apache.tomcat.jdbc.pool.PoolProperties;
import org.apache.tomcat.jdbc.pool.PoolProperties.InterceptorDefinition;
import org.apache.tomcat.jdbc.pool.PoolProperties.InterceptorProperty;
import org.apache.tomcat.jdbc.pool.PooledConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * For a tenant on Vitess with replica mode: each time the pool hands out a connection, it is sent to the replicas of the
 * keyspace when the thread does a read ({@link ThreadLocalContextUtil#wantsReplica()}), otherwise to the primary.
 *
 * A vtgate keeps the target of a connection until it is changed, and the pool keeps the connection. Set anywhere else,
 * the target stays on a connection that a write may get next, and the replica refuses the write.
 */
public class VitessTabletRouting extends JdbcInterceptor {

    public static final String KEYSPACE = "keyspace";

    private static final Logger logger = LoggerFactory.getLogger(VitessTabletRouting.class);

    private String keyspace;
    // one interceptor per connection: a connection that keeps failing is reported when it starts to, not at each borrow
    private boolean failing;

    /** The keyspace stays named: "USE @replica" alone takes it off the connection. */
    static String useStatement(final String keyspace, final boolean replica) {
        return "USE `" + keyspace.replace("`", "``") + (replica ? "@replica" : "@primary") + "`";
    }

    /**
     * Pool settings with this interceptor after the named ones. It is given as a class: tomcat-jdbc 7 looks a name up in
     * its own class loader only, and on the server it is in the JRE's ext folder, which cannot see Fineract's classes.
     */
    public static PoolProperties poolPropertiesFor(final String keyspace) {
        return new Routed(keyspace);
    }

    private static final class Routed extends PoolProperties {

        private static final long serialVersionUID = 1L;

        private final String keyspace;
        private transient InterceptorDefinition[] all;

        Routed(final String keyspace) {
            this.keyspace = keyspace;
        }

        @Override
        public synchronized void setJdbcInterceptors(final String jdbcInterceptors) {
            super.setJdbcInterceptors(jdbcInterceptors);
            this.all = null;
        }

        @Override
        public synchronized InterceptorDefinition[] getJdbcInterceptorsAsArray() {
            if (this.all == null) {
                final InterceptorDefinition[] named = super.getJdbcInterceptorsAsArray();
                final InterceptorDefinition routing = new InterceptorDefinition(VitessTabletRouting.class);
                routing.addProperty(KEYSPACE, this.keyspace);
                this.all = Arrays.copyOf(named, named.length + 1);
                this.all[named.length] = routing;
            }
            return this.all;
        }
    }

    @Override
    public void setProperties(final Map<String, InterceptorProperty> properties) {
        super.setProperties(properties);
        final InterceptorProperty named = properties == null ? null : properties.get(KEYSPACE);
        this.keyspace = named == null ? null : named.getValue();
    }

    @Override
    public void reset(final ConnectionPool parent, final PooledConnection con) {
        // called without a connection when the pool closes one
        if (con == null || this.keyspace == null) { return; }
        final boolean replica = ThreadLocalContextUtil.wantsReplica();
        try (Statement statement = con.getConnection().createStatement()) {
            statement.execute(useStatement(this.keyspace, replica));
            this.failing = false;
        } catch (final SQLException | RuntimeException e) {
            // thrown here, the pool would lose the connection; the work on it reports its own error
            if (!this.failing) {
                logger.warn("Could not send a connection of keyspace " + this.keyspace + " to the " + (replica ? "replicas" : "primary")
                        + " (reported once until it works again): " + e.getMessage());
            }
            this.failing = true;
        }
    }
}
