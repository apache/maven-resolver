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

import org.eclipse.aether.DefaultRepositorySystemSession;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

public class SessionIdUtilsTest {
    @Test
    void legacySessionGetsStableUuid() {
        DefaultRepositorySystemSession session = new DefaultRepositorySystemSession(h -> false);
        String id = SessionIdUtils.sessionId(session);
        assertEquals(id, UUID.fromString(id).toString());
        assertEquals(id, SessionIdUtils.sessionId(session));
    }

    @Test
    void sessionsSharingDataShareId() {
        DefaultRepositorySystemSession session = new DefaultRepositorySystemSession(h -> false);
        DefaultRepositorySystemSession copy = new DefaultRepositorySystemSession(session);
        assertEquals(SessionIdUtils.sessionId(session), SessionIdUtils.sessionId(copy));
    }

    @Test
    void sessionsWithOwnDataDiffer() {
        assertNotEquals(
                SessionIdUtils.sessionId(new DefaultRepositorySystemSession(h -> false)),
                SessionIdUtils.sessionId(new DefaultRepositorySystemSession(h -> false)));
    }
}
