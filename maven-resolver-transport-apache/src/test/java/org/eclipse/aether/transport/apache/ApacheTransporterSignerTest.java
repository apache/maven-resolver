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

import java.net.URI;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.http.HttpHost;
import org.apache.http.message.BasicHttpRequest;
import org.eclipse.aether.ConfigurationProperties;
import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.spi.io.PathProcessorSupport;
import org.eclipse.aether.util.connector.transport.http.HttpRequestSigner;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * UT for the life cycle of the request signer in {@link ApacheTransporter}: the transporter owns it from creation.
 */
class ApacheTransporterSignerTest {
    private static final class CountingSigner implements HttpRequestSigner {
        final AtomicInteger closed = new AtomicInteger();

        @Override
        public Map<String, String> sign(String method, URI uri, Map<String, String> headers) {
            return Collections.emptyMap();
        }

        @Override
        public Set<String> signedHeaderNames() {
            Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            names.add("Authorization");
            return names;
        }

        @Override
        public void close() {
            closed.incrementAndGet();
        }
    }

    private final RemoteRepository repository =
            new RemoteRepository.Builder("s3", "default", "http://localhost:1/bucket/").build();

    @Test
    void signerIsClosedWhenConstructionFails() {
        DefaultRepositorySystemSession session = new DefaultRepositorySystemSession(h -> true);
        // a header the signer owns fails the construction, after the signer was made
        session.setConfigProperty(
                ConfigurationProperties.HTTP_HEADERS, Collections.singletonMap("Authorization", "secret-value"));
        CountingSigner signer = new CountingSigner();

        IllegalArgumentException e = assertThrows(
                IllegalArgumentException.class,
                () -> ApacheTransporter.create(repository, session, null, new PathProcessorSupport(), ctx -> signer));

        assertEquals(1, signer.closed.get());
        assertFalse(e.getMessage().contains("secret-value"), e.getMessage());
    }

    @Test
    void signerIsClosedWithTheTransporter() throws Exception {
        DefaultRepositorySystemSession session = new DefaultRepositorySystemSession(h -> true);
        CountingSigner signer = new CountingSigner();

        ApacheTransporter transporter =
                ApacheTransporter.create(repository, session, null, new PathProcessorSupport(), ctx -> signer);
        assertEquals(0, signer.closed.get());
        transporter.close();

        assertEquals(1, signer.closed.get());
    }

    @Test
    void explicitDefaultPortIsSignedAsSent() {
        HttpHost target = new HttpHost("example.com", 443, "https");
        BasicHttpRequest request = new BasicHttpRequest("GET", "/bucket/key");
        // what HttpClient 4 sends for a repository URL with an explicit default port
        request.setHeader("Host", "example.com:443");

        URI uri = ApacheTransporter.signingUri(request, target);

        assertEquals(URI.create("https://example.com/bucket/key"), uri);
        assertEquals("example.com", request.getFirstHeader("Host").getValue());
    }

    @Test
    void otherPortsAreKept() {
        HttpHost target = new HttpHost("example.com", 8443, "https");
        BasicHttpRequest request = new BasicHttpRequest("GET", "/bucket/key");
        request.setHeader("Host", "example.com:8443");

        URI uri = ApacheTransporter.signingUri(request, target);

        assertEquals(URI.create("https://example.com:8443/bucket/key"), uri);
        assertEquals("example.com:8443", request.getFirstHeader("Host").getValue());
        // 80 is not the default of https
        HttpHost odd = new HttpHost("example.com", 80, "https");
        BasicHttpRequest oddRequest = new BasicHttpRequest("GET", "/k");
        oddRequest.setHeader("Host", "example.com:80");
        assertEquals(URI.create("https://example.com:80/k"), ApacheTransporter.signingUri(oddRequest, odd));
    }
}
