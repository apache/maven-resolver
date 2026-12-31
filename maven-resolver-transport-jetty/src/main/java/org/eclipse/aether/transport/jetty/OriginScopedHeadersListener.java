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
import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.eclipse.aether.ConfigurationProperties;
import org.eclipse.aether.util.connector.transport.TransporterUtils;
import org.eclipse.aether.util.connector.transport.http.HttpRequestSigner;
import org.eclipse.jetty.client.Request;

/**
 * A client-level request headers listener that scopes operator-configured request headers
 * ({@code aether.transport.http.headers}) and preemptively applied {@code Authorization} to the repository origin.
 * <p>
 * Configured headers are stamped on every request the transporter creates and frequently carry credentials
 * ({@code Authorization}, cookies, private token headers). Jetty's redirector copies the original request headers
 * onto every redirect hop it follows - including hops that leave the repository origin - which would replay those
 * credentials to the redirect target host. Since each Jetty transporter instance is bound to exactly one
 * repository, and copied redirect requests pass through the client-level request listeners again (the same
 * mechanism {@link InsecureRedirectGuard} relies on), removing the scoped headers from any request whose target is
 * not the repository origin (same scheme, case-insensitive host and effective port) confines them to the
 * repository itself. Challenge-based authentication from the authentication store is URI-scoped by Jetty already
 * and is unaffected. Can be disabled via
 * {@link ConfigurationProperties#HTTP_ORIGIN_SCOPED_HEADERS}; token headers are scoped regardless.
 * <p>
 * Requests targeting the repository origin get the given origin headers (re)applied: Jetty's request copy drops
 * {@code Authorization} even on a same-origin redirect hop, and a hop returning to the repository origin after a
 * cross-origin one would otherwise lack the headers removed on the way out.
 * <p>
 * With a request signer, the signature headers are scoped like the other headers and, on requests to the origin,
 * computed again after the origin headers are applied, so every hop is signed for what it sends.
 * <p>
 * Registered as a {@link Request.HeadersListener} rather than a {@link Request.QueuedListener} so that the
 * callback fires <em>after</em> Jetty's content decoder factories have populated the {@code Accept-Encoding}
 * header.
 *
 * @since 2.0.23
 */
final class OriginScopedHeadersListener implements Request.HeadersListener {
    private final URI origin;

    private final Set<String> scopedHeaderNames;

    private final Map<String, String> originHeaders;

    private final HttpRequestSigner requestSigner;

    private final Map<String, String> signedHeaders;

    OriginScopedHeadersListener(URI origin, Collection<String> scopedHeaderNames, Map<String, String> originHeaders) {
        this(origin, scopedHeaderNames, originHeaders, null, Collections.emptyMap());
    }

    /**
     * @param requestSigner signs each request to the origin, after the origin headers are applied; may be
     *     {@code null}. Its {@code signedHeaderNames()} have to be among the scoped header names.
     * @param signedHeaders the headers to pass to the signer
     */
    OriginScopedHeadersListener(
            URI origin,
            Collection<String> scopedHeaderNames,
            Map<String, String> originHeaders,
            HttpRequestSigner requestSigner,
            Map<String, String> signedHeaders) {
        this.origin = origin;
        this.requestSigner = requestSigner;
        this.signedHeaders = signedHeaders;
        this.scopedHeaderNames = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        this.scopedHeaderNames.addAll(scopedHeaderNames);
        this.originHeaders = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        this.originHeaders.putAll(originHeaders);
    }

    @Override
    public void onHeaders(Request request) {
        if (scopedHeaderNames.isEmpty()) {
            return;
        }
        URI target = request.getURI();
        // fail closed: when the target cannot be determined, do not send the scoped headers
        if (target == null || !TransporterUtils.isSameOrigin(origin, target)) {
            request.headers(headers -> {
                for (String scopedHeaderName : scopedHeaderNames) {
                    headers.remove(scopedHeaderName);
                }
            });
        } else if (!originHeaders.isEmpty()) {
            // only when missing: never replace a value set for this request
            request.headers(headers -> originHeaders.forEach((name, value) -> {
                if (!headers.contains(name)) {
                    headers.put(name, value);
                }
            }));
        }
        if (requestSigner != null && target != null && TransporterUtils.isSameOrigin(origin, target)) {
            // sign last: the signature replaces the one a redirect hop copied from the previous request
            requestSigner
                    .sign(request.getMethod(), target, signedHeaders)
                    .forEach((name, value) -> request.headers(headers -> headers.put(name, value)));
        }
    }
}
