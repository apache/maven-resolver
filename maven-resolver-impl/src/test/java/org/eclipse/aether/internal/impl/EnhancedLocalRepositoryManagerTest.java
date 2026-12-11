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
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.internal.test.util.TestFileUtils;
import org.eclipse.aether.internal.test.util.TestUtils;
import org.eclipse.aether.metadata.DefaultMetadata;
import org.eclipse.aether.metadata.Metadata;
import org.eclipse.aether.metadata.Metadata.Nature;
import org.eclipse.aether.repository.LocalArtifactRegistration;
import org.eclipse.aether.repository.LocalArtifactRequest;
import org.eclipse.aether.repository.LocalArtifactResult;
import org.eclipse.aether.repository.LocalMetadataRequest;
import org.eclipse.aether.repository.LocalMetadataResult;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.util.SessionIdUtils;
import org.eclipse.aether.util.StringDigestUtil;
import org.eclipse.aether.util.repository.RepositoryIdHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

public class EnhancedLocalRepositoryManagerTest {

    protected Artifact artifact;

    private Artifact snapshot;

    @TempDir
    protected File basedir;

    @TempDir
    private Path tempDir;

    protected EnhancedLocalRepositoryManager manager;

    private File artifactFile;

    protected RemoteRepository repository;

    protected final String testContext = "project/compile";

    protected TrackingFileManager trackingFileManager;

    protected DefaultRepositorySystemSession session;

    private Metadata metadata;

    private Metadata noVerMetadata;

    private File createTempFile(String contents) throws IOException {
        Path file = Files.createTempFile(tempDir, "tmpfile-", ".data");
        Files.write(file, contents.getBytes(StandardCharsets.UTF_8));
        return file.toFile();
    }

    @BeforeEach
    void setup(@TempDir File dir) throws Exception {
        String url = dir.toURI().toURL().toString();
        repository = new RemoteRepository.Builder("enhanced-remote-repo", "default", url)
                .setRepositoryManager(true)
                .build();

        artifact = new DefaultArtifact(
                "gid", "aid", "", "jar", "1-test", Collections.emptyMap(), createTempFile("artifact"));

        snapshot = new DefaultArtifact(
                "gid", "aid", "", "jar", "1.0-20120710.231549-9", Collections.emptyMap(), createTempFile("artifact"));

        metadata = new DefaultMetadata(
                "gid",
                "aid",
                "1-test",
                "maven-metadata.xml",
                Nature.RELEASE,
                createTempFile("metadata").toPath());

        noVerMetadata = new DefaultMetadata(
                "gid",
                "aid",
                null,
                "maven-metadata.xml",
                Nature.RELEASE,
                createTempFile("metadata").toPath());

        session = TestUtils.newSession();
        trackingFileManager = new TrackingFileManagerSupplier().get();
        manager = getManager();

        artifactFile = manager.getAbsolutePathForLocalArtifact(artifact).toFile();
    }

    protected EnhancedLocalRepositoryManager getManager() throws IOException {
        return new EnhancedLocalRepositoryManager(
                basedir.toPath(),
                new DefaultLocalPathComposer(),
                RepositoryIdHelper::simpleRepositoryKey,
                "_remote.repositories",
                true,
                trackingFileManager,
                new DefaultLocalPathPrefixComposerFactory(new DefaultRepositoryKeyFunctionFactory())
                        .createComposer(session),
                SessionIdUtils.sessionId(session));
    }

    @AfterEach
    void tearDown() throws Exception {
        TestFileUtils.deleteFile(basedir);
        TestFileUtils.deleteFile(new File(new URI(repository.getUrl())));

        session = null;
        manager = null;
        repository = null;
        artifact = null;
    }

    protected long addLocalArtifact(Artifact artifact) throws IOException {
        manager.add(session, new LocalArtifactRegistration(artifact));
        Path path = manager.getAbsolutePathForLocalArtifact(artifact);

        return copy(artifact, path);
    }

    protected long addRemoteArtifact(Artifact artifact) throws IOException {
        Collection<String> contexts = Arrays.asList(testContext);
        manager.add(session, new LocalArtifactRegistration(artifact, repository, contexts));
        Path path = manager.getAbsolutePathForRemoteArtifact(artifact, repository, testContext);
        return copy(artifact, path);
    }

    private long copy(Metadata metadata, Path target) throws IOException {
        if (metadata.getPath() == null) {
            return -1L;
        }
        return TestFileUtils.copyFile(metadata.getPath().toFile(), target.toFile());
    }

    private long copy(Artifact artifact, Path target) throws IOException {
        if (artifact.getPath() == null) {
            return -1L;
        }
        return TestFileUtils.copyFile(artifact.getPath().toFile(), target.toFile());
    }

    // asserts on the composed relative path, which only the deprecated getPathFor* methods expose
    @SuppressWarnings("deprecation")
    @Test
    void testGetPathForLocalArtifact() {
        Artifact artifact = new DefaultArtifact("g.i.d:a.i.d:1.0-SNAPSHOT");
        assertEquals("1.0-SNAPSHOT", artifact.getBaseVersion());
        assertEquals("g/i/d/a.i.d/1.0-SNAPSHOT/a.i.d-1.0-SNAPSHOT.jar", manager.getPathForLocalArtifact(artifact));

        artifact = new DefaultArtifact("g.i.d:a.i.d:1.0-20110329.221805-4");
        assertEquals("1.0-SNAPSHOT", artifact.getBaseVersion());
        assertEquals("g/i/d/a.i.d/1.0-SNAPSHOT/a.i.d-1.0-SNAPSHOT.jar", manager.getPathForLocalArtifact(artifact));
    }

    // asserts on the composed relative path, which only the deprecated getPathFor* methods expose
    @SuppressWarnings("deprecation")
    @Test
    void testGetPathForRemoteArtifact() {
        RemoteRepository remoteRepo = new RemoteRepository.Builder("repo", "default", "ram:/void").build();

        Artifact artifact = new DefaultArtifact("g.i.d:a.i.d:1.0-SNAPSHOT");
        assertEquals("1.0-SNAPSHOT", artifact.getBaseVersion());
        assertEquals(
                "g/i/d/a.i.d/1.0-SNAPSHOT/a.i.d-1.0-SNAPSHOT.jar",
                manager.getPathForRemoteArtifact(artifact, remoteRepo, ""));

        artifact = new DefaultArtifact("g.i.d:a.i.d:1.0-20110329.221805-4");
        assertEquals("1.0-SNAPSHOT", artifact.getBaseVersion());
        assertEquals(
                "g/i/d/a.i.d/1.0-SNAPSHOT/a.i.d-1.0-20110329.221805-4.jar",
                manager.getPathForRemoteArtifact(artifact, remoteRepo, ""));
    }

    // asserts on the composed relative path, which only the deprecated getPathFor* methods expose
    @SuppressWarnings("deprecation")
    @Test
    void testTransientRepositoryPathsAreSessionPrivateAndOutermost() {
        RemoteRepository plain = new RemoteRepository.Builder("staging", "default", "ram:/void").build();
        RemoteRepository trans =
                new RemoteRepository.Builder(plain).setTransient(true).build();
        String prefix = ".transient/" + SessionIdUtils.sessionId(session) + "/staging/";

        Artifact artifact = new DefaultArtifact("g.i.d:a.i.d:1.0");
        assertEquals(
                prefix + manager.getPathForRemoteArtifact(artifact, plain, ""),
                manager.getPathForRemoteArtifact(artifact, trans, ""));
        assertEquals(
                prefix + manager.getPathForRemoteMetadata(metadata, plain, testContext),
                manager.getPathForRemoteMetadata(metadata, trans, testContext));
    }

    @Test
    void testTransientArtifactIsVisibleOnlyToItsRepository() throws Exception {
        RemoteRepository staging1 = new RemoteRepository.Builder("staging1", "default", "ram:/void1")
                .setTransient(true)
                .build();
        RemoteRepository staging2 = new RemoteRepository.Builder("staging2", "default", "ram:/void2")
                .setTransient(true)
                .build();
        Collection<String> contexts = Collections.singletonList(testContext);
        manager.add(session, new LocalArtifactRegistration(artifact, staging1, contexts));
        Path path = manager.getAbsolutePathForRemoteArtifact(artifact, staging1, testContext);
        copy(artifact, path);

        assertTrue(path.startsWith(basedir.toPath().resolve(".transient")));
        assertNotEquals(path, manager.getAbsolutePathForRemoteArtifact(artifact, staging2, testContext));
        assertTrue(manager.find(session, new LocalArtifactRequest(artifact, Arrays.asList(staging1), testContext))
                .isAvailable());
        assertFalse(manager.find(session, new LocalArtifactRequest(artifact, Arrays.asList(staging2), testContext))
                .isAvailable());
        assertFalse(manager.find(session, new LocalArtifactRequest(artifact, Arrays.asList(repository), testContext))
                .isAvailable());
    }

    @Test
    void testFindLocalArtifact() throws Exception {
        addLocalArtifact(artifact);

        LocalArtifactRequest request = new LocalArtifactRequest(artifact, null, null);
        LocalArtifactResult result = manager.find(session, request);
        assertTrue(result.isAvailable());
        assertNull(result.getRepository());

        snapshot = snapshot.setVersion(snapshot.getBaseVersion());
        addLocalArtifact(snapshot);

        request = new LocalArtifactRequest(snapshot, null, null);
        result = manager.find(session, request);
        assertTrue(result.isAvailable());
        assertNull(result.getRepository());
    }

    @Test
    void testFindRemoteArtifact() throws Exception {
        addRemoteArtifact(artifact);

        LocalArtifactRequest request = new LocalArtifactRequest(artifact, Arrays.asList(repository), testContext);
        LocalArtifactResult result = manager.find(session, request);
        assertTrue(result.isAvailable());
        assertEquals(repository, result.getRepository());

        addRemoteArtifact(snapshot);

        request = new LocalArtifactRequest(snapshot, Arrays.asList(repository), testContext);
        result = manager.find(session, request);
        assertTrue(result.isAvailable());
        assertEquals(repository, result.getRepository());
    }

    @Test
    void testDoNotFindDifferentContext() throws Exception {
        addRemoteArtifact(artifact);

        LocalArtifactRequest request = new LocalArtifactRequest(artifact, Arrays.asList(repository), "different");
        LocalArtifactResult result = manager.find(session, request);
        assertFalse(result.isAvailable());
    }

    @Test
    void testDoNotFindNullFile() throws Exception {
        artifact = artifact.setPath(null);
        addLocalArtifact(artifact);

        LocalArtifactRequest request = new LocalArtifactRequest(artifact, Arrays.asList(repository), testContext);
        LocalArtifactResult result = manager.find(session, request);
        assertFalse(result.isAvailable());
    }

    @Test
    void testDoNotFindDeletedFile() throws Exception {
        addLocalArtifact(artifact);
        assertTrue(artifactFile.delete(), "could not delete artifact file");

        LocalArtifactRequest request = new LocalArtifactRequest(artifact, Arrays.asList(repository), testContext);
        LocalArtifactResult result = manager.find(session, request);
        assertFalse(result.isAvailable());
    }

    /**
     * Simulates a case-aliasing filesystem (the macOS and Windows defaults) on any filesystem by creating a
     * symbolic link whose name differs from the on-disk file only by case, and returns the aliased artifact.
     */
    protected Artifact createCaseAliasedArtifact() throws Exception {
        addLocalArtifact(artifact);

        Artifact aliased = new DefaultArtifact("gid", "aid", "", "JAR", "1-test");
        Path aliasPath = manager.getAbsolutePathForLocalArtifact(aliased);
        Path realPath = manager.getAbsolutePathForLocalArtifact(artifact);
        try {
            Files.createSymbolicLink(aliasPath, realPath.getFileName());
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "filesystem does not support symbolic links");
        }
        return aliased;
    }

    @Test
    void testFindDoesNotAcceptFileWhoseRealPathSpellingDiffers() throws Exception {
        Artifact aliased = createCaseAliasedArtifact();

        // the aliased file is present-but-untracked for the requested coordinates: it must not be accepted,
        // otherwise case-colliding coordinates poison distinct GAVs on case-insensitive filesystems
        LocalArtifactRequest request = new LocalArtifactRequest(aliased, null, null);
        LocalArtifactResult result = manager.find(session, request);
        assertFalse(result.isAvailable());
    }

    @Test
    void testFindAcceptsAliasedFileWhenRealPathVerificationDisabled() throws Exception {
        session.setConfigProperty(EnhancedLocalRepositoryManagerFactory.CONFIG_PROP_VERIFY_REAL_PATH, false);
        Artifact aliased = createCaseAliasedArtifact();

        LocalArtifactRequest request = new LocalArtifactRequest(aliased, null, null);
        LocalArtifactResult result = manager.find(session, request);
        assertTrue(result.isAvailable());
    }

    @Test
    void testFindUntrackedFile() throws Exception {
        copy(artifact, manager.getAbsolutePathForLocalArtifact(artifact));

        LocalArtifactRequest request = new LocalArtifactRequest(artifact, Arrays.asList(repository), testContext);
        LocalArtifactResult result = manager.find(session, request);
        assertTrue(result.isAvailable());
    }

    private long addMetadata(Metadata metadata, RemoteRepository repo) throws IOException {
        Path path;
        if (repo == null) {
            path = manager.getAbsolutePathForLocalMetadata(metadata);
        } else {
            path = manager.getAbsolutePathForRemoteMetadata(metadata, repo, testContext);
        }
        System.err.println(path);

        return copy(metadata, path);
    }

    @Test
    void testFindLocalMetadata() throws Exception {
        addMetadata(metadata, null);

        LocalMetadataRequest request = new LocalMetadataRequest(metadata, null, testContext);
        LocalMetadataResult result = manager.find(session, request);

        assertNotNull(result.getPath());
    }

    @Test
    void testFindLocalMetadataNoVersion() throws Exception {
        addMetadata(noVerMetadata, null);

        LocalMetadataRequest request = new LocalMetadataRequest(noVerMetadata, null, testContext);
        LocalMetadataResult result = manager.find(session, request);

        assertNotNull(result.getPath());
    }

    @Test
    void testDoNotFindRemoteMetadataDifferentContext() throws Exception {
        addMetadata(noVerMetadata, repository);
        addMetadata(metadata, repository);

        LocalMetadataRequest request = new LocalMetadataRequest(noVerMetadata, repository, "different");
        LocalMetadataResult result = manager.find(session, request);
        assertNull(result.getPath());

        request = new LocalMetadataRequest(metadata, repository, "different");
        result = manager.find(session, request);
        assertNull(result.getPath());
    }

    @Test
    void testFindArtifactUsesTimestampedVersion() throws Exception {
        Artifact artifact = new DefaultArtifact("g.i.d:a.i.d:1.0-SNAPSHOT");
        File file = manager.getAbsolutePathForLocalArtifact(artifact).toFile();
        Files.createDirectories(file.toPath().getParent());
        Files.write(file.toPath(), "test".getBytes(StandardCharsets.UTF_8));
        addLocalArtifact(artifact);

        artifact = artifact.setVersion("1.0-20110329.221805-4");
        LocalArtifactRequest request = new LocalArtifactRequest();
        request.setArtifact(artifact);
        LocalArtifactResult result = manager.find(session, request);
        assertNull(result.getPath(), result.toString());
        assertFalse(result.isAvailable(), result.toString());
    }

    @Test
    void testStaleUntrackedCacheDoesNotOverrideExternallyRecordedOrigin() throws Exception {
        // Artifact file exists but is untracked: find() accepts it (simple local repo inter-op) and
        // caches the "untracked" state of the shared tracking file.
        copy(artifact, manager.getAbsolutePathForLocalArtifact(artifact));
        LocalArtifactRequest request = new LocalArtifactRequest(artifact, Arrays.asList(repository), testContext);
        assertTrue(manager.find(session, request).isAvailable());

        // Another process (bypassing this manager and hence its cache) records that the artifact
        // actually originates from a repository that is NOT among the request repositories.
        File artifactFile = manager.getAbsolutePathForLocalArtifact(artifact).toFile();
        File trackingFile = new File(artifactFile.getParentFile(), "_remote.repositories");
        trackingFileManager.update(
                trackingFile.toPath(), Collections.singletonMap(artifactFile.getName() + ">not-a-request-repo", ""));

        // The trust-increasing untracked branch must not rely on the stale cached state: the fresh
        // on-disk state says "downloaded from a foreign repository", so the artifact is rejected.
        LocalArtifactResult result = manager.find(session, request);
        assertFalse(result.isAvailable());
    }

    @Test
    void testFreshReadPicksUpExternallyRecordedRequestRepository() throws Exception {
        copy(artifact, manager.getAbsolutePathForLocalArtifact(artifact));
        LocalArtifactRequest request = new LocalArtifactRequest(artifact, Arrays.asList(repository), testContext);
        assertTrue(manager.find(session, request).isAvailable());

        // Another process records the artifact as downloaded from the request repository: the fresh
        // re-read must pick that up and report the origin repository.
        File artifactFile = manager.getAbsolutePathForLocalArtifact(artifact).toFile();
        File trackingFile = new File(artifactFile.getParentFile(), "_remote.repositories");
        trackingFileManager.update(
                trackingFile.toPath(),
                Collections.singletonMap(
                        artifactFile.getName() + ">" + RepositoryIdHelper.simpleRepositoryKey(repository, testContext),
                        ""));

        LocalArtifactResult result = manager.find(session, request);
        assertTrue(result.isAvailable());
        assertEquals(repository, result.getRepository());
    }

    /**
     * Manager wired like production defaults: path composition on the (unchanged) system-wide key function,
     * tracking entries on the URL-qualified {@code nid_hurl} function.
     */
    private EnhancedLocalRepositoryManager newUrlQualifiedTrackingManager() throws IOException {
        return new EnhancedLocalRepositoryManager(
                basedir.toPath(),
                new DefaultLocalPathComposer(),
                RepositoryIdHelper.getRepositoryKeyFunction("nid_hurl"),
                "_remote.repositories",
                true,
                trackingFileManager,
                new DefaultLocalPathPrefixComposerFactory(new DefaultRepositoryKeyFunctionFactory())
                        .createComposer(session),
                SessionIdUtils.sessionId(session));
    }

    @Test
    void testUrlQualifiedTrackingSameIdDifferentUrlAcceptedViaFallback() throws Exception {
        manager = newUrlQualifiedTrackingManager();
        addRemoteArtifact(artifact);

        // the repository the artifact really came from still satisfies the lookup
        LocalArtifactRequest request = new LocalArtifactRequest(artifact, Arrays.asList(repository), testContext);
        LocalArtifactResult result = manager.find(session, request);
        assertTrue(result.isAvailable());
        assertEquals(repository, result.getRepository());

        // a repository sharing the same id but pointing at a different URL is accepted via the
        // prefix-based fallback: the tracking file contains "artifact>central-<sha1-A>=" and the
        // request repository produces "central-<sha1-B>"; the fallback matches on the shared
        // repo ID prefix "central-" and accepts the locally cached artifact, avoiding a forced
        // re-download that would fail for fake/file-based repository URLs (the IT pattern)
        // Note: this may happen ONLY if local repository is shared with 3.9/Resolver 1.9
        RemoteRepository sameIdDifferentUrl =
                new RemoteRepository.Builder(repository.getId(), "default", "https://other.example/repo").build();
        request = new LocalArtifactRequest(artifact, Arrays.asList(sameIdDifferentUrl), testContext);
        result = manager.find(session, request);
        assertTrue(result.isAvailable());
        assertEquals(sameIdDifferentUrl, result.getRepository());
    }

    @Test
    void testUrlQualifiedTrackingAcceptsSameIdDifferentUrlEntries() throws Exception {
        manager = newUrlQualifiedTrackingManager();

        // Simulate the IT scenario: artifact was downloaded from real Central
        // and tracked with nid_hurl key "central-<sha1(realCentralUrl)>="
        addRemoteArtifact(artifact);

        // Now resolve with "central" pointing at file:target/null (IT override)
        RemoteRepository itCentral =
                new RemoteRepository.Builder(repository.getId(), "default", "file:target/null").build();
        LocalArtifactRequest request = new LocalArtifactRequest(artifact, Arrays.asList(itCentral), testContext);
        LocalArtifactResult result = manager.find(session, request);

        // The prefix-based fallback matches: "central-<sha1-real>" starts with "central-",
        // so the artifact is accepted even though the URL hash differs
        // Note: this may happen ONLY if local repository is shared with 3.9/Resolver 1.9
        assertTrue(result.isAvailable());
        assertEquals(itCentral, result.getRepository());
    }

    @Test
    void testUrlQualifiedTrackingRejectsLegacyIdOnlyEntriesFromDifferentRepo() throws Exception {
        manager = newUrlQualifiedTrackingManager();

        // artifact file present, tracked under a legacy ID-only key for a DIFFERENT repository
        copy(artifact, manager.getAbsolutePathForLocalArtifact(artifact));
        File file = manager.getAbsolutePathForLocalArtifact(artifact).toFile();
        trackingFileManager.update(
                new File(file.getParentFile(), "_remote.repositories").toPath(),
                Collections.singletonMap(file.getName() + ">some-other-repo", ""));

        // even with legacy fallback, an entry for a different repository id must not be accepted:
        // the artifact is tracked (not untracked) and none of the keys match — unavailable
        LocalArtifactRequest request =
                new LocalArtifactRequest(artifact, Collections.singletonList(repository), testContext);
        assertFalse(manager.find(session, request).isAvailable());
    }

    @Test
    void testUrlQualifiedTrackingRejectsEntriesOfRepoIdSharingPrefix() throws Exception {
        manager = newUrlQualifiedTrackingManager();
        // plain (non repository manager) repository: its legacy key is the bare id
        RemoteRepository central = new RemoteRepository.Builder("central", "default", "https://repo.example/").build();

        // artifact tracked only for repositories whose id merely starts with "central-"
        copy(artifact, manager.getAbsolutePathForLocalArtifact(artifact));
        File file = manager.getAbsolutePathForLocalArtifact(artifact).toFile();
        Map<String, String> entries = new HashMap<>();
        entries.put(file.getName() + ">central-snapshots", "");
        entries.put(file.getName() + ">central-snapshots-" + StringDigestUtil.sha1("x"), "");
        trackingFileManager.update(new File(file.getParentFile(), "_remote.repositories").toPath(), entries);

        LocalArtifactRequest request =
                new LocalArtifactRequest(artifact, Collections.singletonList(central), testContext);
        assertFalse(manager.find(session, request).isAvailable());
    }

    @Test
    void testAddRemoteWithoutContextsIsTracked() throws Exception {
        copy(artifact, manager.getAbsolutePathForRemoteArtifact(artifact, repository, testContext));
        manager.add(session, new LocalArtifactRegistration(artifact, repository, null));

        // tracked for "repository" only: must not be accepted as locally installed for an unrelated repository
        RemoteRepository other = new RemoteRepository.Builder("other", "default", "https://other.example/").build();
        LocalArtifactRequest request = new LocalArtifactRequest(artifact, Collections.singletonList(other), null);
        assertFalse(manager.find(session, request).isAvailable());

        request = new LocalArtifactRequest(artifact, Collections.singletonList(repository), null);
        assertTrue(manager.find(session, request).isAvailable());
    }
}
