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
package org.apache.fineract.portfolio.loanaccount.service;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import org.apache.fineract.infrastructure.core.service.RoutingDataSource;
import org.apache.fineract.portfolio.loanaccount.data.PenaltyDifferRequestData;
import org.joda.time.LocalDate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Reads and consumes rows of {@code l_penalty_differ_request} (owned by backend-v2). Must be called inside the repayment's
 * transaction: JpaTransactionManager binds the JPA connection to {@link RoutingDataSource}, so the row lock and the update
 * commit or roll back with the repayment (including the maker run that maker-checker rolls back).
 */
@Component
public class PenaltyDifferRequestJdbcRepository {

    private static final String FIND_FOR_UPDATE_SQL = "SELECT id, loan_id, status, valid_on, differ_amount, loan_transaction_id"
            + " FROM l_penalty_differ_request WHERE id = ? FOR UPDATE";
    private static final String MARK_USED_SQL = "UPDATE l_penalty_differ_request SET status='USED', loan_transaction_id=?, used_at=NOW()"
            + " WHERE id=? AND status='APPROVED' AND loan_transaction_id IS NULL";
    private static final String HAS_PENDING_SQL = "SELECT id FROM l_penalty_differ_request WHERE loan_id = ? AND status = 'PENDING' LIMIT 1";
    private static final int MYSQL_NO_SUCH_TABLE = 1146;

    private final JdbcTemplate jdbcTemplate;

    @Autowired
    public PenaltyDifferRequestJdbcRepository(final RoutingDataSource dataSource) {
        this.jdbcTemplate = new JdbcTemplate(dataSource);
    }

    /** Locks the request row until the transaction ends; null when there is no such row. */
    public PenaltyDifferRequestData findForUpdate(final Long id) {
        final List<PenaltyDifferRequestData> rows = this.jdbcTemplate.query(FIND_FOR_UPDATE_SQL, (rs, rowNum) -> toData(rs), id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** Marks an approved, unused request as used by the given repayment; returns the number of rows changed (1 or 0). */
    public int markUsed(final Long id, final Long loanTransactionId) {
        return this.jdbcTemplate.update(MARK_USED_SQL, loanTransactionId, id);
    }

    /**
     * Whether the loan has a differ request waiting for approval. Runs for every company's waivers and foreclosures, so a
     * database where backend-v2 has not created the table has no requests, instead of failing.
     */
    public boolean hasPendingRequest(final Long loanId) {
        try {
            return !this.jdbcTemplate.queryForList(HAS_PENDING_SQL, Long.class, loanId).isEmpty();
        } catch (final BadSqlGrammarException e) {
            if (e.getSQLException().getErrorCode() == MYSQL_NO_SUCH_TABLE) { return false; }
            throw e;
        }
    }

    static PenaltyDifferRequestData toData(final ResultSet rs) throws SQLException {
        final Date validOn = rs.getDate("valid_on");
        return new PenaltyDifferRequestData(toLong(rs.getObject("id")), toLong(rs.getObject("loan_id")), rs.getString("status"),
                // DATE arrives as JVM-zone midnight: read its calendar fields, not its instant
                validOn == null ? null : LocalDate.fromDateFields(validOn), rs.getBigDecimal("differ_amount"),
                toLong(rs.getObject("loan_transaction_id")));
    }

    private static Long toLong(final Object value) {
        return value == null ? null : ((Number) value).longValue();
    }
}
