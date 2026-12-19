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
package org.apache.fineract.infrastructure;

import static org.junit.Assert.assertEquals;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import javax.persistence.Entity;

import org.junit.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.type.classreading.SimpleMetadataReaderFactory;
import org.springframework.stereotype.Component;
import org.springframework.core.type.filter.AnnotationTypeFilter;

/**
 * One Fineract serves several companies at the same moment with the same objects. What such an object keeps of one call
 * can end up in another company's answer. These tests list every place that keeps something: a new one belongs in a
 * local variable, or in this list with the reason why no company can see another's.
 */
public class SharedStateTest {

    private static final Map<String, String> ALLOWED = new HashMap<>();
    static {
        // filled once, at start, with nothing of a company
        allow("the handlers, strategies, report types and jobs found in the code",
                "infrastructure.jobs.annotation.CronMethodParser.targetMethosMap", "batch.command.CommandStrategyProvider.commandStrategies",
                "commands.provider.CommandHandlerProvider.registeredHandlers",
                "infrastructure.report.provider.ReportingProcessServiceProvider.reportingProcessServices");
        allow("set at start", "evoke.service.PentahoReportingProcessServiceImpl.noPentaho", "infrastructure.core.boot.JDBCDriverConfig.driverClassName",
                "infrastructure.core.boot.JDBCDriverConfig.port", "infrastructure.core.boot.JDBCDriverConfig.protocol",
                "infrastructure.core.boot.JDBCDriverConfig.subProtocol", "infrastructure.core.boot.db.TenantDataSourcePortFixService.jdbcTemplate",
                "infrastructure.sms.scheduler.SmsMessageScheduledJobServiceImpl.genericExecutorService",
                "infrastructure.sms.scheduler.SmsMessageScheduledJobServiceImpl.triggeredExecutorService", "batch.exception.ErrorHandler.jsonHelper",
                "infrastructure.core.service.TenantEnv.process", "template.service.TrustModifier.factory",
                "organisation.monetary.domain.MoneyHelper.staticConfigurationDomainService");
        allow("the same for every company", "accounting.common.AccountingConstants$FINANCIAL_ACTIVITY.financialActivities",
                "infrastructure.entityaccess.domain.FineractEntityType.CHARGE", "infrastructure.entityaccess.domain.FineractEntityType.LOAN_PRODUCT",
                "infrastructure.entityaccess.domain.FineractEntityType.OFFICE", "infrastructure.entityaccess.domain.FineractEntityType.SAVINGS_PRODUCT",
                "infrastructure.entityaccess.domain.FineractEntityType.SHARE_PRODUCT",
                "portfolio.loanaccount.domain.LoanRepaymentScheduleInstallment.installmentNumberComparator");
        // filled while running, by company
        allow("by tenant identifier", "infrastructure.configuration.domain.ConfigurationDomainServiceJpa.configurations",
                "organisation.monetary.domain.MoneyHelper.roundingModes");
        allow("by the numbers of the tenant and of its connection", "infrastructure.core.service.TomcatJdbcDataSourcePerTenantService.pools");
        allow("by a name that holds the number of the tenant", "infrastructure.jobs.service.JobRegisterServiceImpl.schedulers");
        // about the process
        allow("whether it has started", "infrastructure.core.service.TomcatJdbcDataSourcePerTenantService.hasStarted");
        allow("only to be closed", "infrastructure.core.service.TomcatJdbcDataSourcePerTenantService.replaced");
        allow("a process with several companies does not use it", "organisation.monetary.domain.MoneyHelper.roundingMode");
        allow("whether caches are on, for the whole process: they are off",
                "infrastructure.cache.service.RuntimeDelegatingCacheManager.currentCacheManager");
        allow("the first request tells the process its own address",
                "infrastructure.security.filter.TenantAwareBasicAuthenticationFilter.firstRequestProcessed",
                "infrastructure.security.filter.TenantAwareTenantIdentifierFilter.firstRequestProcessed");
        allow("how deep an error's text is, not what it says", "infrastructure.jobs.service.SchedulerJobListener.stackTraceLevel");
        allow("build() makes one report at a time and starts from nothing", "mix.service.XBRLBuilder.contextMap",
                "mix.service.XBRLBuilder.durationScenarioCounter", "mix.service.XBRLBuilder.endDate",
                "mix.service.XBRLBuilder.instantScenarioCounter", "mix.service.XBRLBuilder.root", "mix.service.XBRLBuilder.startDate");
    }

    private static void allow(final String reason, final String... fields) {
        for (final String field : fields) {
            ALLOWED.put(field, reason);
        }
    }

    private static Set<String> unexplained(final Collection<String> found) {
        final Set<String> unexplained = new TreeSet<>(found);
        unexplained.removeAll(ALLOWED.keySet());
        return unexplained;
    }

    private static String nameOf(final Field field) {
        return field.getDeclaringClass().getName().replace("org.apache.fineract.", "") + "." + field.getName();
    }

    private static final Set<String> INJECTED = new HashSet<>(
            Arrays.asList("Autowired", "Value", "PersistenceContext", "Context", "Inject", "Resource"));

    private static boolean isInjected(final Annotation[] annotations) {
        for (final Annotation annotation : annotations) {
            if (INJECTED.contains(annotation.annotationType().getSimpleName())) { return true; }
        }
        return false;
    }

    private static boolean isSetBySpring(final Field field) {
        if (ApplicationContext.class.isAssignableFrom(field.getType()) || isInjected(field.getAnnotations())) { return true; }
        for (final Constructor<?> constructor : field.getDeclaringClass().getDeclaredConstructors()) {
            if (Arrays.asList(constructor.getParameterTypes()).contains(field.getType())) { return true; }
        }
        for (final Method method : field.getDeclaringClass().getDeclaredMethods()) {
            if (isInjected(method.getAnnotations()) && Arrays.asList(method.getParameterTypes()).contains(field.getType())) { return true; }
        }
        return false;
    }

    /** A map or a list that its class changes: constants are containers too, but nothing is put into them later. */
    private static boolean isFilled(final Field field) throws IOException {
        if (!Map.class.isAssignableFrom(field.getType()) && !Collection.class.isAssignableFrom(field.getType())) { return false; }
        Class<?> file = field.getDeclaringClass();
        while (file.getEnclosingClass() != null) {
            file = file.getEnclosingClass();
        }
        final String source = new String(Files.readAllBytes(Paths.get("src/main/java", file.getName().replace('.', '/') + ".java")),
                StandardCharsets.UTF_8);
        return Pattern.compile("\\b" + field.getName() + "\\s*\\.\\s*(put|add|remove|clear|compute|merge|retain|offer|push|poll)\\w*\\s*\\(")
                .matcher(withoutStaticBlocks(source)).find();
    }

    private static String withoutStaticBlocks(final String source) {
        final StringBuilder rest = new StringBuilder(source);
        for (int start = rest.indexOf("static {"); start >= 0; start = rest.indexOf("static {", start)) {
            int end = rest.indexOf("{", start);
            for (int open = 1; open > 0 && ++end < rest.length();) {
                final char c = rest.charAt(end);
                open += c == '{' ? 1 : c == '}' ? -1 : 0;
            }
            rest.delete(start, Math.min(end + 1, rest.length()));
        }
        return rest.toString();
    }

    /** Every object that Spring makes once and shares between all calls. */
    @Test
    public void aSharedObjectKeepsNothingOfACall() throws Exception {
        final ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
        scan.addIncludeFilter(new AnnotationTypeFilter(Component.class));
        final Set<String> found = new TreeSet<>();
        for (final BeanDefinition bean : scan.findCandidateComponents("org.apache.fineract")) {
            for (Class<?> type = Class.forName(bean.getBeanClassName(), false, getClass().getClassLoader()); type != null
                    && type.getName().startsWith("org.apache.fineract") && !type.isAnnotationPresent(Entity.class); type = type.getSuperclass()) {
                for (final Field field : type.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers()) || isSetBySpring(field)) {
                        continue;
                    }
                    if (!Modifier.isFinal(field.getModifiers()) || isFilled(field)) {
                        found.add(nameOf(field));
                    }
                }
            }
        }
        assertEquals("", String.join("\n", unexplained(found)));
    }

    /** Static fields belong to the whole process. Enums count their values in minValue and maxValue. */
    @Test
    public void noStaticFieldIsFilledWhileRunning() throws Exception {
        final Set<String> found = new TreeSet<>();
        for (final Resource file : new PathMatchingResourcePatternResolver().getResources("classpath*:org/apache/fineract/**/*.class")) {
            final String name = new SimpleMetadataReaderFactory().getMetadataReader(file).getClassMetadata().getClassName();
            if (!Files.exists(Paths.get("src/main/java", name.replaceFirst("\\$.*", "").replace('.', '/') + ".java"))) {
                continue; // a test's own class
            }
            final Field[] fields;
            try {
                fields = Class.forName(name, false, getClass().getClassLoader()).getDeclaredFields();
            } catch (final NoClassDefFoundError notUsedHere) {
                continue;
            }
            for (final Field field : fields) {
                final int modifiers = field.getModifiers();
                final boolean countsAnEnum = field.getDeclaringClass().isEnum() && field.getName().matches("minValue|maxValue");
                final boolean madeByTheBuild = field.isSynthetic() || field.getName().startsWith("pc") || field.getName().startsWith("class$");
                if (!Modifier.isStatic(modifiers) || countsAnEnum || madeByTheBuild) {
                    continue;
                }
                if (!Modifier.isFinal(modifiers) || isFilled(field)) {
                    found.add(nameOf(field));
                }
            }
        }
        assertEquals("", String.join("\n", unexplained(found)));
    }
}
