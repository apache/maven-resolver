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

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.RepositoryEvent;
import org.eclipse.aether.RepositoryEvent.EventType;
import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.SyncContext;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.artifact.ArtifactProperties;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.impl.RemoteRepositoryFilterManager;
import org.eclipse.aether.impl.UpdateCheckManager;
import org.eclipse.aether.impl.VersionResolver;
import org.eclipse.aether.internal.impl.filter.DefaultRemoteRepositoryFilterManager;
import org.eclipse.aether.internal.impl.filter.Filters;
import org.eclipse.aether.internal.test.util.TestFileUtils;
import org.eclipse.aether.internal.test.util.TestLocalRepositoryManager;
import org.eclipse.aether.internal.test.util.TestUtils;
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
import org.eclipse.aether.repository.RepositoryPolicy;
import org.eclipse.aether.repository.WorkspaceReader;
import org.eclipse.aether.repository.WorkspaceRepository;
import org.eclipse.aether.resolution.ArtifactRequest;
import org.eclipse.aether.resolution.ArtifactResolutionException;
import org.eclipse.aether.resolution.ArtifactResult;
import org.eclipse.aether.resolution.VersionRequest;
import org.eclipse.aether.resolution.VersionResolutionException;
import org.eclipse.aether.resolution.VersionResult;
import org.eclipse.aether.spi.connector.ArtifactDownload;
import org.eclipse.aether.spi.connector.MetadataDownload;
import org.eclipse.aether.spi.connector.filter.RemoteRepositoryFilter;
import org.eclipse.aether.spi.connector.filter.RemoteRepositoryFilterSource;
import org.eclipse.aether.spi.io.PathProcessorSupport;
import org.eclipse.aether.spi.resolution.ArtifactResolverPostProcessor;
import org.eclipse.aether.spi.resolution.ArtifactResolverPreProcessor;
import org.eclipse.aether.spi.synccontext.SyncContextFactory;
import org.eclipse.aether.transfer.ArtifactFilteredOutException;
import org.eclipse.aether.transfer.ArtifactNotFoundException;
import org.eclipse.aether.transfer.ArtifactTransferException;
import org.eclipse.aether.util.repository.RepositoryIdHelper;
import org.eclipse.aether.util.repository.SimpleResolutionErrorPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/**
 */
public class DefaultArtifactResolverTest {
    @TempDir
    private Path tempDir;

    private DefaultArtifactResolver resolver;

    private DefaultRepositorySystemSession session;

    private TestLocalRepositoryManager lrm;

    private StubRepositoryConnectorProvider repositoryConnectorProvider;

    private Artifact artifact;

    private RecordingRepositoryConnector connector;

    private HashMap<String, RemoteRepositoryFilterSource> remoteRepositoryFilterSources;

    private RemoteRepositoryFilterManager remoteRepositoryFilterManager;

    private Path createTempFile(String contents) throws IOException {
        Path file = Files.createTempFile(tempDir, "tmpfile-", ".data");
        Files.write(file, contents.getBytes(StandardCharsets.UTF_8));
        return file;
    }

    private static void writeString(Path file, String contents) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, contents.getBytes(StandardCharsets.UTF_8));
    }

    @BeforeEach
    void setup() {
        remoteRepositoryFilterSources = new HashMap<>();
        remoteRepositoryFilterManager = new DefaultRemoteRepositoryFilterManager(remoteRepositoryFilterSources);

        UpdateCheckManager updateCheckManager = new StaticUpdateCheckManager(true);
        repositoryConnectorProvider = new StubRepositoryConnectorProvider();
        VersionResolver versionResolver = new StubVersionResolver();
        session = TestUtils.newSession();
        lrm = (TestLocalRepositoryManager) session.getLocalRepositoryManager();
        resolver = setupArtifactResolver(versionResolver, updateCheckManager);

        artifact = new DefaultArtifact("gid", "aid", "", "ext", "ver");

        connector = new RecordingRepositoryConnector();
        repositoryConnectorProvider.setConnector(connector);
    }

    private DefaultArtifactResolver setupArtifactResolver(
            VersionResolver versionResolver, UpdateCheckManager updateCheckManager) {
        return new DefaultArtifactResolver(
                new PathProcessorSupport(),
                new StubRepositoryEventDispatcher(),
                versionResolver,
                updateCheckManager,
                repositoryConnectorProvider,
                new StubRemoteRepositoryManager(),
                new StubSyncContextFactory(),
                new DefaultOfflineController(),
                Collections.emptyMap(),
                Collections.emptyMap(),
                remoteRepositoryFilterManager);
    }

    @AfterEach
    void teardown() throws Exception {
        if (session.getLocalRepository() != null) {
            TestFileUtils.deleteFile(session.getLocalRepository().getBasePath().toFile());
        }
    }

    @Test
    void testResolveLocalArtifactSuccessful() throws IOException, ArtifactResolutionException {
        Path tmpFile = createTempFile("tmp");
        Map<String, String> properties = new HashMap<>();
        properties.put(ArtifactProperties.LOCAL_PATH, tmpFile.toAbsolutePath().toString());
        artifact = artifact.setProperties(properties);

        ArtifactRequest request = new ArtifactRequest(artifact, null, "");
        ArtifactResult result = resolver.resolveArtifact(session, request);

        assertTrue(result.getExceptions().isEmpty());

        Artifact resolved = result.getArtifact();
        assertNotNull(resolved.getPath());
        resolved = resolved.setPath(null);

        assertEquals(artifact, resolved);
    }

    @Test
    void testResolveLocalArtifactUnsuccessful() throws IOException {
        Path tmpFile = createTempFile("tmp");
        Map<String, String> properties = new HashMap<>();
        properties.put(ArtifactProperties.LOCAL_PATH, tmpFile.toAbsolutePath().toString());
        artifact = artifact.setProperties(properties);

        Files.delete(tmpFile);

        ArtifactRequest request = new ArtifactRequest(artifact, null, "");

        try {
            resolver.resolveArtifact(session, request);
            fail("expected exception");
        } catch (ArtifactResolutionException e) {
            assertNotNull(e.getResults());
            assertEquals(1, e.getResults().size());

            ArtifactResult result = e.getResults().get(0);

            assertSame(request, result.getRequest());

            assertFalse(result.getExceptions().isEmpty());
            assertInstanceOf(
                    ArtifactNotFoundException.class, result.getExceptions().get(0));

            Artifact resolved = result.getArtifact();
            assertNull(resolved);
        }
    }

    @Test
    void testResolveArtifactWithBlankVersionFailsWithClearMessage() {
        // the version resolver is a no-op stub here, so it reports the artifact's own (blank) version as
        // resolved; the resolver must reject that before it reaches the local repository path composer,
        // which would otherwise throw an unrelated IllegalArgumentException about an invalid path (MRESOLVER-597)
        Artifact noVersion = new DefaultArtifact("gid", "aid", "", "ext", "");

        ArtifactRequest request = new ArtifactRequest(noVersion, null, "");

        try {
            resolver.resolveArtifact(session, request);
            fail("expected exception");
        } catch (ArtifactResolutionException e) {
            assertNotNull(e.getResults());
            assertEquals(1, e.getResults().size());

            ArtifactResult result = e.getResults().get(0);

            assertFalse(result.getExceptions().isEmpty());
            assertInstanceOf(
                    ArtifactNotFoundException.class, result.getExceptions().get(0));
            assertTrue(result.getExceptions().get(0).getMessage().contains("missing or blank"));

            assertNull(result.getArtifact());
        }
    }

    @Test
    void testResolveArtifactWithWhitespaceOnlyVersionFailsWithClearMessage() {
        // a version made up of whitespace only is not null and not empty, but it is just as unusable as a
        // blank one and must be rejected the same way, not just literal ""
        Artifact whitespaceVersion = new DefaultArtifact("gid", "aid", "", "ext", " ");

        ArtifactRequest request = new ArtifactRequest(whitespaceVersion, null, "");

        try {
            resolver.resolveArtifact(session, request);
            fail("expected exception");
        } catch (ArtifactResolutionException e) {
            assertNotNull(e.getResults());
            assertEquals(1, e.getResults().size());

            ArtifactResult result = e.getResults().get(0);

            assertFalse(result.getExceptions().isEmpty());
            assertInstanceOf(
                    ArtifactNotFoundException.class, result.getExceptions().get(0));
            assertTrue(result.getExceptions().get(0).getMessage().contains("missing or blank"));

            assertNull(result.getArtifact());
        }
    }

    @Test
    void testResolveRemoteArtifact() throws ArtifactResolutionException {
        connector.setExpectGet(artifact);

        ArtifactRequest request = new ArtifactRequest(artifact, null, "");
        request.addRepository(new RemoteRepository.Builder("id", "default", "file:///").build());

        ArtifactResult result = resolver.resolveArtifact(session, request);

        assertTrue(result.getExceptions().isEmpty());

        Artifact resolved = result.getArtifact();
        assertNotNull(resolved.getPath());

        resolved = resolved.setPath(null);
        assertEquals(artifact, resolved);

        connector.assertSeenExpected();
    }

    @Test
    void testResolveRemoteSnapshotRegistersNormalizedCopy() throws ArtifactResolutionException {
        Artifact timestamped = new DefaultArtifact("gid", "aid", "", "ext", "1.0-20110329.221805-4");
        connector.setExpectGet(timestamped);

        ArtifactRequest request = new ArtifactRequest(timestamped, null, "");
        request.addRepository(new RemoteRepository.Builder("id", "default", "file:///").build());

        ArtifactResult result = resolver.resolveArtifact(session, request);

        assertTrue(result.getExceptions().isEmpty());

        // snapshot normalization (enabled by default) materialized a base-version copy of the download
        Artifact resolved = result.getArtifact();
        assertNotNull(resolved.getPath());
        assertTrue(resolved.getPath().getFileName().toString().contains("1.0-SNAPSHOT"));

        // both the timestamped download and its base-version copy must carry the repository provenance,
        // otherwise the untracked copy is later accepted as if it were locally installed
        assertEquals(2, lrm.getArtifactRegistration().size());
        assertTrue(
                lrm.getArtifactRegistration().stream().anyMatch(a -> "1.0-20110329.221805-4".equals(a.getVersion())));
        assertTrue(lrm.getArtifactRegistration().stream().anyMatch(a -> "1.0-SNAPSHOT".equals(a.getVersion())));

        connector.assertSeenExpected();
    }

    @Test
    void testResolveRemoteArtifactUnsuccessful() {
        RecordingRepositoryConnector connector = new RecordingRepositoryConnector() {

            @Override
            public void get(
                    Collection<? extends ArtifactDownload> artifactDownloads,
                    Collection<? extends MetadataDownload> metadataDownloads) {
                super.get(artifactDownloads, metadataDownloads);
                ArtifactDownload download = artifactDownloads.iterator().next();
                ArtifactTransferException exception =
                        new ArtifactNotFoundException(download.getArtifact(), null, "not found");
                download.setException(exception);
            }
        };

        connector.setExpectGet(artifact);
        repositoryConnectorProvider.setConnector(connector);

        ArtifactRequest request = new ArtifactRequest(artifact, null, "");
        request.addRepository(new RemoteRepository.Builder("id", "default", "file:///").build());

        try {
            resolver.resolveArtifact(session, request);
            fail("expected exception");
        } catch (ArtifactResolutionException e) {
            connector.assertSeenExpected();
            assertNotNull(e.getResults());
            assertEquals(1, e.getResults().size());

            ArtifactResult result = e.getResults().get(0);

            assertSame(request, result.getRequest());

            assertFalse(result.getExceptions().isEmpty());
            assertInstanceOf(
                    ArtifactNotFoundException.class, result.getExceptions().get(0));

            Artifact resolved = result.getArtifact();
            assertNull(resolved);
        }
    }

    private List<Boolean> resolveCachedFromForeignRepository() throws IOException, ArtifactResolutionException {
        writeString(lrm.getAbsolutePathForLocalArtifact(artifact), "cached");
        lrm.setArtifactAvailability(artifact, false);

        List<Boolean> existenceChecks = new ArrayList<>();
        RecordingRepositoryConnector connector = new RecordingRepositoryConnector() {

            @Override
            public void get(
                    Collection<? extends ArtifactDownload> artifactDownloads,
                    Collection<? extends MetadataDownload> metadataDownloads) {
                for (ArtifactDownload download : artifactDownloads) {
                    existenceChecks.add(download.isExistenceCheck());
                }
                super.get(artifactDownloads, metadataDownloads);
            }
        };
        connector.setExpectGet(artifact);
        repositoryConnectorProvider.setConnector(connector);

        ArtifactRequest request = new ArtifactRequest(artifact, null, "");
        request.addRepository(new RemoteRepository.Builder("id", "default", "file:///").build());

        ArtifactResult result = resolver.resolveArtifact(session, request);

        assertTrue(result.getExceptions().isEmpty());
        assertNotNull(result.getArtifact().getPath());
        assertEquals(1, lrm.getArtifactRegistration().size());
        connector.assertSeenExpected();

        return existenceChecks;
    }

    @Test
    void testResolveCachedFromForeignRepositoryDownloadsByDefault() throws IOException, ArtifactResolutionException {
        List<Boolean> existenceChecks = resolveCachedFromForeignRepository();

        assertEquals(Collections.singletonList(Boolean.FALSE), existenceChecks);
    }

    @Test
    void testResolveCachedFromForeignRepositoryLegacyExistenceCheck() throws IOException, ArtifactResolutionException {
        session.setConfigProperty(DefaultArtifactResolver.CONFIG_PROP_EXISTENCE_CHECK_RELABEL, true);

        List<Boolean> existenceChecks = resolveCachedFromForeignRepository();

        assertEquals(Collections.singletonList(Boolean.TRUE), existenceChecks);
    }

    @Test
    void testResolveRemoteArtifactAlwaysAcceptFilter() throws ArtifactResolutionException {
        remoteRepositoryFilterSources.put("filter1", Filters.neverAcceptFrom("invalid repo id"));
        remoteRepositoryFilterSources.put("filter2", Filters.alwaysAccept());
        connector.setExpectGet(artifact);

        ArtifactRequest request = new ArtifactRequest(artifact, null, "");
        request.addRepository(new RemoteRepository.Builder("id", "default", "file:///").build());

        ArtifactResult result = resolver.resolveArtifact(session, request);

        assertTrue(result.getExceptions().isEmpty());

        Artifact resolved = result.getArtifact();
        assertNotNull(resolved.getPath());

        resolved = resolved.setPath(null);
        assertEquals(artifact, resolved);

        connector.assertSeenExpected();
    }

    @Test
    void testResolveRemoteArtifactNeverAcceptFilter() {
        remoteRepositoryFilterSources.put("filter1", Filters.neverAcceptFrom("invalid repo id"));
        remoteRepositoryFilterSources.put("filter2", Filters.neverAccept());
        // connector.setExpectGet( artifact ); // should not see it

        ArtifactRequest request = new ArtifactRequest(artifact, null, "project");
        request.addRepository(new RemoteRepository.Builder("id", "default", "file:///").build());

        try {
            resolver.resolveArtifact(session, request);
            fail("expected exception");
        } catch (ArtifactResolutionException e) {
            connector.assertSeenExpected();
            assertNotNull(e.getResults());
            assertEquals(1, e.getResults().size());

            ArtifactResult result = e.getResults().get(0);

            assertSame(request, result.getRequest());

            assertFalse(result.getExceptions().isEmpty());
            assertInstanceOf(
                    ArtifactNotFoundException.class, result.getExceptions().get(0));
            assertEquals(
                    "never-accept: never accept", result.getExceptions().get(0).getMessage());

            Artifact resolved = result.getArtifact();
            assertNull(resolved);
        }
    }

    @Test
    void testResolveRemoteArtifactAlwaysAcceptFromRepoFilter() throws ArtifactResolutionException {
        remoteRepositoryFilterSources.put("filter1", Filters.alwaysAcceptFrom("id"));
        connector.setExpectGet(artifact);

        ArtifactRequest request = new ArtifactRequest(artifact, null, "");
        request.addRepository(new RemoteRepository.Builder("id", "default", "file:///").build());

        ArtifactResult result = resolver.resolveArtifact(session, request);

        assertTrue(result.getExceptions().isEmpty());

        Artifact resolved = result.getArtifact();
        assertNotNull(resolved.getPath());

        resolved = resolved.setPath(null);
        assertEquals(artifact, resolved);

        connector.assertSeenExpected();
    }

    @Test
    void testResolveRemoteArtifactNeverAcceptFilterFromRepo() {
        remoteRepositoryFilterSources.put("filter1", Filters.neverAcceptFrom("id"));
        // connector.setExpectGet( artifact ); // should not see it

        ArtifactRequest request = new ArtifactRequest(artifact, null, "project");
        request.addRepository(new RemoteRepository.Builder("id", "default", "file:///").build());

        try {
            resolver.resolveArtifact(session, request);
            fail("expected exception");
        } catch (ArtifactResolutionException e) {
            connector.assertSeenExpected();
            assertNotNull(e.getResults());
            assertEquals(1, e.getResults().size());

            ArtifactResult result = e.getResults().get(0);

            assertSame(request, result.getRequest());

            assertFalse(result.getExceptions().isEmpty());
            assertInstanceOf(
                    ArtifactNotFoundException.class, result.getExceptions().get(0));
            assertEquals(
                    "never-accept-id: matched", result.getExceptions().get(0).getMessage());

            Artifact resolved = result.getArtifact();
            assertNull(resolved);
        }
    }

    @Test
    void testResolveRemoteArtifactSkipsFilterForDisabledRepositoryPolicy() {
        remoteRepositoryFilterSources.put("filter1", Filters.neverAccept());
        RemoteRepository repository = new RemoteRepository.Builder("id", "default", "file:///")
                .setReleasePolicy(new RepositoryPolicy(
                        false, RepositoryPolicy.UPDATE_POLICY_DAILY, RepositoryPolicy.CHECKSUM_POLICY_WARN))
                .build();

        List<LocalArtifactRequest> localRequests = new ArrayList<>();
        session.setLocalRepositoryManager(new TestLocalRepositoryManager() {
            @Override
            public LocalArtifactResult find(RepositorySystemSession session, LocalArtifactRequest request) {
                localRequests.add(request);
                return super.find(session, request);
            }
        });

        ArtifactRequest request = new ArtifactRequest(artifact, null, "project");
        request.addRepository(repository);

        try {
            resolver.resolveArtifact(session, request);
            fail("expected exception");
        } catch (ArtifactResolutionException e) {
            assertTrue(e.getResults().get(0).getExceptions().stream()
                    .noneMatch(ArtifactFilteredOutException.class::isInstance));
            // a local miss costs a lookup with all repositories, then one with the filtered repositories
            assertEquals(2, localRequests.size());
            assertTrue(localRequests.get(1).getRepositories().isEmpty());
        }
    }

    /**
     * A local repository manager that reports the file of an artifact as cached from the repository with
     * {@code repositoryId}: available only when the request has that repository.
     */
    private static TestLocalRepositoryManager cachedFrom(String repositoryId) {
        return new TestLocalRepositoryManager() {
            @Override
            public LocalArtifactResult find(RepositorySystemSession session, LocalArtifactRequest request) {
                LocalArtifactResult result = super.find(session, request);
                RemoteRepository source = request.getRepositories().stream()
                        .filter(r -> r.getId().equals(repositoryId))
                        .findFirst()
                        .orElse(null);
                return result.setAvailable(result.getPath() != null && source != null)
                        .setRepository(source);
            }
        };
    }

    @Test
    void testResolveLocalArtifactFromAcceptedRepositoryRecordsNoFilteredOutRepositories()
            throws IOException, ArtifactResolutionException {
        remoteRepositoryFilterSources.put("filter1", Filters.neverAcceptFrom("other"));
        TestLocalRepositoryManager cachedLrm = cachedFrom("id");
        session.setLocalRepositoryManager(cachedLrm);
        writeString(cachedLrm.getAbsolutePathForLocalArtifact(artifact), "cached");
        // connector.setExpectGet( artifact ); // should not see it

        ArtifactRequest request = new ArtifactRequest(artifact, null, "");
        request.addRepository(new RemoteRepository.Builder("id", "default", "file:///").build());
        request.addRepository(new RemoteRepository.Builder("other", "default", "file:///").build());

        ArtifactResult result = resolver.resolveArtifact(session, request);

        assertTrue(result.getExceptions().isEmpty());
        assertNotNull(result.getArtifact().getPath());
        assertEquals("id", result.getRepository().getId());
        connector.assertSeenExpected();
    }

    @Test
    void testResolveLocalArtifactFromRejectedRepositoryIsNotUsed() throws IOException {
        remoteRepositoryFilterSources.put("filter1", Filters.neverAcceptFrom("id"));
        TestLocalRepositoryManager cachedLrm = cachedFrom("id");
        session.setLocalRepositoryManager(cachedLrm);
        writeString(cachedLrm.getAbsolutePathForLocalArtifact(artifact), "cached");

        ArtifactRequest request = new ArtifactRequest(artifact, null, "project");
        request.addRepository(new RemoteRepository.Builder("id", "default", "file:///").build());

        ArtifactResolutionException e =
                assertThrows(ArtifactResolutionException.class, () -> resolver.resolveArtifact(session, request));
        ArtifactResult result = e.getResults().get(0);
        assertNull(result.getArtifact());
        assertTrue(result.getExceptions().stream().anyMatch(ArtifactFilteredOutException.class::isInstance));
        connector.assertSeenExpected();
    }

    @Test
    void testResolveUntrackedCopyInRejectedRepositoryDirectoryOfSplitLocalRepositoryIsNotUsed()
            throws IOException, ArtifactResolutionException {
        remoteRepositoryFilterSources.put("filter1", Filters.neverAcceptFrom("rejected"));
        session.setConfigProperty(LocalPathPrefixComposerFactorySupport.CONFIG_PROP_SPLIT, "true");
        session.setConfigProperty(LocalPathPrefixComposerFactorySupport.CONFIG_PROP_SPLIT_REMOTE_REPOSITORY, "true");
        EnhancedLocalRepositoryManager splitLrm = new EnhancedLocalRepositoryManager(
                tempDir.resolve("split"),
                new DefaultLocalPathComposer(),
                RepositoryIdHelper::simpleRepositoryKey,
                "_remote.repositories",
                true,
                new TrackingFileManagerSupplier().get(),
                new DefaultLocalPathPrefixComposerFactory(new DefaultRepositoryKeyFunctionFactory())
                        .createComposer(session));
        session.setLocalRepositoryManager(splitLrm);
        RemoteRepository accepted = new RemoteRepository.Builder("accepted", "default", "file:///").build();
        RemoteRepository rejected = new RemoteRepository.Builder("rejected", "default", "file:///").build();
        // a copy that the rejected repository served, without its tracking file
        writeString(splitLrm.getAbsolutePathForRemoteArtifact(artifact, rejected, ""), "rejected");
        connector.setExpectGet(artifact);

        ArtifactRequest request = new ArtifactRequest(artifact, null, "");
        request.addRepository(accepted);
        request.addRepository(rejected);
        ArtifactResult result = resolver.resolveArtifact(session, request);

        assertEquals("accepted", result.getRepository().getId());
        assertEquals(
                splitLrm.getAbsolutePathForRemoteArtifact(artifact, accepted, ""),
                result.getArtifact().getPath());
        connector.assertSeenExpected();
    }

    @Test
    void testResolveLocalTimestampedSnapshotWithFilterIsNormalized() throws IOException, ArtifactResolutionException {
        remoteRepositoryFilterSources.put("filter1", Filters.neverAcceptFrom("other"));
        TestLocalRepositoryManager cachedLrm = cachedFrom("id");
        session.setLocalRepositoryManager(cachedLrm);
        Artifact snapshot = new DefaultArtifact("gid", "aid", "", "ext", "1.0-20260101.120000-1");
        Path timestamped = cachedLrm.getAbsolutePathForLocalArtifact(snapshot);
        writeString(timestamped, "cached");

        ArtifactRequest request = new ArtifactRequest(snapshot, null, "");
        request.addRepository(new RemoteRepository.Builder("id", "default", "file:///").build());
        ArtifactResult result = resolver.resolveArtifact(session, request);

        // snapshots take the regular path, which applies snapshot normalization
        Path normalized = timestamped.resolveSibling(
                timestamped.getFileName().toString().replace(snapshot.getVersion(), snapshot.getBaseVersion()));
        assertEquals(normalized, result.getArtifact().getPath());
        assertTrue(Files.isRegularFile(normalized));
        assertEquals("id", result.getRepository().getId());
        connector.assertSeenExpected();
    }

    @Test
    void testArtifactNotFoundCache() throws Exception {
        RecordingRepositoryConnector connector = new RecordingRepositoryConnector() {
            @Override
            public void get(
                    Collection<? extends ArtifactDownload> artifactDownloads,
                    Collection<? extends MetadataDownload> metadataDownloads) {
                super.get(artifactDownloads, metadataDownloads);
                for (ArtifactDownload download : artifactDownloads) {
                    download.getPath().toFile().delete();
                    ArtifactTransferException exception =
                            new ArtifactNotFoundException(download.getArtifact(), null, "not found");
                    download.setException(exception);
                }
            }
        };

        repositoryConnectorProvider.setConnector(connector);
        resolver = setupArtifactResolver(
                new StubVersionResolver(),
                new DefaultUpdateCheckManager(
                        new TrackingFileManagerSupplier().get(),
                        new DefaultUpdatePolicyAnalyzer(),
                        new DefaultPathProcessor()));

        session.setResolutionErrorPolicy(new SimpleResolutionErrorPolicy(true, false));
        session.setUpdatePolicy(RepositoryPolicy.UPDATE_POLICY_NEVER);

        RemoteRepository remoteRepo = new RemoteRepository.Builder("id", "default", "file:///").build();

        Artifact artifact1 = artifact;
        Artifact artifact2 = artifact.setVersion("ver2");

        ArtifactRequest request1 = new ArtifactRequest(artifact1, Arrays.asList(remoteRepo), "");
        ArtifactRequest request2 = new ArtifactRequest(artifact2, Arrays.asList(remoteRepo), "");

        connector.setExpectGet(artifact1, artifact2);
        try {
            resolver.resolveArtifacts(session, Arrays.asList(request1, request2));
            fail("expected exception");
        } catch (ArtifactResolutionException e) {
            connector.assertSeenExpected();
        }

        writeString(lrm.getAbsolutePathForLocalArtifact(artifact2), "artifact");
        lrm.setArtifactAvailability(artifact2, false);

        DefaultUpdateCheckManagerTest.resetSessionData(session);
        connector.resetActual();
        connector.setExpectGet(new Artifact[0]);
        try {
            resolver.resolveArtifacts(session, Arrays.asList(request1, request2));
            fail("expected exception");
        } catch (ArtifactResolutionException e) {
            connector.assertSeenExpected();
            for (ArtifactResult result : e.getResults()) {
                Exception ex = result.getExceptions().get(0);
                assertInstanceOf(ArtifactNotFoundException.class, ex, ex.toString());
                assertTrue(ex.getMessage().contains("cached"), ex.toString());
            }
        }
    }

    @Test
    void testResolveFromWorkspace() throws IOException, ArtifactResolutionException {
        WorkspaceReader workspace = new WorkspaceReader() {

            public WorkspaceRepository getRepository() {
                return new WorkspaceRepository("default");
            }

            public List<String> findVersions(Artifact artifact) {
                return Arrays.asList(artifact.getVersion());
            }

            public File findArtifact(Artifact artifact) {
                try {
                    return createTempFile(artifact.toString()).toFile();
                } catch (IOException e) {
                    throw new RuntimeException(e.getMessage(), e);
                }
            }
        };
        session.setWorkspaceReader(workspace);

        ArtifactRequest request = new ArtifactRequest(artifact, null, "");
        request.addRepository(new RemoteRepository.Builder("id", "default", "file:///").build());

        ArtifactResult result = resolver.resolveArtifact(session, request);

        assertTrue(result.getExceptions().isEmpty());

        Artifact resolved = result.getArtifact();
        assertNotNull(resolved.getPath());

        assertEquals(
                resolved.toString(), TestFileUtils.readString(resolved.getPath().toFile()));

        resolved = resolved.setPath(null);
        assertEquals(artifact, resolved);

        connector.assertSeenExpected();
    }

    @Test
    void testResolveFromWorkspaceFallbackToRepository() throws ArtifactResolutionException {
        WorkspaceReader workspace = new WorkspaceReader() {

            public WorkspaceRepository getRepository() {
                return new WorkspaceRepository("default");
            }

            public List<String> findVersions(Artifact artifact) {
                return Arrays.asList(artifact.getVersion());
            }

            public File findArtifact(Artifact artifact) {
                return null;
            }
        };
        session.setWorkspaceReader(workspace);

        connector.setExpectGet(artifact);
        repositoryConnectorProvider.setConnector(connector);

        ArtifactRequest request = new ArtifactRequest(artifact, null, "");
        request.addRepository(new RemoteRepository.Builder("id", "default", "file:///").build());

        ArtifactResult result = resolver.resolveArtifact(session, request);

        assertTrue(result.getExceptions().isEmpty(), "exception on resolveArtifact");

        Artifact resolved = result.getArtifact();
        assertNotNull(resolved.getPath());

        resolved = resolved.setPath(null);
        assertEquals(artifact, resolved);

        connector.assertSeenExpected();
    }

    @Test
    void testRepositoryEventsSuccessfulLocal() throws ArtifactResolutionException, IOException {
        RecordingRepositoryListener listener = new RecordingRepositoryListener();
        session.setRepositoryListener(listener);

        Path tmpFile = createTempFile("tmp");
        Map<String, String> properties = new HashMap<>();
        properties.put(ArtifactProperties.LOCAL_PATH, tmpFile.toAbsolutePath().toString());
        artifact = artifact.setProperties(properties);

        ArtifactRequest request = new ArtifactRequest(artifact, null, "");
        resolver.resolveArtifact(session, request);

        List<RepositoryEvent> events = listener.getEvents();
        assertEquals(2, events.size());
        RepositoryEvent event = events.get(0);
        assertEquals(EventType.ARTIFACT_RESOLVING, event.getType());
        assertNull(event.getException());
        assertEquals(artifact, event.getArtifact());

        event = events.get(1);
        assertEquals(EventType.ARTIFACT_RESOLVED, event.getType());
        assertNull(event.getException());
        assertEquals(artifact, event.getArtifact().setPath(null));
    }

    @Test
    void testRepositoryEventsUnsuccessfulLocal() {
        RecordingRepositoryListener listener = new RecordingRepositoryListener();
        session.setRepositoryListener(listener);

        Map<String, String> properties = new HashMap<>();
        properties.put(ArtifactProperties.LOCAL_PATH, "doesnotexist");
        artifact = artifact.setProperties(properties);

        ArtifactRequest request = new ArtifactRequest(artifact, null, "");
        try {
            resolver.resolveArtifact(session, request);
            fail("expected exception");
        } catch (ArtifactResolutionException ignored) {
        }

        List<RepositoryEvent> events = listener.getEvents();
        assertEquals(2, events.size());

        RepositoryEvent event = events.get(0);
        assertEquals(artifact, event.getArtifact());
        assertEquals(EventType.ARTIFACT_RESOLVING, event.getType());

        event = events.get(1);
        assertEquals(artifact, event.getArtifact());
        assertEquals(EventType.ARTIFACT_RESOLVED, event.getType());
        assertNotNull(event.getException());
        assertEquals(1, event.getExceptions().size());
    }

    @Test
    void testRepositoryEventsSuccessfulRemote() throws ArtifactResolutionException {
        RecordingRepositoryListener listener = new RecordingRepositoryListener();
        session.setRepositoryListener(listener);

        ArtifactRequest request = new ArtifactRequest(artifact, null, "");
        request.addRepository(new RemoteRepository.Builder("id", "default", "file:///").build());

        resolver.resolveArtifact(session, request);

        List<RepositoryEvent> events = listener.getEvents();
        assertEquals(4, events.size(), events.toString());
        RepositoryEvent event = events.get(0);
        assertEquals(EventType.ARTIFACT_RESOLVING, event.getType());
        assertNull(event.getException());
        assertEquals(artifact, event.getArtifact());

        event = events.get(1);
        assertEquals(EventType.ARTIFACT_DOWNLOADING, event.getType());
        assertNull(event.getException());
        assertEquals(artifact, event.getArtifact().setPath(null));

        event = events.get(2);
        assertEquals(EventType.ARTIFACT_DOWNLOADED, event.getType());
        assertNull(event.getException());
        assertEquals(artifact, event.getArtifact().setPath(null));

        event = events.get(3);
        assertEquals(EventType.ARTIFACT_RESOLVED, event.getType());
        assertNull(event.getException());
        assertEquals(artifact, event.getArtifact().setPath(null));
    }

    @Test
    void testRepositoryEventsUnsuccessfulRemote() {
        RecordingRepositoryConnector connector = new RecordingRepositoryConnector() {

            @Override
            public void get(
                    Collection<? extends ArtifactDownload> artifactDownloads,
                    Collection<? extends MetadataDownload> metadataDownloads) {
                super.get(artifactDownloads, metadataDownloads);
                ArtifactDownload download = artifactDownloads.iterator().next();
                ArtifactTransferException exception =
                        new ArtifactNotFoundException(download.getArtifact(), null, "not found");
                download.setException(exception);
            }
        };
        repositoryConnectorProvider.setConnector(connector);

        RecordingRepositoryListener listener = new RecordingRepositoryListener();
        session.setRepositoryListener(listener);

        ArtifactRequest request = new ArtifactRequest(artifact, null, "");
        request.addRepository(new RemoteRepository.Builder("id", "default", "file:///").build());

        try {
            resolver.resolveArtifact(session, request);
            fail("expected exception");
        } catch (ArtifactResolutionException ignored) {
        }

        List<RepositoryEvent> events = listener.getEvents();
        assertEquals(4, events.size(), events.toString());

        RepositoryEvent event = events.get(0);
        assertEquals(artifact, event.getArtifact());
        assertEquals(EventType.ARTIFACT_RESOLVING, event.getType());

        event = events.get(1);
        assertEquals(artifact, event.getArtifact());
        assertEquals(EventType.ARTIFACT_DOWNLOADING, event.getType());

        event = events.get(2);
        assertEquals(artifact, event.getArtifact());
        assertEquals(EventType.ARTIFACT_DOWNLOADED, event.getType());
        assertNotNull(event.getException());
        assertEquals(1, event.getExceptions().size());

        event = events.get(3);
        assertEquals(artifact, event.getArtifact());
        assertEquals(EventType.ARTIFACT_RESOLVED, event.getType());
        assertNotNull(event.getException());
        assertEquals(1, event.getExceptions().size());
    }

    @Test
    void testVersionResolverFails() {
        resolver = setupArtifactResolver(
                new VersionResolver() {
                    @Override
                    public VersionResult resolveVersion(RepositorySystemSession session, VersionRequest request)
                            throws VersionResolutionException {
                        throw new VersionResolutionException(new VersionResult(request));
                    }
                },
                new StaticUpdateCheckManager(true));

        ArtifactRequest request = new ArtifactRequest(artifact, null, "");
        try {
            resolver.resolveArtifact(session, request);
            fail("expected exception");
        } catch (ArtifactResolutionException e) {
            connector.assertSeenExpected();
            assertNotNull(e.getResults());
            assertEquals(1, e.getResults().size());

            ArtifactResult result = e.getResults().get(0);

            assertSame(request, result.getRequest());

            assertFalse(result.getExceptions().isEmpty());
            assertInstanceOf(
                    VersionResolutionException.class, result.getExceptions().get(0));

            Artifact resolved = result.getArtifact();
            assertNull(resolved);
        }
    }

    @Test
    void testRepositoryEventsOnVersionResolverFail() {
        resolver = setupArtifactResolver(
                new VersionResolver() {
                    @Override
                    public VersionResult resolveVersion(RepositorySystemSession session, VersionRequest request)
                            throws VersionResolutionException {
                        throw new VersionResolutionException(new VersionResult(request));
                    }
                },
                new StaticUpdateCheckManager(true));

        RecordingRepositoryListener listener = new RecordingRepositoryListener();
        session.setRepositoryListener(listener);

        ArtifactRequest request = new ArtifactRequest(artifact, null, "");
        try {
            resolver.resolveArtifact(session, request);
            fail("expected exception");
        } catch (ArtifactResolutionException ignored) {
        }

        List<RepositoryEvent> events = listener.getEvents();
        assertEquals(2, events.size());

        RepositoryEvent event = events.get(0);
        assertEquals(artifact, event.getArtifact());
        assertEquals(EventType.ARTIFACT_RESOLVING, event.getType());

        event = events.get(1);
        assertEquals(artifact, event.getArtifact());
        assertEquals(EventType.ARTIFACT_RESOLVED, event.getType());
        assertNotNull(event.getException());
        assertEquals(1, event.getExceptions().size());
    }

    @Test
    void testLocalArtifactAvailable() throws ArtifactResolutionException {
        session.setLocalRepositoryManager(new LocalRepositoryManager() {

            public LocalRepository getRepository() {
                return null;
            }

            @Deprecated
            public String getPathForRemoteMetadata(Metadata metadata, RemoteRepository repository, String context) {
                return null;
            }

            @Deprecated
            public String getPathForRemoteArtifact(Artifact artifact, RemoteRepository repository, String context) {
                return null;
            }

            @Deprecated
            public String getPathForLocalMetadata(Metadata metadata) {
                return null;
            }

            @Deprecated
            public String getPathForLocalArtifact(Artifact artifact) {
                return null;
            }

            public LocalArtifactResult find(RepositorySystemSession session, LocalArtifactRequest request) {

                LocalArtifactResult result = new LocalArtifactResult(request);
                result.setAvailable(true);
                try {
                    result.setPath(createTempFile(""));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                return result;
            }

            public void add(RepositorySystemSession session, LocalArtifactRegistration request) {}

            public LocalMetadataResult find(RepositorySystemSession session, LocalMetadataRequest request) {
                LocalMetadataResult result = new LocalMetadataResult(request);
                try {
                    result.setPath(createTempFile(""));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                return result;
            }

            public void add(RepositorySystemSession session, LocalMetadataRegistration request) {}
        });

        ArtifactRequest request = new ArtifactRequest(artifact, null, "");
        request.addRepository(new RemoteRepository.Builder("id", "default", "file:///").build());

        ArtifactResult result = resolver.resolveArtifact(session, request);

        assertTrue(result.getExceptions().isEmpty());

        Artifact resolved = result.getArtifact();
        assertNotNull(resolved.getPath());

        resolved = resolved.setPath(null);
        assertEquals(artifact, resolved);
    }

    @Test
    void testFindInLocalRepositoryWhenVersionWasFoundInLocalRepository() throws ArtifactResolutionException {
        session.setLocalRepositoryManager(new LocalRepositoryManager() {

            public LocalRepository getRepository() {
                return new LocalRepository(lrm.getRepository().getBasePath());
            }

            @Deprecated
            public String getPathForRemoteMetadata(Metadata metadata, RemoteRepository repository, String context) {
                return null;
            }

            @Deprecated
            public String getPathForRemoteArtifact(Artifact artifact, RemoteRepository repository, String context) {
                return null;
            }

            @Deprecated
            public String getPathForLocalMetadata(Metadata metadata) {
                return null;
            }

            @Deprecated
            public String getPathForLocalArtifact(Artifact artifact) {
                return null;
            }

            public LocalArtifactResult find(RepositorySystemSession session, LocalArtifactRequest request) {

                LocalArtifactResult result = new LocalArtifactResult(request);
                result.setAvailable(false);
                try {
                    result.setPath(createTempFile(""));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                return result;
            }

            public void add(RepositorySystemSession session, LocalArtifactRegistration request) {}

            public LocalMetadataResult find(RepositorySystemSession session, LocalMetadataRequest request) {
                return new LocalMetadataResult(request);
            }

            public void add(RepositorySystemSession session, LocalMetadataRegistration request) {}
        });
        ArtifactRequest request = new ArtifactRequest(artifact, null, "");
        request.addRepository(new RemoteRepository.Builder("id", "default", "file:///").build());

        resolver = setupArtifactResolver(
                new VersionResolver() {
                    @Override
                    public VersionResult resolveVersion(RepositorySystemSession session, VersionRequest request) {
                        return new VersionResult(request)
                                .setRepository(new LocalRepository(Paths.get("id")))
                                .setVersion(request.getArtifact().getVersion());
                    }
                },
                new StaticUpdateCheckManager(true));

        ArtifactResult result = resolver.resolveArtifact(session, request);

        assertTrue(result.getExceptions().isEmpty());

        Artifact resolved = result.getArtifact();
        assertNotNull(resolved.getPath());

        resolved = resolved.setPath(null);
        assertEquals(artifact, resolved);
    }

    @Test
    void testFindInLocalRepositoryWhenVersionRangeWasResolvedFromLocalRepository() throws ArtifactResolutionException {
        session.setLocalRepositoryManager(new LocalRepositoryManager() {

            public LocalRepository getRepository() {
                return new LocalRepository(lrm.getRepository().getBasePath());
            }

            @Deprecated
            public String getPathForRemoteMetadata(Metadata metadata, RemoteRepository repository, String context) {
                return null;
            }

            @Deprecated
            public String getPathForRemoteArtifact(Artifact artifact, RemoteRepository repository, String context) {
                return null;
            }

            @Deprecated
            public String getPathForLocalMetadata(Metadata metadata) {
                return null;
            }

            @Deprecated
            public String getPathForLocalArtifact(Artifact artifact) {
                return null;
            }

            public LocalArtifactResult find(RepositorySystemSession session, LocalArtifactRequest request) {

                LocalArtifactResult result = new LocalArtifactResult(request);
                result.setAvailable(false);
                try {
                    result.setPath(createTempFile(""));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                return result;
            }

            public void add(RepositorySystemSession session, LocalArtifactRegistration request) {}

            public LocalMetadataResult find(RepositorySystemSession session, LocalMetadataRequest request) {
                return new LocalMetadataResult(request);
            }

            public void add(RepositorySystemSession session, LocalMetadataRegistration request) {}
        });
        ArtifactRequest request = new ArtifactRequest(artifact, null, "");

        resolver = setupArtifactResolver(
                new VersionResolver() {
                    @Override
                    public VersionResult resolveVersion(RepositorySystemSession session, VersionRequest request) {
                        return new VersionResult(request)
                                .setVersion(request.getArtifact().getVersion());
                    }
                },
                new StaticUpdateCheckManager(true));

        ArtifactResult result = resolver.resolveArtifact(session, request);

        assertTrue(result.getExceptions().isEmpty());

        Artifact resolved = result.getArtifact();
        assertNotNull(resolved.getPath());

        resolved = resolved.setPath(null);
        assertEquals(artifact, resolved);
    }

    @Test
    void testCachedButFilteredOut() throws ArtifactResolutionException {
        remoteRepositoryFilterManager = new RemoteRepositoryFilterManager() {
            @Override
            public RemoteRepositoryFilter getRemoteRepositoryFilter(RepositorySystemSession session) {
                return new RemoteRepositoryFilter() {
                    @Override
                    public Result acceptArtifact(RemoteRepository remoteRepository, Artifact artifact) {
                        return new Result() {
                            @Override
                            public boolean isAccepted() {
                                return false;
                            }

                            @Override
                            public String reasoning() {
                                return "REFUSED";
                            }
                        };
                    }

                    @Override
                    public Result acceptMetadata(RemoteRepository remoteRepository, Metadata metadata) {
                        return new Result() {
                            @Override
                            public boolean isAccepted() {
                                return true;
                            }

                            @Override
                            public String reasoning() {
                                return "OK";
                            }
                        };
                    }
                };
            }
        };
        session.setLocalRepositoryManager(new LocalRepositoryManager() {
            public LocalRepository getRepository() {
                return null;
            }

            @Deprecated
            public String getPathForRemoteMetadata(Metadata metadata, RemoteRepository repository, String context) {
                return null;
            }

            @Deprecated
            public String getPathForRemoteArtifact(Artifact artifact, RemoteRepository repository, String context) {
                return null;
            }

            @Deprecated
            public String getPathForLocalMetadata(Metadata metadata) {
                return null;
            }

            @Deprecated
            public String getPathForLocalArtifact(Artifact artifact) {
                return null;
            }

            public LocalArtifactResult find(RepositorySystemSession session, LocalArtifactRequest request) {
                LocalArtifactResult result = new LocalArtifactResult(request);
                result.setAvailable(false);
                try {
                    result.setPath(createTempFile(""));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                return result;
            }

            public void add(RepositorySystemSession session, LocalArtifactRegistration request) {}

            public LocalMetadataResult find(RepositorySystemSession session, LocalMetadataRequest request) {
                LocalMetadataResult result = new LocalMetadataResult(request);
                try {
                    result.setPath(createTempFile(""));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                return result;
            }

            public void add(RepositorySystemSession session, LocalMetadataRegistration request) {}
        });

        // rebuild resolver with our filter
        resolver = setupArtifactResolver(new StubVersionResolver(), new StaticUpdateCheckManager(false));

        ArtifactRequest request = new ArtifactRequest(artifact, null, "");
        request.addRepository(new RemoteRepository.Builder("id", "default", "file:///").build());

        // resolver should throw
        ArtifactResolutionException ex =
                assertThrows(ArtifactResolutionException.class, () -> resolver.resolveArtifact(session, request));
        // message should contain present=true, available=false, filter message
        assertTrue(ex.getMessage().contains("gid:aid:ext:ver (present, but unavailable): REFUSED"));
    }

    private static SyncContext countingSyncContext(AtomicInteger closeCount) {
        return new SyncContext() {
            @Override
            public void acquire(
                    Collection<? extends Artifact> artifacts,
                    Collection<? extends org.eclipse.aether.metadata.Metadata> metadatas) {}

            @Override
            public void close() {
                closeCount.incrementAndGet();
            }
        };
    }

    private DefaultArtifactResolver setupArtifactResolver(
            SyncContextFactory syncContextFactory, ArtifactResolverPreProcessor preProcessor) {
        return setupArtifactResolver(syncContextFactory, preProcessor, Collections.emptyMap());
    }

    private DefaultArtifactResolver setupArtifactResolver(
            SyncContextFactory syncContextFactory,
            ArtifactResolverPreProcessor preProcessor,
            Map<String, ArtifactResolverPostProcessor> postProcessors) {
        return new DefaultArtifactResolver(
                new PathProcessorSupport(),
                new StubRepositoryEventDispatcher(),
                new StubVersionResolver(),
                new StaticUpdateCheckManager(true),
                repositoryConnectorProvider,
                new StubRemoteRepositoryManager(),
                syncContextFactory,
                new DefaultOfflineController(),
                Collections.singletonMap("extra", preProcessor),
                postProcessors,
                remoteRepositoryFilterManager);
    }

    @Test
    void testExtraRequestsAreLocked() {
        final List<Artifact> sharedLocked = new ArrayList<>();
        final Artifact extra = new DefaultArtifact("gid:aid:jar.asc:ver");
        resolver = setupArtifactResolver(
                (s, shared) -> recordingSyncContext(shared ? sharedLocked : new ArrayList<>()),
                (s, reqs) -> Collections.singletonList(new ArtifactRequest(extra, null, "")));

        // the extra is never returned nor fails resolution: here the caller's artifact fails, as it is not found
        assertThrows(
                ArtifactResolutionException.class,
                () -> resolver.resolveArtifact(session, new ArtifactRequest(artifact, null, "")));

        assertEquals(Arrays.asList(artifact, extra), sharedLocked);
    }

    @Test
    void testExtraRequestsAreNotReturnedNorFail() throws IOException, ArtifactResolutionException {
        Path tmpFile = createTempFile("tmp");
        Map<String, String> properties = new HashMap<>();
        properties.put(ArtifactProperties.LOCAL_PATH, tmpFile.toAbsolutePath().toString());
        ArtifactRequest request = new ArtifactRequest(artifact.setProperties(properties), null, "");
        // a missing extra, and the caller's own request instance (skipped, as already requested by caller)
        resolver = setupArtifactResolver(
                new StubSyncContextFactory(),
                (s, reqs) -> Arrays.asList(
                        new ArtifactRequest(new DefaultArtifact("gid:aid:jar.asc:ver"), null, ""), request));

        List<ArtifactResult> results = resolver.resolveArtifacts(session, Collections.singletonList(request));

        assertEquals(1, results.size());
        assertSame(request, results.get(0).getRequest());
        assertTrue(results.get(0).isResolved());
    }

    @Test
    void testExtraRequestsAreDownloadedOnce() throws ArtifactResolutionException {
        RemoteRepository repo = new RemoteRepository.Builder("id", "default", "file:///").build();
        Artifact extra = new DefaultArtifact("gid:aid:ext.asc:ver");
        // extras: an already requested artifact (by caller), and the same signature twice
        resolver = setupArtifactResolver(
                new StubSyncContextFactory(),
                (s, reqs) -> Arrays.asList(
                        new ArtifactRequest(artifact, Collections.singletonList(repo), ""),
                        new ArtifactRequest(extra, Collections.singletonList(repo), ""),
                        new ArtifactRequest(extra, Collections.singletonList(repo), "")));
        connector.setExpectGet(artifact, extra);

        ArtifactRequest request = new ArtifactRequest(artifact, Collections.singletonList(repo), "");
        List<ArtifactResult> results = resolver.resolveArtifacts(session, Collections.singletonList(request));

        assertEquals(1, results.size());
        assertTrue(results.get(0).isResolved());
        connector.assertSeenExpected();
    }

    private ArtifactRequest resolvableLocalRequest() throws IOException {
        Map<String, String> properties = new HashMap<>();
        properties.put(
                ArtifactProperties.LOCAL_PATH,
                createTempFile("tmp").toAbsolutePath().toString());
        return new ArtifactRequest(artifact.setProperties(properties), null, "");
    }

    @Test
    void testFailedSystemPathExtraDoesNotFail() throws IOException, ArtifactResolutionException {
        ArtifactRequest request = resolvableLocalRequest();
        Map<String, String> properties = new HashMap<>();
        properties.put(ArtifactProperties.LOCAL_PATH, "/non/existent/aid-ver.ext.asc");
        Artifact extra = new DefaultArtifact("gid:aid:ext.asc:ver").setProperties(properties);
        resolver = setupArtifactResolver(
                new StubSyncContextFactory(),
                (s, reqs) -> Collections.singletonList(new ArtifactRequest(extra, null, "")));

        List<ArtifactResult> results = resolver.resolveArtifacts(session, Collections.singletonList(request));

        assertEquals(1, results.size());
        assertTrue(results.get(0).isResolved());
    }

    @Test
    void testPostProcessorsSeeExtras() throws IOException, ArtifactResolutionException {
        ArtifactRequest request = resolvableLocalRequest();
        Artifact extra = new DefaultArtifact("gid:aid:ext.asc:ver");
        List<ArtifactResult> postProcessed = new ArrayList<>();
        resolver = setupArtifactResolver(
                new StubSyncContextFactory(),
                (s, reqs) -> Collections.singletonList(new ArtifactRequest(extra, null, "")),
                Collections.singletonMap("recording", (s, artifactResults) -> postProcessed.addAll(artifactResults)));

        List<ArtifactResult> results = resolver.resolveArtifacts(session, Collections.singletonList(request));

        assertEquals(1, results.size());
        assertEquals(2, postProcessed.size());
        assertSame(results.get(0), postProcessed.get(0));
        assertEquals(extra, postProcessed.get(1).getRequest().getArtifact());
        assertFalse(postProcessed.get(1).isResolved());
    }

    @Test
    void testPreProcessorCannotAlterCallerRequests() {
        resolver = setupArtifactResolver(new StubSyncContextFactory(), (s, reqs) -> {
            reqs.clear();
            return Collections.emptyList();
        });
        List<ArtifactRequest> requests = new ArrayList<>();
        requests.add(new ArtifactRequest(artifact, null, ""));

        assertThrows(UnsupportedOperationException.class, () -> resolver.resolveArtifacts(session, requests));
        assertEquals(1, requests.size());
    }

    private static SyncContext recordingSyncContext(List<Artifact> locked) {
        return new SyncContext() {
            @Override
            public void acquire(
                    Collection<? extends Artifact> artifacts,
                    Collection<? extends org.eclipse.aether.metadata.Metadata> metadatas) {
                if (artifacts != null) {
                    locked.addAll(artifacts);
                }
            }

            @Override
            public void close() {}
        };
    }

    @Test
    void testSyncContextIsClosedExactlyOnce() throws Exception {
        final AtomicInteger sharedCloses = new AtomicInteger(0);
        final AtomicInteger exclusiveCloses = new AtomicInteger(0);
        final SyncContext sharedContext = countingSyncContext(sharedCloses);
        final SyncContext exclusiveContext = countingSyncContext(exclusiveCloses);

        resolver = new DefaultArtifactResolver(
                new PathProcessorSupport(),
                new StubRepositoryEventDispatcher(),
                new StubVersionResolver(),
                new StaticUpdateCheckManager(false),
                repositoryConnectorProvider,
                new StubRemoteRepositoryManager(),
                (s, shared) -> shared ? sharedContext : exclusiveContext,
                new DefaultOfflineController(),
                Collections.emptyMap(),
                Collections.emptyMap(),
                remoteRepositoryFilterManager);

        ArtifactRequest request = new ArtifactRequest(artifact, null, "");

        assertThrows(ArtifactResolutionException.class, () -> resolver.resolveArtifact(session, request));

        // distinct instances for the shared and the exclusive context: each must be closed exactly once
        assertEquals(1, sharedCloses.get(), "Shared SyncContext should be closed exactly once");
        assertEquals(1, exclusiveCloses.get(), "Exclusive SyncContext should be closed exactly once");
    }

    @Test
    void testSharedSyncContextIsClosedWhenExclusiveCannotBeCreated() throws Exception {
        final AtomicInteger sharedCloses = new AtomicInteger(0);
        final SyncContext sharedContext = countingSyncContext(sharedCloses);

        resolver = new DefaultArtifactResolver(
                new PathProcessorSupport(),
                new StubRepositoryEventDispatcher(),
                new StubVersionResolver(),
                new StaticUpdateCheckManager(false),
                repositoryConnectorProvider,
                new StubRemoteRepositoryManager(),
                (s, shared) -> {
                    if (shared) {
                        return sharedContext;
                    }
                    throw new IllegalStateException("no exclusive context");
                },
                new DefaultOfflineController(),
                Collections.emptyMap(),
                Collections.emptyMap(),
                remoteRepositoryFilterManager);

        ArtifactRequest request = new ArtifactRequest(artifact, null, "");

        try {
            resolver.resolveArtifact(session, request);
            fail("Should throw IllegalStateException");
        } catch (IllegalStateException ex) {
            // expected
        }

        assertEquals(
                1, sharedCloses.get(), "Shared SyncContext should be closed when the exclusive one cannot be created");
    }
}
