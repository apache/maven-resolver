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

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;

import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.internal.impl.DefaultRepositoryKeyFunctionFactory;
import org.eclipse.aether.internal.impl.DefaultRepositorySystemLifecycle;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.resolution.ArtifactRequest;
import org.eclipse.aether.resolution.ArtifactResult;
import org.eclipse.aether.spi.io.PathProcessorSupport;
import org.junit.jupiter.api.io.TempDir;

/**
 * UT for {@link GroupIdRemoteRepositoryFilterSource}.
 */
public class GroupIdRemoteRepositoryFilterSourceTest extends RemoteRepositoryFilterSourceTestSupport {
    @TempDir
    private Path tempDir;

    private GroupIdRemoteRepositoryFilterSource groupIdRemoteRepositoryFilterSource;

    @Override
    protected GroupIdRemoteRepositoryFilterSource getRemoteRepositoryFilterSource(
            DefaultRepositorySystemSession session, RemoteRepository remoteRepository) {
        return groupIdRemoteRepositoryFilterSource = new GroupIdRemoteRepositoryFilterSource(
                new DefaultRepositoryKeyFunctionFactory(),
                new DefaultRepositorySystemLifecycle(),
                new PathProcessorSupport());
    }

    @Override
    protected void enableSource(DefaultRepositorySystemSession session, boolean enabled) {
        session.setConfigProperty(
                "aether.remoteRepositoryFilter." + GroupIdRemoteRepositoryFilterSource.NAME,
                Boolean.valueOf(enabled).toString());
    }

    @Override
    protected void setOutcome(DefaultRepositorySystemSession session, boolean outcome) {
        session.setConfigProperty(
                "aether.remoteRepositoryFilter." + GroupIdRemoteRepositoryFilterSource.NAME + ".noInputOutcome",
                Boolean.valueOf(outcome).toString());
    }

    protected void allowArtifact(
            DefaultRepositorySystemSession session, RemoteRepository remoteRepository, Artifact artifact) {
        DefaultRepositorySystemSession newSession = new DefaultRepositorySystemSession(session);
        try {
            Artifact resolvedArtifact = artifact.setPath(Files.createTempFile(tempDir, "test", "tmp"));
            ArtifactResult artifactResult = new ArtifactResult(
                    new ArtifactRequest(resolvedArtifact, Collections.singletonList(remoteRepository), "context"));
            artifactResult.setArtifact(resolvedArtifact);
            artifactResult.setRepository(remoteRepository);
            List<ArtifactResult> artifactResults = Collections.singletonList(artifactResult);
            enableSource(newSession, true);
            newSession.setConfigProperty(
                    "aether.remoteRepositoryFilter." + GroupIdRemoteRepositoryFilterSource.NAME + ".record",
                    Boolean.TRUE.toString());
            groupIdRemoteRepositoryFilterSource.postProcess(newSession, artifactResults);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
