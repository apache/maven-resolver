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
package org.eclipse.aether.internal.impl;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import org.eclipse.aether.Keys;
import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.metadata.Metadata;
import org.eclipse.aether.repository.LocalArtifactRegistration;
import org.eclipse.aether.repository.LocalArtifactRequest;
import org.eclipse.aether.repository.LocalArtifactResult;
import org.eclipse.aether.repository.LocalMetadataRegistration;
import org.eclipse.aether.repository.LocalMetadataRequest;
import org.eclipse.aether.repository.LocalMetadataResult;
import org.eclipse.aether.repository.LocalRepository;
import org.eclipse.aether.repository.LocalRepositoryManager;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.repository.RepositoryKeyFunction;
import org.eclipse.aether.util.PathUtils;
import org.eclipse.aether.util.repository.RepositoryIdHelper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static java.util.Objects.requireNonNull;

/**
 * A local repository manager that realizes the classical Maven 2.0 local repository.
 */
class SimpleLocalRepositoryManager implements LocalRepositoryManager {
    private static final Logger LOGGER = LoggerFactory.getLogger(SimpleLocalRepositoryManager.class);

    /**
     * The local repository directory holding the session private areas of transient remote repositories, see
     * {@link RemoteRepository#isTransient()}.
     */
    static final String TRANSIENT_DIRECTORY = ".transient";

    protected final LocalRepository repository;

    protected final LocalPathComposer localPathComposer;

    protected final RepositoryKeyFunction simpleRepositoryKeyFunction;

    /**
     * Repository key function used for the provenance tracking entries and for the per-repository directory of
     * transient repositories. URL-qualified by default, so two repositories merely sharing an id are not treated as
     * the same origin - see {@link org.eclipse.aether.ConfigurationProperties#REPOSITORY_TRACKING_REPOSITORY_KEY_FUNCTION}.
     */
    protected final RepositoryKeyFunction trackingRepositoryKeyFunction;

    /**
     * The local repository relative path of the session private area of transient repositories.
     */
    private final String transientSessionPath;

    private boolean transientCleanupRegistered;

    private final AtomicBoolean transientCleanupWarned = new AtomicBoolean(false);

    SimpleLocalRepositoryManager(
            Path basePath,
            String type,
            LocalPathComposer localPathComposer,
            RepositoryKeyFunction trackingRepositoryKeyFunction,
            String sessionId) {
        requireNonNull(basePath, "base directory cannot be null");
        repository = new LocalRepository(basePath.toAbsolutePath(), type);
        this.localPathComposer = requireNonNull(localPathComposer);
        this.simpleRepositoryKeyFunction =
                RepositoryIdHelper.getRepositoryKeyFunction(RepositoryIdHelper.RepositoryKeyType.SIMPLE.name());
        this.trackingRepositoryKeyFunction = requireNonNull(trackingRepositoryKeyFunction);
        PathUtils.validatePathComponent(sessionId, "session ID");
        this.transientSessionPath = TRANSIENT_DIRECTORY + '/' + sessionId;
    }

    /**
     * Returns the local repository relative path of the session private area of transient repositories.
     */
    String getTransientSessionPath() {
        return transientSessionPath;
    }

    /**
     * Makes sure the session private area of transient repositories is deleted when the session ends. The deletion is
     * registered once per logical session (sessions sharing session data, see {@code SessionIdUtils}) and local
     * repository, so a derived session ending does not delete the area its parent still uses.
     */
    void registerTransientCleanup(RepositorySystemSession session) {
        Path directory = repository.getBasePath().resolve(transientSessionPath);
        transientCleanupRegistered = (Boolean) session.getData()
                .computeIfAbsent(
                        Keys.of(SimpleLocalRepositoryManager.class, "transientCleanup", directory),
                        () -> session.addOnSessionEndedHandler(() -> deleteTree(directory)));
    }

    private static void deleteTree(Path directory) {
        if (!Files.isDirectory(directory)) {
            return;
        }
        LOGGER.debug("Deleting transient repositories area {}", directory);
        try (Stream<Path> paths = Files.walk(directory)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.delete(path);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } catch (IOException | UncheckedIOException e) {
            LOGGER.warn("Failed to delete transient repositories area {}", directory, e);
        }
    }

    /**
     * Prefixes the path with the session private area of the repository, if it is transient. Applied outermost, so
     * it is the top level whatever local path (prefix) composer is configured.
     *
     * @param path the path to prefix, may be {@code null} or empty
     */
    protected String transientPath(RemoteRepository repository, String path) {
        if (!repository.isTransient()) {
            return path;
        }
        if (!transientCleanupRegistered && transientCleanupWarned.compareAndSet(false, true)) {
            LOGGER.warn(
                    "Transient repository {} is used, but this session does not support session end handlers:"
                            + " {} will not be deleted",
                    repository.getId(),
                    getRepository().getBasePath().resolve(transientSessionPath));
        }
        String key = trackingRepositoryKeyFunction.apply(repository, null);
        PathUtils.validatePathComponent(key, "repository key");
        String prefix = transientSessionPath + '/' + key;
        return path == null || path.isEmpty() ? prefix : prefix + '/' + path;
    }

    @Override
    public LocalRepository getRepository() {
        return repository;
    }

    @Deprecated
    @Override
    public String getPathForLocalArtifact(Artifact artifact) {
        requireNonNull(artifact, "artifact cannot be null");
        return localPathComposer.getPathForArtifact(artifact, true);
    }

    @Deprecated
    @Override
    public String getPathForRemoteArtifact(Artifact artifact, RemoteRepository repository, String context) {
        requireNonNull(artifact, "artifact cannot be null");
        requireNonNull(repository, "repository cannot be null");
        return transientPath(repository, localPathComposer.getPathForArtifact(artifact, false));
    }

    @Deprecated
    @Override
    public String getPathForLocalMetadata(Metadata metadata) {
        requireNonNull(metadata, "metadata cannot be null");
        return localPathComposer.getPathForMetadata(metadata, LocalRepository.ID);
    }

    @Deprecated
    @Override
    public String getPathForRemoteMetadata(Metadata metadata, RemoteRepository repository, String context) {
        requireNonNull(metadata, "metadata cannot be null");
        requireNonNull(repository, "repository cannot be null");
        return transientPath(
                repository,
                localPathComposer.getPathForMetadata(metadata, simpleRepositoryKeyFunction.apply(repository, context)));
    }

    @Override
    public LocalArtifactResult find(RepositorySystemSession session, LocalArtifactRequest request) {
        requireNonNull(session, "session cannot be null");
        requireNonNull(request, "request cannot be null");
        Artifact artifact = request.getArtifact();
        LocalArtifactResult result = new LocalArtifactResult(request);

        Path filePath;

        // Local repository CANNOT have timestamped installed, they are created only during deploy
        if (Objects.equals(artifact.getVersion(), artifact.getBaseVersion())) {
            filePath = getAbsolutePathForLocalArtifact(artifact);
            if (Files.isRegularFile(filePath)) {
                result.setPath(filePath);
                result.setAvailable(true);
            }
        }

        if (!result.isAvailable()) {
            for (RemoteRepository repository : request.getRepositories()) {
                filePath = getAbsolutePathForRemoteArtifact(artifact, repository, request.getContext());
                if (Files.isRegularFile(filePath)) {
                    result.setPath(filePath);
                    result.setAvailable(true);
                    break;
                }
            }
        }

        return result;
    }

    @Override
    public void add(RepositorySystemSession session, LocalArtifactRegistration request) {
        requireNonNull(session, "session cannot be null");
        requireNonNull(request, "request cannot be null");
        // noop
    }

    @Override
    public LocalMetadataResult find(RepositorySystemSession session, LocalMetadataRequest request) {
        requireNonNull(session, "session cannot be null");
        requireNonNull(request, "request cannot be null");
        LocalMetadataResult result = new LocalMetadataResult(request);

        String path;

        Metadata metadata = request.getMetadata();
        String context = request.getContext();
        RemoteRepository remote = request.getRepository();

        if (remote != null) {
            path = getPathForRemoteMetadata(metadata, remote, context);
        } else {
            path = getPathForLocalMetadata(metadata);
        }

        Path filePath = getRepository().getBasePath().resolve(path);
        if (Files.isRegularFile(filePath)) {
            result.setPath(filePath);
        }

        return result;
    }

    @Override
    public void add(RepositorySystemSession session, LocalMetadataRegistration request) {
        requireNonNull(session, "session cannot be null");
        requireNonNull(request, "request cannot be null");
        // noop
    }

    @Override
    public String toString() {
        return String.valueOf(getRepository());
    }
}
