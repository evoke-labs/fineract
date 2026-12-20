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
import static org.junit.Assert.assertTrue;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.junit.After;
import org.junit.Test;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.classic.spi.LoggingEvent;

import com.google.common.base.Charsets;
import com.google.common.io.Resources;

/** A line as logback.xml writes it, without its time. */
public class TenantInLogTest {

    @After
    public void forgetTheTenant() {
        ThreadLocalContextUtil.clearTenant();
    }

    private static void setTenant(final String identifier) {
        ThreadLocalContextUtil.setTenant(new FineractPlatformTenant(1L, identifier, identifier, "Asia/Colombo", null));
    }

    private static String line() throws Exception {
        final Matcher pattern = Pattern.compile("<pattern>(.*)</pattern>").matcher(
                Resources.toString(Resources.getResource("logback.xml"), Charsets.UTF_8));
        assertTrue(pattern.find());
        final LoggerContext context = new LoggerContext();
        final PatternLayout layout = new PatternLayout();
        layout.setContext(context);
        layout.setPattern(pattern.group(1));
        layout.start();
        final LoggingEvent event = new LoggingEvent("", context.getLogger("a.Logger"), Level.INFO, "hello", null, null);
        event.setThreadName("worker");
        return layout.doLayout(event).substring("00:00:00.000 ".length());
    }

    @Test
    public void aSingleCompanyProcessWritesTodaysLine() throws Exception {
        setTenant("default");
        assertEquals("[worker] INFO  a.Logger - hello\n", line());
    }

    @Test
    public void aSharedProcessNamesTheTenant() throws Exception {
        SharedProcess.during(() -> {
            setTenant("acme");
            assertEquals("[worker] INFO  a.Logger - [acme] hello\n", line());
            setTenant("default");
            assertEquals("[worker] INFO  a.Logger - [default] hello\n", line());
            ThreadLocalContextUtil.clearTenant();
            assertEquals("[worker] INFO  a.Logger - hello\n", line());
        });
    }
}
