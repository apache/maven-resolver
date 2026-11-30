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
package org.eclipse.aether.util.repository;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.eclipse.aether.repository.Authentication;
import org.eclipse.aether.repository.AuthenticationContext;
import org.eclipse.aether.repository.AuthenticationDigest;

import static java.util.Objects.requireNonNull;

/**
 * Authentication block that adds token header names to {@link AuthenticationContext#HTTP_TOKEN_HEADERS}. Unlike
 * {@link StringAuthentication}, it merges into the names already in the context instead of replacing them, so
 * combined authentications (for example via {@link AuthenticationBuilder#addCustom(Authentication)}) send the token
 * headers of all of them.
 */
final class TokenHeadersAuthentication implements Authentication {

    private final List<String> headers;

    TokenHeadersAuthentication(List<String> headers) {
        this.headers = new ArrayList<>(requireNonNull(headers, "headers cannot be null"));
    }

    public void fill(AuthenticationContext context, String key, Map<String, String> data) {
        requireNonNull(context, "context cannot be null");
        // the context fills all blocks again on every missing key it is asked for: merging by exact name keeps that
        // idempotent; the same header in another letter case is kept, and rejected as duplicate by the transports
        String existing = context.get(AuthenticationContext.HTTP_TOKEN_HEADERS);
        List<String> merged = new ArrayList<>();
        if (existing != null) {
            merged.addAll(Arrays.asList(existing.split(",", -1)));
        }
        for (String header : headers) {
            if (!merged.contains(header)) {
                merged.add(header);
            }
        }
        context.put(AuthenticationContext.HTTP_TOKEN_HEADERS, String.join(",", merged));
    }

    public void digest(AuthenticationDigest digest) {
        requireNonNull(digest, "digest cannot be null");
        digest.update(AuthenticationContext.HTTP_TOKEN_HEADERS, String.join(",", headers));
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (obj == null || !getClass().equals(obj.getClass())) {
            return false;
        }
        return headers.equals(((TokenHeadersAuthentication) obj).headers);
    }

    @Override
    public int hashCode() {
        return headers.hashCode();
    }

    @Override
    public String toString() {
        return AuthenticationContext.HTTP_TOKEN_HEADERS + "=" + String.join(",", headers);
    }
}
