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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Matchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

import org.apache.tomcat.jdbc.pool.DataSource;
import org.apache.tomcat.jdbc.pool.PoolProperties;
import org.apache.tomcat.jdbc.pool.PoolProperties.InterceptorDefinition;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.After;
import org.junit.Test;
import org.mockito.InOrder;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

/** A real pool over a database that only records what it is sent. */
public class VitessTabletRoutingTest {

    private final Connection physical = mock(Connection.class);
    private final Statement statement = mock(Statement.class);
    private final javax.sql.DataSource database = mock(javax.sql.DataSource.class);

    @After
    public void endOfRequest() {
        ThreadLocalContextUtil.clearRequest();
    }

    private DataSource pool() throws SQLException {
        when(this.physical.createStatement()).thenReturn(this.statement);
        when(this.database.getConnection()).thenReturn(this.physical);
        final PoolProperties properties = VitessTabletRouting.poolPropertiesFor("acme_ks");
        properties.setDataSource(this.database);
        properties.setInitialSize(0);
        properties.setMinIdle(0);
        properties.setMaxActive(1);
        return new DataSource(properties);
    }

    @Test
    public void thePoolIsGivenTheInterceptorAsAClassNotAName() {
        // tomcat-jdbc 7 looks a name up in its own class loader only. On the server it is in the JRE's ext folder,
        // which cannot see Fineract's classes: by name, no pool could be opened.
        final PoolProperties properties = VitessTabletRouting.poolPropertiesFor("acme_ks");
        properties.setJdbcInterceptors("org.apache.tomcat.jdbc.pool.interceptor.ConnectionState");
        InterceptorDefinition routing = null;
        boolean others = false;
        for (final InterceptorDefinition definition : properties.getJdbcInterceptorsAsArray()) {
            others = others || definition.getClassName().endsWith("ConnectionState");
            if (definition.getClassName().equals(VitessTabletRouting.class.getName())) { routing = definition; }
        }
        assertTrue("keeps the others", others);
        assertNotNull(routing);
        assertSame(VitessTabletRouting.class, ReflectionTestUtils.getField(routing, "clazz"));
        assertEquals("acme_ks", routing.getProperties().get(VitessTabletRouting.KEYSPACE).getValue());
    }

    @Test
    public void readsGoToTheReplicasOfTheKeyspaceAndEverythingElseToItsPrimary() {
        assertEquals("USE `acme_ks@replica`", VitessTabletRouting.useStatement("acme_ks", true));
        assertEquals("USE `acme_ks@primary`", VitessTabletRouting.useStatement("acme_ks", false));
    }

    @Test
    public void aBacktickInTheNameCannotEndTheStatement() {
        assertEquals("USE `a``b@primary`", VitessTabletRouting.useStatement("a`b", false));
    }

    @Test
    public void eachConnectionIsSetForWhatTheThreadDoesWhenThePoolHandsItOut() throws Exception {
        SharedProcess.withEnvironment(() -> {
            final DataSource pool = pool();
            try {
                // the login, a job, or code that says nothing: the primary
                pool.getConnection().close();
                // a read: the same connection, now for the replicas
                ThreadLocalContextUtil.executeReplicaQuery(null, true);
                pool.getConnection().close();
                // a write on the same thread later
                ThreadLocalContextUtil.executeReplicaQuery(null, false);
                pool.getConnection().close();
            } finally {
                pool.close(true);
            }
        }, "EVOKE_VITESS_REPLICA_MODE", "true");
        final InOrder order = inOrder(this.statement);
        order.verify(this.statement).execute("USE `acme_ks@primary`");
        order.verify(this.statement).execute("USE `acme_ks@replica`");
        order.verify(this.statement).execute("USE `acme_ks@primary`");
        verify(this.database, times(1)).getConnection();
    }

    @Test
    public void aConnectionThatKeepsFailingIsReportedOnceNotAtEveryBorrow() throws Exception {
        // a keyspace the vtgate does not know fails at every borrow: one line, not a flood
        final ch.qos.logback.classic.Logger log = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(VitessTabletRouting.class);
        final ListAppender<ILoggingEvent> lines = new ListAppender<>();
        lines.start();
        log.addAppender(lines);
        final DataSource pool = pool();
        doThrow(new SQLException("unknown database")).when(this.statement).execute(anyString());
        try {
            for (int i = 0; i < 5; i++) {
                pool.getConnection().close();
            }
        } finally {
            pool.close(true);
            log.detachAppender(lines);
        }
        verify(this.statement, times(5)).execute(anyString());
        assertEquals(1, lines.list.size());
        assertEquals(Level.WARN, lines.list.get(0).getLevel());
    }

    @Test
    public void aConnectionTheDatabaseDoesNotSwitchIsStillHandedOut() throws Exception {
        final DataSource pool = pool();
        doThrow(new SQLException("no tablet")).when(this.statement).execute(anyString());
        try {
            final Connection connection = pool.getConnection();
            assertNotNull(connection);
            connection.close();
        } finally {
            pool.close(true);
        }
        verify(this.statement).close();
    }
}
