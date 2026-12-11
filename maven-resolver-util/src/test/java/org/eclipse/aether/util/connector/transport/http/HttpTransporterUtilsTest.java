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
package org.eclipse.aether.util.connector.transport.http;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.eclipse.aether.ConfigurationProperties;
import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.internal.test.util.TestUtils;
import org.eclipse.aether.repository.Authentication;
import org.eclipse.aether.repository.AuthenticationContext;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.util.SessionIdUtils;
import org.eclipse.aether.util.StringDigestUtil;
import org.eclipse.aether.util.repository.AuthenticationBuilder;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class HttpTransporterUtilsTest {
    @Test
    void getRedirectMode() {
        DefaultRepositorySystemSession session = TestUtils.newSession();
        RemoteRepository repository = new RemoteRepository.Builder("repo", "", "https://host.com").build();

        assertEquals(
                ConfigurationProperties.DEFAULT_REDIRECT_MODE,
                HttpTransporterUtils.getRedirectMode(session, repository));

        session.setConfigProperty(
                ConfigurationProperties.HTTP_REDIRECT_MODE, ConfigurationProperties.RedirectMode.NONE);
        assertEquals(
                ConfigurationProperties.RedirectMode.NONE, HttpTransporterUtils.getRedirectMode(session, repository));

        session.setConfigProperty(
                ConfigurationProperties.HTTP_REDIRECT_MODE + ".repo",
                ConfigurationProperties.RedirectMode.SAME_AUTHORITY);
        assertEquals(
                ConfigurationProperties.RedirectMode.SAME_AUTHORITY,
                HttpTransporterUtils.getRedirectMode(session, repository));

        session = TestUtils.newSession();
        session.setConfigProperty(
                "aether.transport.url.redirectMode.repo", ConfigurationProperties.RedirectMode.SAME_AUTHORITY);
        assertEquals(
                ConfigurationProperties.RedirectMode.SAME_AUTHORITY,
                HttpTransporterUtils.getRedirectMode(session, repository, "aether.transport.url.redirectMode"));

        session.setConfigProperty(ConfigurationProperties.HTTP_REDIRECT_MODE, ConfigurationProperties.RedirectMode.ANY);
        assertEquals(
                ConfigurationProperties.RedirectMode.ANY,
                HttpTransporterUtils.getRedirectMode(session, repository, "aether.transport.url.redirectMode"));
    }

    @Test
    void getRedirectModeSupportsLegacyBooleanProperties() {
        DefaultRepositorySystemSession session = TestUtils.newSession();
        RemoteRepository repository = new RemoteRepository.Builder("repo", "", "https://host.com").build();
        String legacyProperty = "aether.transport.apache.followRedirects";

        assertEquals(
                ConfigurationProperties.RedirectMode.ANY,
                HttpTransporterUtils.getRedirectMode(session, repository, true, legacyProperty));

        session.setConfigProperty(legacyProperty + ".repo", false);
        assertEquals(
                ConfigurationProperties.RedirectMode.NONE,
                HttpTransporterUtils.getRedirectMode(session, repository, true, legacyProperty));

        session.setConfigProperty(
                ConfigurationProperties.HTTP_REDIRECT_MODE, ConfigurationProperties.RedirectMode.SAME_AUTHORITY);
        assertEquals(
                ConfigurationProperties.RedirectMode.SAME_AUTHORITY,
                HttpTransporterUtils.getRedirectMode(session, repository, true, legacyProperty));
    }

    @Test
    void isHttpOriginScopedHeaders() {
        DefaultRepositorySystemSession session = TestUtils.newSession();
        RemoteRepository repository = new RemoteRepository.Builder("repo", "", "https://host.com").build();

        assertTrue(HttpTransporterUtils.isOriginScopedHeaders(session, repository));

        session.setConfigProperty(ConfigurationProperties.HTTP_ORIGIN_SCOPED_HEADERS, false);
        assertFalse(HttpTransporterUtils.isOriginScopedHeaders(session, repository));

        session.setConfigProperty(ConfigurationProperties.HTTP_ORIGIN_SCOPED_HEADERS + ".repo", true);
        assertTrue(HttpTransporterUtils.isOriginScopedHeaders(session, repository));

        session = TestUtils.newSession();
        session.setConfigProperty("aether.transport.apache.originScopedHeaders.repo", false);
        assertFalse(HttpTransporterUtils.isOriginScopedHeaders(
                session, repository, "aether.transport.apache.originScopedHeaders"));

        session.setConfigProperty(ConfigurationProperties.HTTP_ORIGIN_SCOPED_HEADERS, true);
        assertTrue(HttpTransporterUtils.isOriginScopedHeaders(
                session, repository, "aether.transport.apache.originScopedHeaders"));
    }

    @Test
    void isHttpFollowInsecureRedirect() {
        DefaultRepositorySystemSession session = TestUtils.newSession();
        RemoteRepository repository = new RemoteRepository.Builder("repo", "", "https://host.com").build();

        assertFalse(HttpTransporterUtils.isFollowInsecureRedirect(session, repository));

        session.setConfigProperty(ConfigurationProperties.HTTP_FOLLOW_INSECURE_REDIRECT, true);
        assertTrue(HttpTransporterUtils.isFollowInsecureRedirect(session, repository));

        session.setConfigProperty(ConfigurationProperties.HTTP_FOLLOW_INSECURE_REDIRECT + ".repo", false);
        assertFalse(HttpTransporterUtils.isFollowInsecureRedirect(session, repository));

        session = TestUtils.newSession();
        session.setConfigProperty("aether.transport.apache.followInsecureRedirects.repo", true);
        assertTrue(HttpTransporterUtils.isFollowInsecureRedirect(
                session, repository, "aether.transport.apache.followInsecureRedirects"));
    }

    @Test
    void clampRemoteLastModifiedPassesPastAndPresentValues() {
        long testStart = System.currentTimeMillis();
        long past = testStart - 10_000L;
        assertEquals(past, HttpTransporterUtils.clampRemoteLastModified(past));
        assertEquals(0L, HttpTransporterUtils.clampRemoteLastModified(0L));
        assertEquals(-1L, HttpTransporterUtils.clampRemoteLastModified(-1L));
    }

    @Test
    void clampRemoteLastModifiedClampsFutureValuesToLocalClock() {
        long testStart = System.currentTimeMillis();
        long future = testStart + 365L * 24L * 60L * 60L * 1000L; // one year ahead
        long clamped = HttpTransporterUtils.clampRemoteLastModified(future);
        assertTrue(clamped >= testStart, "clamped value must not predate the call");
        assertTrue(clamped <= System.currentTimeMillis(), "clamped value must not exceed the local clock");
        assertTrue(clamped < future, "future-dated value must be clamped");
    }

    @Test
    void goodUris() throws URISyntaxException {
        URI uri;

        // URI gets appended / (slash), if there is no trailing slash

        uri = HttpTransporterUtils.getBaseUri(
                new RemoteRepository.Builder("as-is", "", "https://host.com/base/").build());
        assertEquals("https://host.com/base/", uri.toASCIIString());

        uri = HttpTransporterUtils.getBaseUri(
                new RemoteRepository.Builder("slash-append", "", "https://host.com/base").build());
        assertEquals("https://host.com/base/", uri.toASCIIString());

        uri = HttpTransporterUtils.getBaseUri(
                new RemoteRepository.Builder("root-append", "", "https://host.com").build());
        assertEquals("https://host.com/", uri.toASCIIString());
    }

    @Test
    void badUris() {
        assertThrows(
                URISyntaxException.class,
                () -> HttpTransporterUtils.getBaseUri(new RemoteRepository.Builder("opaque", "", "is:opaque").build()));
        assertThrows(
                URISyntaxException.class,
                () -> HttpTransporterUtils.getBaseUri(
                        new RemoteRepository.Builder("query", "", "https://host.com/path?query").build()));
        assertThrows(
                URISyntaxException.class,
                () -> HttpTransporterUtils.getBaseUri(
                        new RemoteRepository.Builder("fragment", "", "https://host.com/path#fragment").build()));
    }

    @Test
    void getBaseUriWithNonAscii() throws URISyntaxException {
        URI uri;

        uri = HttpTransporterUtils.getBaseUri(
                new RemoteRepository.Builder("repø", "default", "https://host.dk/repø").build());
        assertNotNull(uri);
        assertEquals("https", uri.getScheme());
        assertEquals("host.dk", uri.getHost());
        assertEquals("/repø/", uri.getPath());
        assertEquals("https://host.dk/rep%C3%B8/", uri.toASCIIString());

        uri = HttpTransporterUtils.getBaseUri(
                new RemoteRepository.Builder("repø", "default", "https://host.dk/rep%C3%B8").build());
        assertNotNull(uri);
        assertEquals("https", uri.getScheme());
        assertEquals("host.dk", uri.getHost());
        assertEquals("/repø/", uri.getPath());
        assertEquals("https://host.dk/rep%C3%B8/", uri.toASCIIString());

        uri = HttpTransporterUtils.getBaseUri(
                new RemoteRepository.Builder("räpo", "default", "https://host.de/räpo").build());
        assertNotNull(uri);
        assertEquals("https", uri.getScheme());
        assertEquals("host.de", uri.getHost());
        assertEquals("/räpo/", uri.getPath());
        assertEquals("https://host.de/r%C3%A4po/", uri.toASCIIString());

        uri = HttpTransporterUtils.getBaseUri(
                new RemoteRepository.Builder("räpo", "default", "https://host.de/r%C3%A4po").build());
        assertNotNull(uri);
        assertEquals("https", uri.getScheme());
        assertEquals("host.de", uri.getHost());
        assertEquals("/räpo/", uri.getPath());
        assertEquals("https://host.de/r%C3%A4po/", uri.toASCIIString());
    }

    @Test
    void getHttpServiceUnavailableCodesUsesDefaultCodes() {
        DefaultRepositorySystemSession session = new DefaultRepositorySystemSession();
        RemoteRepository repository = new RemoteRepository.Builder("test", "default", "https://example.com/").build();

        Set<Integer> codes = HttpTransporterUtils.getHttpServiceUnavailableCodes(session, repository);

        assertEquals(new HashSet<>(Arrays.asList(429, 502, 503, 504)), codes);
    }

    @Test
    void getHttpServiceUnavailableCodesSupportsCustomConfiguration() {
        DefaultRepositorySystemSession session = new DefaultRepositorySystemSession();
        RemoteRepository repository = new RemoteRepository.Builder("test", "default", "https://example.com/").build();

        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_SERVICE_UNAVAILABLE, "429,502");

        Set<Integer> codes = HttpTransporterUtils.getHttpServiceUnavailableCodes(session, repository);

        assertEquals(new HashSet<>(Arrays.asList(429, 502)), codes);
    }

    @Test
    void getHttpServiceUnavailableCodesSupportsRepositorySpecificConfiguration() {
        DefaultRepositorySystemSession session = new DefaultRepositorySystemSession();
        RemoteRepository repository = new RemoteRepository.Builder("test", "default", "https://example.com/").build();

        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_SERVICE_UNAVAILABLE + ".test", "502,504");

        Set<Integer> codes = HttpTransporterUtils.getHttpServiceUnavailableCodes(session, repository);

        assertEquals(new HashSet<>(Arrays.asList(502, 504)), codes);
    }

    private static Map<String, String> map(String... keyValues) {
        Map<String, String> result = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            result.put(keyValues[i], keyValues[i + 1]);
        }
        return result;
    }

    private static Map<String, String> putTokenHeaders(Authentication auth, Map<String, String> headers) {
        RemoteRepository repository = new RemoteRepository.Builder("test", "default", "https://localhost")
                .setAuthentication(auth)
                .build();
        try (AuthenticationContext context = AuthenticationContext.forRepository(TestUtils.newSession(), repository)) {
            HttpTransporterUtils.putTokenHeaders(context, headers);
        }
        return headers;
    }

    @Test
    void putTokenHeaders() {
        assertTrue(HttpTransporterUtils.putTokenHeaders(null, new HashMap<>()).isEmpty());
        assertEquals(
                Collections.singletonMap("X", "y"),
                putTokenHeaders(new AuthenticationBuilder().addUsername("u").build(), map("X", "y")));

        Map<String, String> headers = map("private-token", "configured", "X", "y");
        putTokenHeaders(
                new AuthenticationBuilder()
                        .addTokenHeader("Private-Token", "secret")
                        .build(),
                headers);
        assertEquals(map("Private-Token", "secret", "X", "y"), headers);

        char[] token = "secret".toCharArray();
        Authentication bearer =
                new AuthenticationBuilder().addBearerToken(token).build();
        assertEquals("secret", new String(token));
        assertEquals(
                map("Authorization", "Bearer secret"),
                putTokenHeaders(bearer, map("AUTHORIZATION", "Basic Zm9vOmJhcg==")));
    }

    @Test
    void putTokenHeadersMultiple() {
        Authentication auth = new AuthenticationBuilder()
                .addUsername("u")
                .addTokenHeader("CF-Access-Client-Id", "id")
                .addTokenHeader("CF-Access-Client-Secret", "secret".toCharArray())
                .addBearerToken("bearer")
                .build();
        RemoteRepository repository = new RemoteRepository.Builder("test", "default", "https://localhost")
                .setAuthentication(auth)
                .build();
        Map<String, String> headers = map("cf-access-client-id", "configured", "X", "y");
        try (AuthenticationContext context = AuthenticationContext.forRepository(TestUtils.newSession(), repository)) {
            Set<String> names = HttpTransporterUtils.putTokenHeaders(context, headers);
            assertEquals(3, names.size());
            assertTrue(names.contains("authorization"));
            assertTrue(names.contains("CF-ACCESS-CLIENT-SECRET"));
        }
        assertEquals(
                map(
                        "CF-Access-Client-Id",
                        "id",
                        "CF-Access-Client-Secret",
                        "secret",
                        "Authorization",
                        "Bearer bearer",
                        "X",
                        "y"),
                headers);
    }

    @Test
    void addTokenHeaderTwice() {
        AuthenticationBuilder builder = new AuthenticationBuilder().addBearerToken("first");
        assertThrows(IllegalArgumentException.class, () -> builder.addTokenHeader("authorization", "second"));
        char[] token = "second".toCharArray();
        assertThrows(IllegalArgumentException.class, () -> builder.addBearerToken(token));
        assertEquals(map("Authorization", "Bearer first"), putTokenHeaders(builder.build(), new HashMap<>()));
    }

    @Test
    void putTokenHeadersCombined() {
        Authentication inner =
                new AuthenticationBuilder().addTokenHeader("X-Inner", "inner").build();
        Authentication combined = new AuthenticationBuilder()
                .addTokenHeader("X-Outer", "outer")
                .addCustom(inner)
                .build();
        assertEquals(map("X-Outer", "outer", "X-Inner", "inner"), putTokenHeaders(combined, new HashMap<>()));
        assertEquals(
                combined,
                new AuthenticationBuilder()
                        .addTokenHeader("X-Outer", "outer")
                        .addCustom(inner)
                        .build());

        // re-filled on a missing key, the names stay the same
        RemoteRepository repository = new RemoteRepository.Builder("test", "default", "https://localhost")
                .setAuthentication(combined)
                .build();
        try (AuthenticationContext context = AuthenticationContext.forRepository(TestUtils.newSession(), repository)) {
            String names = context.get(AuthenticationContext.HTTP_TOKEN_HEADERS);
            assertNull(context.get(AuthenticationContext.USERNAME));
            assertEquals(names, context.get(AuthenticationContext.HTTP_TOKEN_HEADERS));
        }

        // same header: the token added last wins
        assertEquals(
                map("X-Token", "inner"),
                putTokenHeaders(
                        new AuthenticationBuilder()
                                .addTokenHeader("X-Token", "outer")
                                .addCustom(new AuthenticationBuilder()
                                        .addTokenHeader("X-Token", "inner")
                                        .build())
                                .build(),
                        new HashMap<>()));

        // same header in another letter case: rejected as duplicate
        assertThrows(
                IllegalArgumentException.class,
                () -> putTokenHeaders(
                        new AuthenticationBuilder()
                                .addTokenHeader("X-Token", "outer")
                                .addCustom(new AuthenticationBuilder()
                                        .addTokenHeader("x-token", "inner")
                                        .build())
                                .build(),
                        new HashMap<>()));
    }

    @Test
    void putTokenHeadersInvalid() {
        // listed header without token
        assertThrows(
                IllegalArgumentException.class,
                () -> putTokenHeaders(
                        new AuthenticationBuilder()
                                .addString(AuthenticationContext.HTTP_TOKEN_HEADERS, "X-Token")
                                .build(),
                        new HashMap<>()));
        // header listed twice
        assertThrows(
                IllegalArgumentException.class,
                () -> putTokenHeaders(
                        new AuthenticationBuilder()
                                .addString(AuthenticationContext.HTTP_TOKEN_HEADERS, "X-Token,x-token")
                                .addSecret(AuthenticationContext.HTTP_TOKEN_VALUE_PREFIX + "X-Token", "s")
                                .addSecret(AuthenticationContext.HTTP_TOKEN_VALUE_PREFIX + "x-token", "s")
                                .build(),
                        new HashMap<>()));
        // a comma in the header name splits it into headers without tokens
        for (String header :
                Arrays.asList("Host", "content-length", "Origin", "via", "Bad Header", "Bad:Header", "", "A,B")) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> putTokenHeaders(
                            new AuthenticationBuilder()
                                    .addTokenHeader(header, "s")
                                    .build(),
                            new HashMap<>()),
                    header);
        }
        // one invalid token header: none is put
        Map<String, String> headers = map("X", "y");
        assertThrows(
                IllegalArgumentException.class,
                () -> putTokenHeaders(
                        new AuthenticationBuilder()
                                .addTokenHeader("X-Token", "s")
                                .addTokenHeader("Host", "s")
                                .build(),
                        headers));
        assertEquals(map("X", "y"), headers);
        IllegalArgumentException e = assertThrows(
                IllegalArgumentException.class,
                () -> putTokenHeaders(
                        new AuthenticationBuilder()
                                .addTokenHeader("X-Token", "sec\r\nret")
                                .build(),
                        new HashMap<>()));
        assertFalse(e.getMessage().contains("sec"), e.getMessage());
        for (String value : Arrays.asList("", "  ", "s\u00e9cret", "secr\u20act")) {
            e = assertThrows(
                    IllegalArgumentException.class,
                    () -> putTokenHeaders(
                            new AuthenticationBuilder()
                                    .addTokenHeader("X-Token", value)
                                    .build(),
                            new HashMap<>()),
                    value);
            assertFalse(!value.trim().isEmpty() && e.getMessage().contains(value), e.getMessage());
        }
    }

    @Test
    void isValidTokenHeaderName() {
        for (String name : Arrays.asList(
                "Authorization", "Private-Token", "X-Api-Key", "X-Sec-Token", "Secret", "X-Proxy-Token", "Proxyish")) {
            assertTrue(HttpTransporterUtils.isValidTokenHeaderName(name), name);
        }
        for (String name : Arrays.asList(
                null,
                "",
                "Bad Header",
                "Host",
                "proxy-authorization",
                "Origin",
                "Via",
                "Content-Transfer-Encoding",
                "Access-Control-Request-Method",
                "Sec-Token",
                "sec-fetch-mode",
                "Proxy-Token",
                "proxy-token",
                "PROXY-X")) {
            assertFalse(HttpTransporterUtils.isValidTokenHeaderName(name), name);
        }
    }

    @Test
    void isValidTokenValue() {
        for (String value : Arrays.asList("secret", "Bearer secret", "a\tb", "!~")) {
            assertTrue(HttpTransporterUtils.isValidTokenValue(value), value);
        }
        for (String value : Arrays.asList(null, "", " \t", "a\r\nb", "a\u007Fb", "s\u00e9cret", "secr\u20act")) {
            assertFalse(HttpTransporterUtils.isValidTokenValue(value), value);
        }
    }

    @Test
    void sessionHeaderIsOptIn() {
        DefaultRepositorySystemSession session = TestUtils.newSession();
        RemoteRepository repository = new RemoteRepository.Builder("test", "default", "https://repo/").build();
        session.setConfigProperty(ConfigurationProperties.HTTP_HEADERS, Collections.singletonMap("X-Other", "other"));
        assertEquals(
                Collections.singletonMap("X-Other", "other"), HttpTransporterUtils.getHttpHeaders(session, repository));

        session.setConfigProperty(ConfigurationProperties.HTTP_SESSION_HEADER + ".test", "Maven-Session");
        Map<String, String> headers = HttpTransporterUtils.getHttpHeaders(session, repository);
        assertEquals(2, headers.size());
        assertEquals("other", headers.get("X-Other"));
        assertEquals(StringDigestUtil.sha1(SessionIdUtils.sessionId(session)), headers.get("Maven-Session"));
    }

    @Test
    void sessionHeaderYieldsToConfiguredHeader() {
        DefaultRepositorySystemSession session = TestUtils.newSession();
        RemoteRepository repository = new RemoteRepository.Builder("test", "default", "https://repo/").build();
        session.setConfigProperty(ConfigurationProperties.HTTP_HEADERS, Collections.singletonMap("maven-session", "x"));
        session.setConfigProperty(ConfigurationProperties.HTTP_SESSION_HEADER, "Maven-Session");
        assertEquals(
                Collections.singletonMap("maven-session", "x"),
                HttpTransporterUtils.getHttpHeaders(session, repository));
    }

    @Test
    void sessionHeaderRejectsInvalidName() {
        DefaultRepositorySystemSession session = TestUtils.newSession();
        RemoteRepository repository = new RemoteRepository.Builder("test", "default", "https://repo/").build();
        for (String name : new String[] {"Bad Name", "Host", "Proxy-Session"}) {
            session.setConfigProperty(ConfigurationProperties.HTTP_SESSION_HEADER, name);
            assertThrows(
                    IllegalArgumentException.class,
                    () -> HttpTransporterUtils.getHttpHeaders(session, repository),
                    name);
        }
    }
}
