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
package org.eclipse.aether.transport.jetty;

import java.net.URI;
import java.util.Arrays;
import java.util.Map;

import org.eclipse.aether.util.connector.transport.http.AwsSigV4RequestSigner;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * UT for {@link OriginScopedHeadersListener}: configured headers (and preemptively applied {@code Authorization})
 * must only be sent to the repository origin; any other target - which, on a client bound to one repository, can
 * only be a redirect hop - must not receive them. Nothing is sent over the wire: the listener is invoked directly
 * on requests the way the client-level headers listeners would be.
 */
class OriginScopedHeadersListenerTest {
    private static final URI ORIGIN = URI.create("https://repo.example.com/maven2/");

    private static HttpClient httpClient;

    @BeforeAll
    static void startClient() throws Exception {
        httpClient = new HttpClient();
        httpClient.start();
    }

    @AfterAll
    static void stopClient() throws Exception {
        httpClient.stop();
    }

    private static OriginScopedHeadersListener listener() {
        return new OriginScopedHeadersListener(ORIGIN, Arrays.asList("Authorization", "Private-Token"), Map.of());
    }

    private static Request newRequestWithConfiguredHeaders(String uri) {
        Request request = httpClient.newRequest(uri);
        request.headers(h -> {
            h.add("Authorization", "Bearer s3cr3t");
            h.add("Private-Token", "t0ken");
            h.add("Accept", "*/*");
        });
        return request;
    }

    private static void assertConfiguredHeadersPresent(Request request) {
        assertEquals("Bearer s3cr3t", request.getHeaders().get("Authorization"));
        assertEquals("t0ken", request.getHeaders().get("Private-Token"));
        assertNotNull(request.getHeaders().get("Accept"));
    }

    private static void assertConfiguredHeadersStripped(Request request) {
        assertNull(request.getHeaders().get("Authorization"));
        assertNull(request.getHeaders().get("Private-Token"));
        // headers not coming from the scoped set are left alone
        assertNotNull(request.getHeaders().get("Accept"));
    }

    @Test
    void keepsHeadersForOrigin() {
        Request request = newRequestWithConfiguredHeaders("https://repo.example.com/maven2/g/a/1.0/a-1.0.jar");
        listener().onHeaders(request);
        assertConfiguredHeadersPresent(request);
    }

    @Test
    void keepsHeadersForOriginWithExplicitDefaultPort() {
        Request request = newRequestWithConfiguredHeaders("https://repo.example.com:443/maven2/g/a/1.0/a-1.0.jar");
        listener().onHeaders(request);
        assertConfiguredHeadersPresent(request);
    }

    @Test
    void keepsHeadersForOriginWithDifferentHostCase() {
        Request request = newRequestWithConfiguredHeaders("https://REPO.Example.COM/maven2/g/a/1.0/a-1.0.jar");
        listener().onHeaders(request);
        assertConfiguredHeadersPresent(request);
    }

    @Test
    void stripsHeadersForCrossHostRedirectTarget() {
        Request request = newRequestWithConfiguredHeaders("https://cdn.example.net/pool/a-1.0.jar");
        listener().onHeaders(request);
        assertConfiguredHeadersStripped(request);
    }

    @Test
    void stripsHeadersForSchemeDowngradeOnSameHost() {
        Request request = newRequestWithConfiguredHeaders("http://repo.example.com/maven2/a-1.0.jar");
        listener().onHeaders(request);
        assertConfiguredHeadersStripped(request);
    }

    @Test
    void stripsHeadersForDifferentPortOnSameHost() {
        Request request = newRequestWithConfiguredHeaders("https://repo.example.com:8443/maven2/a-1.0.jar");
        listener().onHeaders(request);
        assertConfiguredHeadersStripped(request);
    }

    @Test
    void reappliesOriginHeadersForOrigin() {
        // e.g. a same-origin redirect hop: Jetty's request copy drops Authorization
        OriginScopedHeadersListener subject = new OriginScopedHeadersListener(
                ORIGIN,
                Arrays.asList("Authorization", "Private-Token"),
                Map.of("Authorization", "Bearer s3cr3t", "Private-Token", "t0ken"));
        Request request = httpClient.newRequest("https://repo.example.com/maven2/a-1.0.jar");
        subject.onHeaders(request);
        assertEquals("Bearer s3cr3t", request.getHeaders().get("Authorization"));
        assertEquals("t0ken", request.getHeaders().get("Private-Token"));

        request = httpClient.newRequest("https://cdn.example.net/pool/a-1.0.jar");
        subject.onHeaders(request);
        assertNull(request.getHeaders().get("Authorization"));
        assertNull(request.getHeaders().get("Private-Token"));
    }

    @Test
    void scopedHeaderNameMatchingIsCaseInsensitive() {
        OriginScopedHeadersListener subject =
                new OriginScopedHeadersListener(ORIGIN, Arrays.asList("private-token"), Map.of());
        Request request = newRequestWithConfiguredHeaders("https://cdn.example.net/pool/a-1.0.jar");
        subject.onHeaders(request);
        assertNull(request.getHeaders().get("Private-Token"));
        assertNotNull(request.getHeaders().get("Accept"));
    }

    private static OriginScopedHeadersListener signingListener() {
        AwsSigV4RequestSigner signer =
                new AwsSigV4RequestSigner("AKIDEXAMPLE", "secret".toCharArray(), null, "us-east-1", "s3");
        return new OriginScopedHeadersListener(
                ORIGIN,
                Arrays.asList("Private-Token", "Authorization", "x-amz-date", "x-amz-content-sha256"),
                Map.of("Private-Token", "t0ken"),
                signer,
                Map.of("Private-Token", "t0ken"));
    }

    @Test
    void signsRequestsToTheOriginAfterReapplyingHeaders() {
        // a redirect hop copy: the previous hop's signature is still there, the token is not
        Request request = httpClient.newRequest("https://repo.example.com/maven2/a-1.0.jar");
        request.headers(h -> {
            h.add("Authorization", "AWS4-HMAC-SHA256 Credential=stale");
            h.add("x-amz-date", "20000101T000000Z");
        });

        signingListener().onHeaders(request);

        assertEquals("t0ken", request.getHeaders().get("Private-Token"));
        String authorization = request.getHeaders().get("Authorization");
        assertTrue(authorization.startsWith("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/"), authorization);
        assertTrue(authorization.contains("SignedHeaders=host;private-token;"), authorization);
        assertNotEquals("20000101T000000Z", request.getHeaders().get("x-amz-date"));
        assertEquals("UNSIGNED-PAYLOAD", request.getHeaders().get("x-amz-content-sha256"));
    }

    @Test
    void leavesNoSignatureNorTokenOnOtherOrigins() {
        Request request = httpClient.newRequest("https://cdn.example.net/pool/a-1.0.jar");
        request.headers(h -> {
            h.add("Authorization", "AWS4-HMAC-SHA256 Credential=stale");
            h.add("x-amz-date", "20000101T000000Z");
            h.add("x-amz-content-sha256", "UNSIGNED-PAYLOAD");
            h.add("Private-Token", "t0ken");
        });

        signingListener().onHeaders(request);

        assertNull(request.getHeaders().get("Authorization"));
        assertNull(request.getHeaders().get("x-amz-date"));
        assertNull(request.getHeaders().get("x-amz-content-sha256"));
        assertNull(request.getHeaders().get("Private-Token"));
    }
}
