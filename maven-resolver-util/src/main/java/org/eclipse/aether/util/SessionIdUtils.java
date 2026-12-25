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
package org.eclipse.aether.util;

import java.util.UUID;

import org.eclipse.aether.Keys;
import org.eclipse.aether.RepositorySystemSession;

import static java.util.Objects.requireNonNull;

/**
 * Helper to get a globally unique ID for a session, usable with any {@link RepositorySystemSession} implementation.
 *
 * @since 2.0.28
 */
public final class SessionIdUtils {
    private static final Object SESSION_ID_KEY = Keys.of(SessionIdUtils.class, "sessionId");

    private SessionIdUtils() {
        // hide constructor
    }

    /**
     * Returns the ID of the logical session, stored in {@link RepositorySystemSession#getData()}. The first call wins:
     * a {@link RepositorySystemSession.CloseableSession} contributes its own
     * {@link RepositorySystemSession.CloseableSession#sessionId()}, any other session a random UUID. Sessions sharing
     * the same {@link org.eclipse.aether.SessionData}, like sessions derived from one another, share this ID; this is
     * intentional, as shared data means one logical session.
     *
     * @param session The session, must not be {@code null}.
     * @return The ID of the logical session, never {@code null}.
     */
    public static String sessionId(RepositorySystemSession session) {
        requireNonNull(session, "session cannot be null");
        return (String) session.getData()
                .computeIfAbsent(
                        SESSION_ID_KEY,
                        () -> session instanceof RepositorySystemSession.CloseableSession
                                ? ((RepositorySystemSession.CloseableSession) session).sessionId()
                                : UUID.randomUUID().toString());
    }
}
