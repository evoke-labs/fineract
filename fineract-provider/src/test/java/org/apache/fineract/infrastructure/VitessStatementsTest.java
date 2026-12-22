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
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.Test;

/**
 * "USE `keyspace@…`" and "SET workload" are statements for vtgate. Plain MySQL refuses them. So each of them is sent only
 * where the company is on replica mode: within a few lines after a question to ThreadLocalContextUtil.getVTReplicaMode().
 * "USE @…" without the keyspace takes the company's database off the connection behind a vtgate with several keyspaces,
 * and the next query can be sent to another company's: it is not sent at all (VitessTabletRouting names the keyspace).
 */
public class VitessStatementsTest {

    private static final Path SOURCES = Paths.get("src/main/java");
    private static final Pattern FOR_VTGATE = Pattern.compile("\"\\s*(USE\\s+@|SET\\s+workload)", Pattern.CASE_INSENSITIVE);
    private static final Pattern WITHOUT_KEYSPACE = Pattern.compile("\"\\s*USE\\s+@", Pattern.CASE_INSENSITIVE);
    private static final int LINES_BACK = 6;

    private static List<Path> sources() throws IOException {
        try (Stream<Path> all = Files.walk(SOURCES)) {
            return all.filter(p -> p.toString().endsWith(".java")).collect(Collectors.toList());
        }
    }

    private static boolean isComment(final String line) {
        return line.startsWith("//") || line.startsWith("*") || line.startsWith("/*");
    }

    @Test
    public void noTabletIsChosenWithoutTheKeyspace() throws IOException {
        final TreeSet<String> found = new TreeSet<>();
        for (final Path file : sources()) {
            final List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                final String line = lines.get(i).trim();
                if (!isComment(line) && WITHOUT_KEYSPACE.matcher(line).find()) { found.add(file.getFileName() + ":" + (i + 1)); }
            }
        }
        assertEquals(new TreeSet<String>(), found);
    }

    @Test
    public void everyStatementForVtgateIsSentOnlyOnReplicaMode() throws IOException {
        final TreeSet<String> unguarded = new TreeSet<>();
        int found = 0;
        final List<Path> files = sources();
        for (final Path file : files) {
            final List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                final String line = lines.get(i).trim();
                // a comment may name them
                if (isComment(line) || !FOR_VTGATE.matcher(line).find()) { continue; }
                found++;
                boolean guarded = false;
                for (int back = Math.max(0, i - LINES_BACK); back < i; back++) {
                    guarded = guarded || lines.get(back).contains("getVTReplicaMode()");
                }
                if (!guarded) { unguarded.add(file.getFileName() + ":" + (i + 1)); }
            }
        }
        // the test must have looked at the real sources (24 "SET workload" since the tablet is chosen by the pool)
        assertTrue("statements for vtgate found: " + found, found > 20);
        assertEquals("sent without asking whether the company is on replica mode", new TreeSet<String>(), unguarded);
    }
}
