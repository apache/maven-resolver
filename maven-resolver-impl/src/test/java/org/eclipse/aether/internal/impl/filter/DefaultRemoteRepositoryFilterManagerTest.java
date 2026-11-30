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
package org.eclipse.aether.internal.impl.filter;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.internal.test.util.TestUtils;
import org.eclipse.aether.metadata.DefaultMetadata;
import org.eclipse.aether.metadata.Metadata;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.spi.connector.filter.RemoteRepositoryFilter;
import org.eclipse.aether.spi.connector.filter.RemoteRepositoryFilterSource;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class DefaultRemoteRepositoryFilterManagerTest {
    private final DefaultRepositorySystemSession session = TestUtils.newSession();

    private final RemoteRepository repository =
            new RemoteRepository.Builder("test", "default", "https://irrelevant.com").build();

    private final Artifact artifact = new DefaultArtifact("org.one:aid:1.0");

    private final Metadata metadata = new DefaultMetadata("org.one", "maven-metadata.xml", Metadata.Nature.RELEASE);

    /**
     * A source whose filter gives the same outcome for each artifact and metadata; {@code null} disables the source.
     */
    private static RemoteRepositoryFilterSource source(Boolean accepted, String reasoning) {
        if (accepted == null) {
            return session -> null;
        }
        RemoteRepositoryFilter.Result result = new RemoteRepositoryFilter.Result() {
            @Override
            public boolean isAccepted() {
                return accepted;
            }

            @Override
            public String reasoning() {
                return reasoning;
            }
        };
        RemoteRepositoryFilter filter = new RemoteRepositoryFilter() {
            @Override
            public Result acceptArtifact(RemoteRepository remoteRepository, Artifact artifact) {
                return result;
            }

            @Override
            public Result acceptMetadata(RemoteRepository remoteRepository, Metadata metadata) {
                return result;
            }
        };
        return session -> filter;
    }

    private RemoteRepositoryFilter filter(Map<String, RemoteRepositoryFilterSource> sources) {
        return new DefaultRemoteRepositoryFilterManager(sources).getRemoteRepositoryFilter(session);
    }

    @Test
    void noFilterWithoutParticipants() {
        assertNull(filter(Collections.emptyMap()));
        assertNull(filter(Collections.singletonMap("off", source(null, null))));
    }

    @Test
    void acceptedWhenAllParticipantsAccept() {
        Map<String, RemoteRepositoryFilterSource> sources = new HashMap<>();
        sources.put("one", source(true, "one allows"));
        sources.put("two", source(true, "two allows"));
        RemoteRepositoryFilter filter = filter(sources);

        for (RemoteRepositoryFilter.Result result : Arrays.asList(
                filter.acceptArtifact(repository, artifact), filter.acceptMetadata(repository, metadata))) {
            assertTrue(result.isAccepted());
            assertEquals("", result.reasoning());
        }
    }

    @Test
    void rejectedWithReasoningOfRejectingParticipants() {
        Map<String, RemoteRepositoryFilterSource> sources = new HashMap<>();
        sources.put("one", source(true, "one allows"));
        sources.put("two", source(false, "two denies"));
        sources.put("three", source(false, "three denies"));
        sources.put("off", source(null, null));
        RemoteRepositoryFilter filter = filter(sources);

        for (RemoteRepositoryFilter.Result result : Arrays.asList(
                filter.acceptArtifact(repository, artifact), filter.acceptMetadata(repository, metadata))) {
            assertFalse(result.isAccepted());
            assertEquals(
                    new HashSet<>(Arrays.asList("two denies", "three denies")),
                    new HashSet<>(Arrays.asList(result.reasoning().split("; "))));
        }
    }

    @Test
    void singleRejectingParticipantKeepsItsReasoning() {
        RemoteRepositoryFilter filter = filter(Collections.singletonMap("one", source(false, "one denies")));

        RemoteRepositoryFilter.Result result = filter.acceptArtifact(repository, artifact);
        assertFalse(result.isAccepted());
        assertEquals("one denies", result.reasoning());
    }
}
