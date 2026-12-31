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
import java.util.Map;
import java.util.Set;

/**
 * Signs HTTP requests of a repository by adding headers computed from the request about to be sent. Transports
 * call {@link #sign(String, URI, Map)} last, after token headers and configured headers are final, and apply the
 * returned headers. They never carry the headers named by {@link #signedHeaderNames()} to a request that goes to
 * another origin, and they refuse token headers and configured headers with such a name when they are created:
 * the signer owns those headers.
 *
 * @see HttpTransporterUtils#getHttpRequestSigner(org.eclipse.aether.RepositorySystemSession,
 *      org.eclipse.aether.repository.RemoteRepository)
 * @see HttpTransporterUtils#getSignedHeaders(HttpRequestSigner, Set, Map,
 *      org.eclipse.aether.repository.RemoteRepository)
 * @since 2.0.28
 */
public interface HttpRequestSigner extends AutoCloseable {
    /**
     * Computes the headers that sign the given request.
     *
     * @param method the HTTP method, never {@code null}
     * @param uri the absolute request URI as the transport will send it, never {@code null}
     * @param headers the headers the transport sends that the signature has to cover besides the ones the signer
     *     adds itself, never {@code null}, see
     *     {@link HttpTransporterUtils#getSignedHeaders(HttpRequestSigner, Set, Map,
     *     org.eclipse.aether.repository.RemoteRepository)}; the signer must reject a header it sets itself
     * @return the headers to set on the request, replacing any header of the same name; never {@code null}
     * @throws IllegalArgumentException if {@code headers} holds a header the signer sets itself
     */
    Map<String, String> sign(String method, URI uri, Map<String, String> headers);

    /**
     * The names of the headers {@link #sign(String, URI, Map)} may return, compared case-insensitively. Transports
     * remove them before signing a request again and before sending a request to another origin, and refuse token
     * headers and configured headers of these names.
     */
    Set<String> signedHeaderNames();

    /**
     * Releases what the signer holds, such as key material. Transports call it when they close; a closed signer
     * must not be used again. The default does nothing.
     */
    @Override
    default void close() {}
}
