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

import static org.junit.Assert.assertEquals;

import org.apache.fineract.infrastructure.core.service.SharedProcess;
import org.junit.Test;

/** The connection to the tenant list itself. */
public class DataSourcePropertiesTest {

    private static final String[] FLI = { "EVOKE_SQL_TENANT_HOST_OVERRIDE", "fli.host", "EVOKE_SQL_TENANT_PORT_OVERRIDE", "1",
            "EVOKE_SQL_TENANT_DB_NAME_OVERRIDE", "fli_db", "EVOKE_SQL_TENANT_USERNAME_OVERRIDE", "fli_user", "EVOKE_SQL_TENANT_PASSWORD_OVERRIDE",
            "fli_pass" };

    private static void assertLogin(final String url, final String username, final String password) {
        final DataSourceProperties list = new DataSourceProperties("com.mysql.jdbc.Driver", "jdbc", "mysql", 3306);
        list.setHost("list.host");
        list.setDBName("list_db");
        list.setUsername("list_user");
        list.setPassword("list_pass");
        assertEquals(url, list.getUrl());
        assertEquals(username, list.getUsername());
        assertEquals(password, list.getPassword());
    }

    @Test
    public void aSingleCompanyProcessReachesItWithTheCompanysLogin() throws Exception {
        SharedProcess.withEnvironment(() -> assertLogin("jdbc:mysql://fli.host:1/fli_db", "fli_user", "fli_pass"), FLI);
        SharedProcess.withEnvironment(() -> assertLogin("jdbc:mysql://list.host:3306/list_db", "list_user", "list_pass"));
    }

    @Test
    public void aSharedProcessReachesItWithItsOwn() throws Exception {
        SharedProcess.during(() -> assertLogin("jdbc:mysql://list.host:3306/list_db", "list_user", "list_pass"), FLI);
    }
}
