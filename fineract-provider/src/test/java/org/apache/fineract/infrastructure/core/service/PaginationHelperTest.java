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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;

import javax.sql.DataSource;

import org.junit.Before;
import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * A database session that, like a pooled connection on Vitess, loses the count of its last page query each time it is
 * taken from the pool again.
 */
public class PaginationHelperTest {

    private static final String PAGE = "select SQL_CALC_FOUND_ROWS id from m_group limit 2";
    private static final String COUNT = "SELECT FOUND_ROWS()";

    private final DataSource database = mock(DataSource.class);
    private final Connection session = mock(Connection.class);
    private final PreparedStatement prepared = mock(PreparedStatement.class);
    private final Statement statement = mock(Statement.class);
    private long foundRows;

    @Before
    public void aPoolThatRunsAStatementAtEachBorrow() throws SQLException {
        when(this.database.getConnection()).thenAnswer(borrow -> {
            this.foundRows = 0;
            return this.session;
        });
        when(this.session.prepareStatement(PAGE)).thenReturn(this.prepared);
        when(this.session.createStatement()).thenReturn(this.statement);
        when(this.prepared.executeQuery()).thenAnswer(call -> thePage());
        when(this.statement.executeQuery(PAGE)).thenAnswer(call -> thePage());
        when(this.statement.executeQuery(COUNT)).thenAnswer(call -> rows(this.foundRows));
    }

    private ResultSet thePage() throws SQLException {
        this.foundRows = 116;
        return rows(7, 9);
    }

    private static ResultSet rows(final long... values) throws SQLException {
        final ResultSet rows = mock(ResultSet.class);
        final ResultSetMetaData columns = mock(ResultSetMetaData.class);
        when(columns.getColumnCount()).thenReturn(1);
        when(rows.getMetaData()).thenReturn(columns);
        final int[] row = { -1 };
        when(rows.next()).thenAnswer(call -> ++row[0] < values.length);
        when(rows.getInt(1)).thenAnswer(call -> (int) values[row[0]]);
        when(rows.getLong(1)).thenAnswer(call -> values[row[0]]);
        when(rows.getObject(1)).thenAnswer(call -> values[row[0]]);
        return rows;
    }

    @Test
    public void thePageAndItsCountTakeOneConnection() throws SQLException {
        final Page<Long> page = new PaginationHelper<Long>().fetchPage(new JdbcTemplate(this.database), COUNT, PAGE, new Object[] {},
                (row, number) -> row.getLong(1));

        assertEquals(Arrays.asList(7L, 9L), page.getPageItems());
        assertEquals(116, page.getTotalFilteredRecords());
        verify(this.database, times(1)).getConnection();
        verify(this.session, times(1)).close();
    }

    @Test
    public void thePageOfIdsAndItsCountTakeOneConnection() throws SQLException {
        final Page<Long> page = new PaginationHelper<Long>().fetchPage(new JdbcTemplate(this.database), PAGE, COUNT, Long.class);

        assertEquals(Arrays.asList(7L, 9L), page.getPageItems());
        assertEquals(116, page.getTotalFilteredRecords());
        verify(this.database, times(1)).getConnection();
        verify(this.session, times(1)).close();
    }
}
