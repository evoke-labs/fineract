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
package org.apache.fineract.template;

import static org.junit.Assert.assertEquals;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Type;
import java.math.RoundingMode;
import java.net.MalformedURLException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.service.SharedProcess;
import org.apache.fineract.infrastructure.core.service.ThreadLocalContextUtil;
import org.apache.fineract.organisation.monetary.domain.MonetaryCurrency;
import org.apache.fineract.organisation.monetary.domain.MoneyHelper;
import org.apache.fineract.portfolio.loanaccount.LoanScheduleTestDataHelper;
import org.apache.fineract.portfolio.loanaccount.MonetaryCurrencyBuilder;
import org.apache.fineract.portfolio.loanaccount.domain.LoanRepaymentScheduleInstallment;
import org.apache.fineract.template.domain.Template;
import org.apache.fineract.template.domain.TemplateMapper;
import org.apache.fineract.template.service.TemplateMergeService;
import org.joda.time.LocalDate;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.google.common.base.Charsets;
import com.google.common.io.Resources;
import com.google.common.reflect.TypeToken;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;

public class TemplateMergeServiceTest {

    private TemplateMergeService tms = new TemplateMergeService();
    
    @Before
    public void setUpForEachTestCase() throws Exception {

        Field field = MoneyHelper.class.getDeclaredField("roundingMode");
        field.setAccessible(true);
        field.set(null, RoundingMode.HALF_EVEN);
    }

    

    @Test
    public void compileHelloTemplate() throws Exception {
        String templateText = "Hello Test for Template {{file.name}}!";

        File file = new File("hello");
        Map<String, Object> scopes = new HashMap<>();
        scopes.put("file", file);

        String output = compileTemplateText(templateText, scopes);
        assertEquals("Hello Test for Template hello!", output);
    }

    private static Template templateWithMapper(final String text, final String mapperUrl) {
        return new Template("TemplateName", text, null, null, Collections.singletonList(new TemplateMapper(1, "data", mapperUrl)));
    }

    private static void signIn(final String name, final String password) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(name, password));
    }

    @After
    public void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    public void aTemplateIsFilledWithItsOwnCallsValues() throws Exception {
        signIn("a", "b");
        final Map<String, Object> another = new HashMap<>();
        another.put("BASE_URI", "http://127.0.0.1:1/");
        another.put("name", "a client of another company");
        final Map<String, Object> mine = new HashMap<>();
        mine.put("BASE_URI", "http://127.0.0.1:1/");
        mine.put("name", "my client");
        // another call comes in between, while this one is being filled
        mine.put("between", new Object() {

            @Override
            public String toString() {
                try {
                    TemplateMergeServiceTest.this.tms.compile(templateWithMapper("{{name}}", "x"), another);
                } catch (final IOException e) {
                    throw new IllegalStateException(e);
                }
                return "x";
            }
        });
        assertEquals("my client", this.tms.compile(templateWithMapper("{{name}}", "{{between}}"), mine));
    }

    /** Answers on 127.0.0.1 and keeps the login and the tenant that came with each request. */
    private static final class Listener implements AutoCloseable {

        private final HttpServer server;
        private final List<String> logins = new ArrayList<>();
        private final List<String> tenants = new ArrayList<>();

        Listener() throws IOException {
            this(false);
        }

        /** asksForALogin: it refuses a request that has none, as Fineract does. */
        Listener(final boolean asksForALogin) throws IOException {
            this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            this.server.createContext("/", call -> {
                final String login = call.getRequestHeaders().getFirst("Authorization");
                this.logins.add(login);
                this.tenants.add(call.getRequestHeaders().getFirst("Fineract-Platform-TenantId"));
                if (asksForALogin && login == null) {
                    call.getResponseHeaders().add("WWW-Authenticate", "Basic realm=\"x\"");
                    call.sendResponseHeaders(401, -1);
                } else {
                    call.getResponseHeaders().add("Content-Type", "text/plain");
                    final byte[] body = "ok".getBytes(Charsets.UTF_8);
                    call.sendResponseHeaders(200, body.length);
                    call.getResponseBody().write(body);
                }
                call.close();
            });
            this.server.start();
        }

        String url() {
            return "http://127.0.0.1:" + this.server.getAddress().getPort() + "/";
        }

        @Override
        public void close() {
            this.server.stop(0);
        }
    }

    private static Map<String, Object> scopesOf(final String baseUri) {
        final Map<String, Object> scopes = new HashMap<>();
        scopes.put("BASE_URI", baseUri);
        return scopes;
    }

    private static String basic(final String login) {
        return "Basic " + Base64.getEncoder().encodeToString(login.getBytes(Charsets.UTF_8));
    }

    // a template may name Fineract by another address than the request came to (localhost, a service)
    @Test
    public void aProcessForOneCompanySignsInWhereItIsAskedTo() throws Exception {
        signIn("a", "b");
        try (Listener elsewhere = new Listener(true); Listener fineract = new Listener()) {
            assertEquals("ok", this.tms.compile(templateWithMapper("{{data.src}}", elsewhere.url() + "x"), scopesOf(fineract.url())));
            assertEquals(Arrays.asList(null, basic("a:b")), elsewhere.logins);
        }
    }

    @Test
    public void aSharedProcessSignsInAtItsOwnAddressOnlyAndNamesTheTenant() throws Exception {
        signIn("a", "b");
        SharedProcess.during(() -> {
            ThreadLocalContextUtil.setTenant(new FineractPlatformTenant(2L, "acme", "Acme", "Asia/Colombo", null));
            try (Listener elsewhere = new Listener(true); Listener fineract = new Listener(true)) {
                this.tms.compile(templateWithMapper("{{data.src}}", elsewhere.url() + "x"), scopesOf(fineract.url()));
                assertEquals(Collections.singletonList(null), elsewhere.logins);
                // the row may have been copied from another company, with that company's name in it
                final String copied = "clients/1?tenantIdentifier=default";
                assertEquals("ok", this.tms.compile(templateWithMapper("{{data.src}}", copied), scopesOf(fineract.url())));
                assertEquals(Collections.singletonList("acme"), fineract.tenants);
            } finally {
                ThreadLocalContextUtil.clearTenant();
            }
        });
    }

    @Test
    public void eachCallUsesItsOwnLogin() throws Exception {
        try (Listener fineract = new Listener()) {
            this.tms.compile(templateWithMapper("{{data.src}}", "clients"), scopesOf(fineract.url()), "aG9vazpvbmU=");
            signIn("second", "secret");
            assertEquals("ok", this.tms.compile(templateWithMapper("{{data.src}}", "clients"), scopesOf(fineract.url())));
            assertEquals(Arrays.asList("Basic aG9vazpvbmU=", basic("second:secret")), fineract.logins);
        }
    }

    @Test
    public void theLoginGoesToFineractOnly() throws Exception {
        signIn("a", "b");
        try (Listener fineract = new Listener(); Listener elsewhere = new Listener()) {
            assertEquals("ok", this.tms.compile(templateWithMapper("{{data.src}}", elsewhere.url() + "rates"), scopesOf(fineract.url())));
            assertEquals(Collections.<String> singletonList(null), elsewhere.logins);
        }
    }

    @Test
    public void compileLoanSummary() throws IOException {
        LocalDate july2nd = new LocalDate(2012, 7, 2);
        MonetaryCurrency usDollars = new MonetaryCurrencyBuilder().withCode("USD").withDigitsAfterDecimal(2).build();
        List<LoanRepaymentScheduleInstallment> installments = LoanScheduleTestDataHelper.createSimpleLoanSchedule(july2nd, usDollars);

        Map<String, Object> scopes = new HashMap<>();
        scopes.put("installments", installments);

        String templateText = Resources.toString(Resources.getResource("template.mustache"), Charsets.UTF_8);
        String expectedOutput = Resources.toString(Resources.getResource("template-expected.html"), Charsets.UTF_8);

        String output = compileTemplateText(templateText, scopes);
        // System.out.println(output);
        assertEquals(expectedOutput, output);
    }

    @Test
    public void arrayUsingLoop() throws Exception {
        String templateText = "Hello Test for Template{{#data.name}} {{.}}{{/data.name}}!";
        String jsonData = "{\"name\": [ \"Michael\", \"Terence\" ] }";
        String expectedOutput = "Hello Test for Template Michael Terence!";

        Map<String, Object> scopes = new HashMap<>();
        scopes.put("data", createMapFromJSON(jsonData));

        String output = compileTemplateText(templateText, scopes);
        assertEquals(expectedOutput, output);
    }

    @Test
    public void arrayUsingIndex() throws Exception {
        String templateText = "Hello Test for Template {{data.name#1}} & {{data.name#0}}!";
        String jsonData = "{\"name\": [ \"Michael\", \"Terence\" ] }";
        String expectedOutput = "Hello Test for Template Terence & Michael!";

        Map<String, Object> scopes = new HashMap<>();
        scopes.put("data", createMapFromJSON(jsonData));

        String output = compileTemplateText(templateText, scopes);
        assertEquals(expectedOutput, output);
    }

    protected String compileTemplateText(String templateText, Map<String, Object> scope) throws MalformedURLException, IOException {
        List<TemplateMapper> mappers = new ArrayList<>();
        Template template = new Template("TemplateName", templateText, null, null, mappers);
        return tms.compile(template, scope);
    }
    
    protected Map<String, Object> createMapFromJSON(String jsonText) {
        Gson gson = new Gson();
        Type ssMap = new TypeToken<Map<String, Object>>(){}.getType();
        JsonElement json = new JsonParser().parse(jsonText);
        return gson.fromJson(json, ssMap);
    }
}
