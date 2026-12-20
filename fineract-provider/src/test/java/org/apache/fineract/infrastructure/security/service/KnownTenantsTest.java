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
package org.apache.fineract.infrastructure.security.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;

import java.util.function.Supplier;

import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.security.exception.InvalidTenantIdentiferException;
import org.junit.Test;
import org.springframework.dao.DataAccessResourceFailureException;

public class KnownTenantsTest {

    private static final long MINUTE = 60_000L;

    private final FineractPlatformTenant old = new FineractPlatformTenant(2L, "acme", "Old row", "Asia/Colombo", null);
    private final FineractPlatformTenant changed = new FineractPlatformTenant(2L, "acme", "New row", "Asia/Colombo", null);

    private long now = 1_000L;
    private int reads = 0;
    private final KnownTenants forEver = new KnownTenants(null, () -> this.now);
    private final KnownTenants forAMinute = new KnownTenants(MINUTE, () -> this.now);

    private Supplier<FineractPlatformTenant> row(final FineractPlatformTenant tenant) {
        return () -> {
            this.reads++;
            return tenant;
        };
    }

    private Supplier<FineractPlatformTenant> noRow() {
        return () -> {
            this.reads++;
            throw new InvalidTenantIdentiferException("not there");
        };
    }

    private Supplier<FineractPlatformTenant> noAnswer() {
        return () -> {
            this.reads++;
            throw new DataAccessResourceFailureException("the list cannot be reached");
        };
    }

    private static void refused(final KnownTenants tenants, final Supplier<FineractPlatformTenant> read) {
        try {
            tenants.find("acme", read);
        } catch (final InvalidTenantIdentiferException expected) {
            return;
        }
        fail("the tenant was served");
    }

    @Test
    public void aTenantIsReadOnceWhenKeptForEver() {
        this.forEver.find("acme", row(this.old));
        this.now += 1_000 * MINUTE;
        assertSame(this.old, this.forEver.find("acme", row(this.changed)));
        assertEquals(1, this.reads);
    }

    @Test
    public void aTenantIsReadAgainAfterAMinute() {
        this.forAMinute.find("acme", row(this.old));
        this.now += MINUTE - 1;
        assertSame(this.old, this.forAMinute.find("acme", row(this.changed)));
        assertEquals(1, this.reads);
        this.now += 1;
        assertSame(this.changed, this.forAMinute.find("acme", row(this.changed)));
        assertEquals(2, this.reads);
    }

    @Test
    public void eachKeyHasItsOwnTenant() {
        this.forAMinute.find("acme", row(this.old));
        assertSame(this.changed, this.forAMinute.find("another", row(this.changed)));
        assertSame(this.old, this.forAMinute.find("acme", row(this.changed)));
    }

    @Test
    public void aTenantThatIsGoneIsRefusedAndForgotten() {
        this.forAMinute.find("acme", row(this.old));
        this.now += MINUTE;
        refused(this.forAMinute, noRow());
        refused(this.forAMinute, noRow());
        assertEquals("asked each time", 3, this.reads);
        assertSame("and served again when it is back", this.changed, this.forAMinute.find("acme", row(this.changed)));
    }

    @Test
    public void aKnownTenantIsServedWhileTheListCannotBeReached() {
        this.forAMinute.find("acme", row(this.old));
        this.now += MINUTE;
        assertSame(this.old, this.forAMinute.find("acme", noAnswer()));
        assertSame(this.old, this.forAMinute.find("acme", noAnswer()));
        assertEquals("asked again a minute later, not at each call", 2, this.reads);
        this.now += MINUTE;
        assertSame(this.changed, this.forAMinute.find("acme", row(this.changed)));
    }

    @Test(expected = DataAccessResourceFailureException.class)
    public void anUnknownTenantIsNotServedWhileTheListCannotBeReached() {
        this.forAMinute.find("acme", noAnswer());
    }

    @Test
    public void whileOneCallerReadsAgainTheOthersAreNotHeldUp() {
        this.forAMinute.find("acme", row(this.old));
        this.now += MINUTE;
        final FineractPlatformTenant[] other = new FineractPlatformTenant[1];
        assertSame(this.changed, this.forAMinute.find("acme", () -> {
            other[0] = this.forAMinute.find("acme", () -> {
                throw new AssertionError("the other caller read too");
            });
            return this.changed;
        }));
        assertSame(this.old, other[0]);
    }
}
