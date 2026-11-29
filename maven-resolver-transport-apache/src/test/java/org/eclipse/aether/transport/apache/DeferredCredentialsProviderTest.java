/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.eclipse.aether.transport.apache;

import org.apache.http.auth.Credentials;
import org.eclipse.aether.internal.test.util.TestUtils;
import org.eclipse.aether.repository.AuthenticationContext;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.util.repository.AuthenticationBuilder;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DeferredCredentialsProviderTest {
    private static AuthenticationContext usernameOnly() {
        RemoteRepository repository = new RemoteRepository.Builder("test", "default", "http://localhost")
                .setAuthentication(
                        new AuthenticationBuilder().addUsername("user").build())
                .build();
        return AuthenticationContext.forRepository(TestUtils.newSession(), repository);
    }

    @Test
    void basicWithoutPasswordUsesEmptyPassword() {
        try (AuthenticationContext context = usernameOnly()) {
            Credentials credentials = new DeferredCredentialsProvider.BasicFactory(context).newCredentials();
            assertEquals("user", credentials.getUserPrincipal().getName());
            assertEquals("", credentials.getPassword());
        }
    }

    @Test
    void ntlmWithoutPasswordUsesEmptyPassword() {
        try (AuthenticationContext context = usernameOnly()) {
            Credentials credentials = new DeferredCredentialsProvider.NtlmFactory(context).newCredentials();
            assertEquals("", credentials.getPassword());
        }
    }
}
