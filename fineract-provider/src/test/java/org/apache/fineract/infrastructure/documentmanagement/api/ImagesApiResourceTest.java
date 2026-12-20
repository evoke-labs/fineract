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
package org.apache.fineract.infrastructure.documentmanagement.api;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.service.SharedProcess;
import org.apache.fineract.infrastructure.core.service.ThreadLocalContextUtil;
import org.apache.fineract.infrastructure.documentmanagement.data.ImageData;
import org.apache.fineract.infrastructure.documentmanagement.domain.StorageType;
import org.apache.fineract.infrastructure.documentmanagement.service.ImageReadPlatformService;
import org.apache.fineract.infrastructure.security.service.PlatformSecurityContext;
import org.apache.fineract.useradministration.domain.AppUser;
import org.junit.After;
import org.junit.Test;

/** The photo of client 7, as the website asks for it: a link to FLI's resizer, which reads FLI's pictures only. */
public class ImagesApiResourceTest {

    private static final String LINK = "https://dq4uh6yx8i2sm.cloudfront.net/resize?key=images/clients/7/face.jpg&format=webp&q=20&h=150";

    @After
    public void forgetTheTenant() {
        ThreadLocalContextUtil.clearTenant();
    }

    private static Object photoFor(final String tenant) {
        ThreadLocalContextUtil.setTenant(new FineractPlatformTenant(1L, tenant, tenant, "Asia/Colombo", null));
        final PlatformSecurityContext context = mock(PlatformSecurityContext.class);
        when(context.authenticatedUser()).thenReturn(mock(AppUser.class));
        final ImageData image = mock(ImageData.class);
        when(image.storageType()).thenReturn(StorageType.S3);
        when(image.location()).thenReturn("images/clients/7/face.jpg");
        when(image.getContentOfSize(null, 150)).thenReturn(new byte[] { 1, 2, 3 });
        final ImageReadPlatformService images = mock(ImageReadPlatformService.class);
        when(images.retrieveImage("clients", 7L)).thenReturn(image);
        return new ImagesApiResource(context, images, null, null, null).retrieveImage("clients", 7L, null, 150, "fli_resize", "20").getEntity();
    }

    @Test
    public void aSingleCompanyProcessGivesTheLink() {
        assertEquals(LINK, photoFor("default"));
    }

    @Test
    public void inASharedProcessOnlyTheEnvironmentsTenantGetsTheLink() throws Exception {
        SharedProcess.during(() -> {
            assertEquals(LINK, photoFor("default"));
            assertEquals("the picture itself", "data:image/jpeg;base64,AQID", photoFor("acme"));
        });
    }
}
