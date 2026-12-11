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

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.eclipse.aether.Keys;
import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.impl.RemoteRepositoryFilterManager;
import org.eclipse.aether.metadata.Metadata;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.spi.connector.filter.RemoteRepositoryFilter;
import org.eclipse.aether.spi.connector.filter.RemoteRepositoryFilterSource;

import static java.util.Objects.requireNonNull;

/**
 * Default implementation of {@link RemoteRepositoryFilterManager}. Returns {@code null} if no filter source
 * provides a filter for the session.
 * <p>
 * The created {@link RemoteRepositoryFilter} instance is cached in session data, once per session instance, not once
 * per {@link org.eclipse.aether.SessionData}. Derived sessions share session data with their parent, but may be
 * reconfigured, and filters are built from (and keep) the session they were created for. For example, prefix discovery
 * resolves the prefix file with a derived session that skips the prefix filter; sharing the parent's filter with it
 * would recurse.
 *
 * @since 1.9.0
 */
@Singleton
@Named
public final class DefaultRemoteRepositoryFilterManager implements RemoteRepositoryFilterManager {
    private final Map<String, RemoteRepositoryFilterSource> sources;

    @Inject
    public DefaultRemoteRepositoryFilterManager(Map<String, RemoteRepositoryFilterSource> sources) {
        this.sources = requireNonNull(sources);
    }

    @Override
    public RemoteRepositoryFilter getRemoteRepositoryFilter(RepositorySystemSession session) {
        // use session specific key to distinguish between "derived" sessions
        Object sessionDiscriminator;
        if (session instanceof RepositorySystemSession.CloseableSession) {
            sessionDiscriminator = ((RepositorySystemSession.CloseableSession) session).sessionId();
        } else {
            sessionDiscriminator = System.identityHashCode(session);
        }
        return (RemoteRepositoryFilter) session.getData()
                .computeIfAbsent(Keys.of(DefaultRemoteRepositoryFilterManager.class, sessionDiscriminator), () -> {
                    HashMap<String, RemoteRepositoryFilter> filters = new HashMap<>();
                    for (Map.Entry<String, RemoteRepositoryFilterSource> entry : sources.entrySet()) {
                        RemoteRepositoryFilter filter = entry.getValue().getRemoteRepositoryFilter(session);
                        if (filter != null) {
                            filters.put(entry.getKey(), filter);
                        }
                    }
                    if (!filters.isEmpty()) {
                        return new Participants(filters);
                    } else {
                        return null;
                    }
                });
    }

    /**
     * {@link RemoteRepositoryFilter} instance when there are participant filters present. It evaluates into result
     * using {@link Consensus}. This filter runs for every artifact and every remote repository, so on the
     * "accepted" path it allocates nothing beyond what the participants allocate.
     */
    private static class Participants implements RemoteRepositoryFilter {
        private final RemoteRepositoryFilter[] participants;

        private Participants(Map<String, RemoteRepositoryFilter> participants) {
            this.participants = participants.values().toArray(new RemoteRepositoryFilter[0]);
        }

        @Override
        public RemoteRepositoryFilter.Result acceptArtifact(RemoteRepository remoteRepository, Artifact artifact) {
            List<RemoteRepositoryFilter.Result> rejected = null;
            for (RemoteRepositoryFilter participant : participants) {
                RemoteRepositoryFilter.Result result = participant.acceptArtifact(remoteRepository, artifact);
                if (!result.isAccepted()) {
                    if (rejected == null) {
                        rejected = new ArrayList<>(participants.length);
                    }
                    rejected.add(result);
                }
            }
            return rejected == null ? Consensus.ACCEPTED : new Consensus(rejected);
        }

        @Override
        public RemoteRepositoryFilter.Result acceptMetadata(RemoteRepository remoteRepository, Metadata metadata) {
            List<RemoteRepositoryFilter.Result> rejected = null;
            for (RemoteRepositoryFilter participant : participants) {
                RemoteRepositoryFilter.Result result = participant.acceptMetadata(remoteRepository, metadata);
                if (!result.isAccepted()) {
                    if (rejected == null) {
                        rejected = new ArrayList<>(participants.length);
                    }
                    rejected.add(result);
                }
            }
            return rejected == null ? Consensus.ACCEPTED : new Consensus(rejected);
        }
    }

    /**
     * {@link RemoteRepositoryFilter.Result} based on "consensus". All participant have to "accept" to make this
     * instance "accept". The reasoning joins the reasoning of the participants that did not accept, and it is
     * built only when asked for.
     */
    private static final class Consensus implements RemoteRepositoryFilter.Result {
        private static final Consensus ACCEPTED = new Consensus(Collections.emptyList());

        private final List<RemoteRepositoryFilter.Result> rejected;

        private Consensus(List<RemoteRepositoryFilter.Result> rejected) {
            this.rejected = rejected;
        }

        @Override
        public boolean isAccepted() {
            return rejected.isEmpty();
        }

        @Override
        public String reasoning() {
            return rejected.stream()
                    .map(RemoteRepositoryFilter.Result::reasoning)
                    .collect(Collectors.joining("; "));
        }
    }
}
