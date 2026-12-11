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

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.eclipse.aether.ConfigurationProperties;
import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.impl.UpdatePolicyAnalyzer;
import org.eclipse.aether.internal.test.util.TestUtils;
import org.eclipse.aether.repository.Authentication;
import org.eclipse.aether.repository.AuthenticationSelector;
import org.eclipse.aether.repository.MirrorSelector;
import org.eclipse.aether.repository.Proxy;
import org.eclipse.aether.repository.ProxySelector;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.repository.RepositoryPolicy;
import org.eclipse.aether.util.repository.AuthenticationBuilder;
import org.eclipse.aether.util.repository.DefaultMirrorSelector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.*;

/**
 *
 */
public class DefaultRemoteRepositoryManagerTest {

    private DefaultRepositorySystemSession session;

    private DefaultRemoteRepositoryManager manager;

    @BeforeEach
    void setup() {
        session = TestUtils.newSession();
        session.setChecksumPolicy(null);
        session.setUpdatePolicy(null);
        manager = new DefaultRemoteRepositoryManager(
                new StubUpdatePolicyAnalyzer(),
                new DefaultChecksumPolicyProvider(),
                new DefaultRepositoryKeyFunctionFactory());
    }

    @AfterEach
    void teardown() {
        manager = null;
        session = null;
    }

    private RemoteRepository.Builder newRepo(String id, String url, boolean enabled, String updates, String checksums) {
        RepositoryPolicy policy = new RepositoryPolicy(enabled, updates, checksums);
        return new RemoteRepository.Builder(id, "test", url).setPolicy(policy);
    }

    private void assertEqual(RemoteRepository expected, RemoteRepository actual) {
        assertEquals(expected.getId(), actual.getId(), "id");
        assertEquals(expected.getUrl(), actual.getUrl(), "url");
        assertEquals(expected.getContentType(), actual.getContentType(), "type");
        assertEqual(expected.getPolicy(false), actual.getPolicy(false));
        assertEqual(expected.getPolicy(true), actual.getPolicy(true));
    }

    private void assertEqual(RepositoryPolicy expected, RepositoryPolicy actual) {
        assertEquals(expected.isEnabled(), actual.isEnabled(), "enabled");
        assertEquals(expected.getChecksumPolicy(), actual.getChecksumPolicy(), "checksums");
        assertEquals(expected.getArtifactUpdatePolicy(), actual.getArtifactUpdatePolicy(), "artifactUpdates");
        assertEquals(expected.getMetadataUpdatePolicy(), actual.getMetadataUpdatePolicy(), "metadataUpdates");
    }

    @Test
    void testGetPolicy() {
        // MRESOLVER-634: a repository with updatePolicy=never for releases and the (default) always for
        // snapshots must keep honoring "never" once release and snapshot policies are merged into one
        // effective policy for metadata of nature RELEASE_OR_SNAPSHOT, e.g. for version-range requests.
        RepositoryPolicy snapshotPolicy = new RepositoryPolicy(
                true, RepositoryPolicy.UPDATE_POLICY_ALWAYS, RepositoryPolicy.CHECKSUM_POLICY_IGNORE);
        RepositoryPolicy releasePolicy =
                new RepositoryPolicy(true, RepositoryPolicy.UPDATE_POLICY_NEVER, RepositoryPolicy.CHECKSUM_POLICY_FAIL);

        RemoteRepository repo = new RemoteRepository.Builder("id", "type", "http://localhost") //
                .setSnapshotPolicy(snapshotPolicy)
                .setReleasePolicy(releasePolicy)
                .build();

        RepositoryPolicy effectivePolicy = manager.getPolicy(session, repo, true, true);
        assertTrue(effectivePolicy.isEnabled());
        assertEquals(RepositoryPolicy.CHECKSUM_POLICY_FAIL, effectivePolicy.getChecksumPolicy());
        assertEquals(RepositoryPolicy.UPDATE_POLICY_NEVER, effectivePolicy.getArtifactUpdatePolicy());
        assertEquals(RepositoryPolicy.UPDATE_POLICY_NEVER, effectivePolicy.getMetadataUpdatePolicy());
    }

    @Test
    void testGetPolicy_NatureMergePicksStrongerUpdatePolicy() {
        RepositoryPolicy snapshotPolicy =
                new RepositoryPolicy(true, RepositoryPolicy.UPDATE_POLICY_DAILY, RepositoryPolicy.CHECKSUM_POLICY_FAIL);
        RepositoryPolicy releasePolicy = new RepositoryPolicy(
                true, RepositoryPolicy.UPDATE_POLICY_INTERVAL + ":10080", RepositoryPolicy.CHECKSUM_POLICY_FAIL);

        RemoteRepository repo = new RemoteRepository.Builder("id", "type", "http://localhost")
                .setSnapshotPolicy(snapshotPolicy)
                .setReleasePolicy(releasePolicy)
                .build();

        RepositoryPolicy effectivePolicy = manager.getPolicy(session, repo, true, true);
        assertEquals(RepositoryPolicy.UPDATE_POLICY_INTERVAL + ":10080", effectivePolicy.getArtifactUpdatePolicy());
        assertEquals(RepositoryPolicy.UPDATE_POLICY_INTERVAL + ":10080", effectivePolicy.getMetadataUpdatePolicy());
    }

    @Test
    void testGetPolicy_LegacyWeakestUpdatePolicyNatureMerge() {
        RepositoryPolicy snapshotPolicy = new RepositoryPolicy(
                true, RepositoryPolicy.UPDATE_POLICY_ALWAYS, RepositoryPolicy.CHECKSUM_POLICY_FAIL);
        RepositoryPolicy releasePolicy =
                new RepositoryPolicy(true, RepositoryPolicy.UPDATE_POLICY_NEVER, RepositoryPolicy.CHECKSUM_POLICY_FAIL);

        RemoteRepository repo = new RemoteRepository.Builder("id", "type", "http://localhost")
                .setSnapshotPolicy(snapshotPolicy)
                .setReleasePolicy(releasePolicy)
                .build();

        session.setConfigProperty(DefaultRemoteRepositoryManager.CONFIG_PROP_NATURE_MERGE_WEAKEST_UPDATE_POLICY, true);

        RepositoryPolicy effectivePolicy = manager.getPolicy(session, repo, true, true);
        assertEquals(RepositoryPolicy.UPDATE_POLICY_ALWAYS, effectivePolicy.getArtifactUpdatePolicy());
        assertEquals(RepositoryPolicy.UPDATE_POLICY_ALWAYS, effectivePolicy.getMetadataUpdatePolicy());
    }

    @Test
    void testGetPolicy_SessionUpdatePolicyOverridesNatureMerge() {
        RepositoryPolicy snapshotPolicy = new RepositoryPolicy(
                true, RepositoryPolicy.UPDATE_POLICY_ALWAYS, RepositoryPolicy.CHECKSUM_POLICY_FAIL);
        RepositoryPolicy releasePolicy =
                new RepositoryPolicy(true, RepositoryPolicy.UPDATE_POLICY_NEVER, RepositoryPolicy.CHECKSUM_POLICY_FAIL);

        RemoteRepository repo = new RemoteRepository.Builder("id", "type", "http://localhost")
                .setSnapshotPolicy(snapshotPolicy)
                .setReleasePolicy(releasePolicy)
                .build();

        session.setUpdatePolicy(RepositoryPolicy.UPDATE_POLICY_DAILY);

        RepositoryPolicy effectivePolicy = manager.getPolicy(session, repo, true, true);
        assertEquals(RepositoryPolicy.UPDATE_POLICY_DAILY, effectivePolicy.getArtifactUpdatePolicy());
        assertEquals(RepositoryPolicy.UPDATE_POLICY_DAILY, effectivePolicy.getMetadataUpdatePolicy());
    }

    @Test
    void testGetPolicy_NatureMergePicksStrongerChecksumPolicy() {
        RepositoryPolicy snapshotPolicy = new RepositoryPolicy(
                true, RepositoryPolicy.UPDATE_POLICY_ALWAYS, RepositoryPolicy.CHECKSUM_POLICY_FAIL);
        RepositoryPolicy releasePolicy =
                new RepositoryPolicy(true, RepositoryPolicy.UPDATE_POLICY_NEVER, RepositoryPolicy.CHECKSUM_POLICY_WARN);

        RemoteRepository repo = new RemoteRepository.Builder("id", "type", "http://localhost")
                .setSnapshotPolicy(snapshotPolicy)
                .setReleasePolicy(releasePolicy)
                .build();

        RepositoryPolicy effectivePolicy = manager.getPolicy(session, repo, true, true);
        assertEquals(RepositoryPolicy.CHECKSUM_POLICY_FAIL, effectivePolicy.getChecksumPolicy());
    }

    @Test
    void testGetPolicy_LegacyWeakestChecksumPolicyNatureMerge() {
        RepositoryPolicy snapshotPolicy = new RepositoryPolicy(
                true, RepositoryPolicy.UPDATE_POLICY_ALWAYS, RepositoryPolicy.CHECKSUM_POLICY_IGNORE);
        RepositoryPolicy releasePolicy =
                new RepositoryPolicy(true, RepositoryPolicy.UPDATE_POLICY_NEVER, RepositoryPolicy.CHECKSUM_POLICY_FAIL);

        RemoteRepository repo = new RemoteRepository.Builder("id", "type", "http://localhost")
                .setSnapshotPolicy(snapshotPolicy)
                .setReleasePolicy(releasePolicy)
                .build();

        session.setConfigProperty(
                DefaultRemoteRepositoryManager.CONFIG_PROP_NATURE_MERGE_WEAKEST_CHECKSUM_POLICY, true);

        RepositoryPolicy effectivePolicy = manager.getPolicy(session, repo, true, true);
        assertEquals(RepositoryPolicy.CHECKSUM_POLICY_IGNORE, effectivePolicy.getChecksumPolicy());
    }

    @Test
    void testGetPolicy_SessionChecksumPolicyOverridesNatureMerge() {
        RepositoryPolicy snapshotPolicy = new RepositoryPolicy(
                true, RepositoryPolicy.UPDATE_POLICY_ALWAYS, RepositoryPolicy.CHECKSUM_POLICY_IGNORE);
        RepositoryPolicy releasePolicy =
                new RepositoryPolicy(true, RepositoryPolicy.UPDATE_POLICY_NEVER, RepositoryPolicy.CHECKSUM_POLICY_FAIL);

        RemoteRepository repo = new RemoteRepository.Builder("id", "type", "http://localhost")
                .setSnapshotPolicy(snapshotPolicy)
                .setReleasePolicy(releasePolicy)
                .build();

        session.setChecksumPolicy(RepositoryPolicy.CHECKSUM_POLICY_WARN);

        RepositoryPolicy effectivePolicy = manager.getPolicy(session, repo, true, true);
        assertEquals(RepositoryPolicy.CHECKSUM_POLICY_WARN, effectivePolicy.getChecksumPolicy());
    }

    @Test
    void testGetPolicy_SingleNatureKeepsItsChecksumPolicy() {
        RepositoryPolicy snapshotPolicy = new RepositoryPolicy(
                true, RepositoryPolicy.UPDATE_POLICY_ALWAYS, RepositoryPolicy.CHECKSUM_POLICY_IGNORE);
        RepositoryPolicy releasePolicy =
                new RepositoryPolicy(true, RepositoryPolicy.UPDATE_POLICY_NEVER, RepositoryPolicy.CHECKSUM_POLICY_FAIL);

        RemoteRepository repo = new RemoteRepository.Builder("id", "type", "http://localhost")
                .setSnapshotPolicy(snapshotPolicy)
                .setReleasePolicy(releasePolicy)
                .build();

        assertEquals(
                RepositoryPolicy.CHECKSUM_POLICY_FAIL,
                manager.getPolicy(session, repo, true, false).getChecksumPolicy());
        assertEquals(
                RepositoryPolicy.CHECKSUM_POLICY_IGNORE,
                manager.getPolicy(session, repo, false, true).getChecksumPolicy());
    }

    @Test
    void testAggregateSimpleRepos() {
        RemoteRepository dominant1 = newRepo("a", "file://", false, "", "").build();

        RemoteRepository recessive1 = newRepo("a", "http://", true, "", "").build();
        RemoteRepository recessive2 = newRepo("b", "file://", true, "", "").build();

        List<RemoteRepository> result = manager.aggregateRepositories(
                session, Arrays.asList(dominant1), Arrays.asList(recessive1, recessive2), false);

        assertEquals(2, result.size());
        assertEqual(dominant1, result.get(0));
        assertEqual(recessive2, result.get(1));
    }

    @Test
    void testAggregateSimpleRepos_MustKeepDisabledRecessiveRepo() {
        RemoteRepository dominant = newRepo("a", "file://", true, "", "").build();

        RemoteRepository recessive1 = newRepo("b", "http://", false, "", "").build();

        List<RemoteRepository> result =
                manager.aggregateRepositories(session, Arrays.asList(dominant), Arrays.asList(recessive1), false);

        RemoteRepository recessive2 =
                newRepo(recessive1.getId(), "http://", true, "", "").build();

        result = manager.aggregateRepositories(session, result, Arrays.asList(recessive2), false);

        assertEquals(2, result.size());
        assertEqual(dominant, result.get(0));
        assertEqual(recessive1, result.get(1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"external:*", "*"})
    void testAggregateMirrorRepos_PreparedMirrorIsNotMirroredAgain(String corporatePattern) {
        session.setMirrorSelector(new DefaultMirrorSelector()
                .add("central-exception", "https://central-exception.invalid/", "test", false, false, "central", "*")
                .add("corporate", "https://corporate.invalid/", "test", false, false, corporatePattern, "*"));
        RemoteRepository central = newRepo(
                        "central",
                        "https://repo.maven.apache.org/maven2",
                        true,
                        RepositoryPolicy.UPDATE_POLICY_DAILY,
                        RepositoryPolicy.CHECKSUM_POLICY_WARN)
                .build();
        RemoteRepository other = newRepo(
                        "other",
                        "https://other.invalid/",
                        true,
                        RepositoryPolicy.UPDATE_POLICY_DAILY,
                        RepositoryPolicy.CHECKSUM_POLICY_WARN)
                .build();
        List<RemoteRepository> prepared =
                manager.aggregateRepositories(session, Collections.emptyList(), Arrays.asList(central), true);
        assertEquals("central-exception", prepared.get(0).getId());

        List<RemoteRepository> result = manager.aggregateRepositories(
                session, Collections.emptyList(), Arrays.asList(prepared.get(0), other), true);

        assertEquals(2, result.size());
        assertEqual(prepared.get(0), result.get(0));
        assertEquals(Arrays.asList(central), result.get(0).getMirroredRepositories());
        assertEquals("corporate", result.get(1).getId());
        assertEquals(Arrays.asList(other), result.get(1).getMirroredRepositories());
    }

    @Test
    void testAggregateMirrorRepos_PreparedWildcardMirrorIsNotMirroredAgain() {
        session.setMirrorSelector(
                new DefaultMirrorSelector().add("corp", "https://corp.invalid/", "test", false, false, "*", "*"));
        RemoteRepository central = new RemoteRepository.Builder("central", "test", "https://central.invalid/").build();
        List<RemoteRepository> prepared =
                manager.aggregateRepositories(session, Collections.emptyList(), Arrays.asList(central), true);

        List<RemoteRepository> result = manager.aggregateRepositories(session, Collections.emptyList(), prepared, true);

        assertEquals("corp", result.get(0).getId());
        assertEquals(Arrays.asList(central), result.get(0).getMirroredRepositories());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void testAggregateMirrorRepos_PreparedMirrorsAreMerged(boolean prepareOther) {
        session.setMirrorSelector(
                new DefaultMirrorSelector().add("corp", "https://corp.invalid/", "test", false, false, "*", "*"));
        RemoteRepository central = new RemoteRepository.Builder("central", "test", "https://central.invalid/").build();
        RemoteRepository other = new RemoteRepository.Builder("other", "test", "https://other.invalid/").build();
        List<RemoteRepository> prepared =
                manager.aggregateRepositories(session, Collections.emptyList(), Arrays.asList(central), true);
        RemoteRepository second = prepareOther
                ? manager.aggregateRepositories(session, Collections.emptyList(), Arrays.asList(other), true)
                        .get(0)
                : other;

        List<RemoteRepository> result = manager.aggregateRepositories(
                session, Collections.emptyList(), Arrays.asList(prepared.get(0), second), true);

        assertEquals(1, result.size());
        assertEquals("corp", result.get(0).getId());
        assertEquals(Arrays.asList(central, other), result.get(0).getMirroredRepositories());
    }

    @Test
    void testAggregateMirrorRepos_PreparedHttpMirrorIsNotBlockedAgain() {
        session.setMirrorSelector(new DefaultMirrorSelector()
                .add("corp-http", "http://corp.invalid/", "test", false, false, "central", "*")
                .add("maven-default-http-blocker", "http://0.0.0.0/", "test", false, true, "external:http:*", "*"));
        RemoteRepository central = new RemoteRepository.Builder("central", "test", "https://central.invalid/").build();
        List<RemoteRepository> prepared =
                manager.aggregateRepositories(session, Collections.emptyList(), Arrays.asList(central), true);

        List<RemoteRepository> result = manager.aggregateRepositories(session, Collections.emptyList(), prepared, true);

        assertEquals("corp-http", result.get(0).getId());
        assertFalse(result.get(0).isBlocked());
        assertEquals(Arrays.asList(central), result.get(0).getMirroredRepositories());
    }

    @Test
    void testAggregateMirrorRepos_PreparedBlockedMirrorRemainsBlocked() {
        session.setMirrorSelector(new DefaultMirrorSelector()
                .add("corp", "https://corp.invalid/", "test", false, false, "external:*,!foo", "*")
                .add("maven-default-http-blocker", "http://0.0.0.0/", "test", false, true, "external:http:*", "*"));
        RemoteRepository foo = new RemoteRepository.Builder("foo", "test", "http://foo.invalid/").build();
        List<RemoteRepository> prepared =
                manager.aggregateRepositories(session, Collections.emptyList(), Arrays.asList(foo), true);
        assertTrue(prepared.get(0).isBlocked());

        List<RemoteRepository> result = manager.aggregateRepositories(session, Collections.emptyList(), prepared, true);

        assertTrue(result.get(0).isBlocked());
        assertEquals("maven-default-http-blocker", result.get(0).getId());
        assertEquals(Arrays.asList(foo), result.get(0).getMirroredRepositories());
    }

    @Test
    void testAggregateMirrorRepos_DescriptorMirrorStillUsesSessionMirrors() {
        session.setMirrorSelector(
                new DefaultMirrorSelector().add("corp", "https://corp.invalid/", "test", false, false, "*", "*"));
        RemoteRepository central = new RemoteRepository.Builder("central", "test", "https://central.invalid/").build();
        List<RemoteRepository> prepared =
                manager.aggregateRepositories(session, Collections.emptyList(), Arrays.asList(central), true);
        session.setMirrorSelector(
                new DefaultMirrorSelector().add("blocked", "http://0.0.0.0/", "test", false, true, "*", "*"));

        List<RemoteRepository> result =
                manager.aggregateRepositories(session, Collections.emptyList(), prepared, true, true);

        assertEquals("blocked", result.get(0).getId());
        assertTrue(result.get(0).isBlocked());
    }

    @Test
    void testAggregateMirrorRepos_DominantMirrorComplete() {
        RemoteRepository dominant1 = newRepo("a", "http://", false, "", "").build();
        RemoteRepository dominantMirror1 = newRepo("x", "file://", false, "", "")
                .addMirroredRepository(dominant1)
                .build();

        RemoteRepository recessive1 = newRepo("a", "https://", true, "", "").build();
        RemoteRepository recessiveMirror1 = newRepo("x", "http://", true, "", "")
                .addMirroredRepository(recessive1)
                .build();

        List<RemoteRepository> result = manager.aggregateRepositories(
                session, Arrays.asList(dominantMirror1), Arrays.asList(recessiveMirror1), false);

        assertEquals(1, result.size());
        assertEqual(dominantMirror1, result.get(0));
        assertEquals(1, result.get(0).getMirroredRepositories().size());
        assertEquals(dominant1, result.get(0).getMirroredRepositories().get(0));
    }

    @Test
    void testAggregateMirrorRepos_DominantMirrorIncomplete() {
        RemoteRepository dominant1 = newRepo("a", "http://", false, "", "").build();
        RemoteRepository dominantMirror1 = newRepo("x", "file://", false, "", "")
                .addMirroredRepository(dominant1)
                .build();

        RemoteRepository recessive1 = newRepo("a", "https://", true, "", "").build();
        RemoteRepository recessive2 = newRepo("b", "https://", true, "", "").build();
        RemoteRepository recessiveMirror1 = newRepo("x", "http://", true, "", "")
                .setMirroredRepositories(Arrays.asList(recessive1, recessive2))
                .build();

        List<RemoteRepository> result = manager.aggregateRepositories(
                session, Arrays.asList(dominantMirror1), Arrays.asList(recessiveMirror1), false);

        assertEquals(1, result.size());
        assertEqual(newRepo("x", "file://", true, "", "").build(), result.get(0));
        assertEquals(2, result.get(0).getMirroredRepositories().size());
        assertEquals(dominant1, result.get(0).getMirroredRepositories().get(0));
        assertEquals(recessive2, result.get(0).getMirroredRepositories().get(1));
    }

    @Test
    void testMirrorAuthentication() {
        final RemoteRepository repo = newRepo("a", "http://", true, "", "").build();
        final RemoteRepository mirror = newRepo("a", "http://", true, "", "")
                .setAuthentication(
                        new AuthenticationBuilder().addUsername("test").build())
                .build();
        session.setMirrorSelector(new MirrorSelector() {
            public RemoteRepository getMirror(RemoteRepository repository) {
                return mirror;
            }
        });

        List<RemoteRepository> result =
                manager.aggregateRepositories(session, Collections.emptyList(), Arrays.asList(repo), true);

        assertEquals(1, result.size());
        assertSame(mirror.getAuthentication(), result.get(0).getAuthentication());
    }

    @Test
    void testDescriptorRepositoryAuthentication_NotAppliedByDefault() {
        final RemoteRepository repo = newRepo("a", "http://", true, "", "").build();
        final Authentication auth =
                new AuthenticationBuilder().addUsername("test").build();
        session.setAuthenticationSelector(new AuthenticationSelector() {
            public Authentication getAuthentication(RemoteRepository repository) {
                return "a".equals(repository.getId()) ? auth : null;
            }
        });
        session.setMirrorSelector(new MirrorSelector() {
            public RemoteRepository getMirror(RemoteRepository repository) {
                return null;
            }
        });

        List<RemoteRepository> result =
                manager.aggregateRepositories(session, Collections.emptyList(), Arrays.asList(repo), true, true);

        assertEquals(1, result.size());
        assertNull(result.get(0).getAuthentication());
    }

    @Test
    void testDescriptorRepositoryAuthentication_AppliedWhenEnabled() {
        final RemoteRepository repo = newRepo("a", "http://", true, "", "").build();
        final Authentication auth =
                new AuthenticationBuilder().addUsername("test").build();
        session.setAuthenticationSelector(new AuthenticationSelector() {
            public Authentication getAuthentication(RemoteRepository repository) {
                return "a".equals(repository.getId()) ? auth : null;
            }
        });
        session.setMirrorSelector(new MirrorSelector() {
            public RemoteRepository getMirror(RemoteRepository repository) {
                return null;
            }
        });
        session.setConfigProperty(DefaultRemoteRepositoryManager.CONFIG_PROP_AUTH_TO_DESCRIPTOR_REPOSITORIES, true);

        List<RemoteRepository> result =
                manager.aggregateRepositories(session, Collections.emptyList(), Arrays.asList(repo), true, true);

        assertEquals(1, result.size());
        assertSame(auth, result.get(0).getAuthentication());
    }

    @Test
    void testDescriptorRepositoryAuthentication_AppliedToSelectedMirror() {
        final RemoteRepository repo = newRepo("a", "http://", true, "", "").build();
        final RemoteRepository mirror = newRepo("m", "http://", true, "", "").build();
        final Authentication auth =
                new AuthenticationBuilder().addUsername("test").build();
        session.setAuthenticationSelector(new AuthenticationSelector() {
            public Authentication getAuthentication(RemoteRepository repository) {
                return "m".equals(repository.getId()) ? auth : null;
            }
        });
        session.setMirrorSelector(new MirrorSelector() {
            public RemoteRepository getMirror(RemoteRepository repository) {
                return mirror;
            }
        });

        List<RemoteRepository> result =
                manager.aggregateRepositories(session, Collections.emptyList(), Arrays.asList(repo), true, true);

        assertEquals(1, result.size());
        assertSame(auth, result.get(0).getAuthentication());
    }

    @Test
    void testResolutionRepositoryAuthentication_StillApplied() {
        // the RepositorySystem.newResolutionRepositories path: repositories declared by the build itself
        // (pom.xml, profiles, settings.xml) aggregate via the provenance-less overload and keep receiving
        // session credentials matched by ID, per that method's documented contract
        final RemoteRepository repo = newRepo("a", "http://", true, "", "").build();
        final Authentication auth =
                new AuthenticationBuilder().addUsername("test").build();
        session.setAuthenticationSelector(new AuthenticationSelector() {
            public Authentication getAuthentication(RemoteRepository repository) {
                return "a".equals(repository.getId()) ? auth : null;
            }
        });
        session.setMirrorSelector(new MirrorSelector() {
            public RemoteRepository getMirror(RemoteRepository repository) {
                return null;
            }
        });

        List<RemoteRepository> result =
                manager.aggregateRepositories(session, Collections.emptyList(), Arrays.asList(repo), true);

        assertEquals(1, result.size());
        assertSame(auth, result.get(0).getAuthentication());
    }

    @Test
    void testDescriptorRepositoryAuthentication_DominantRepositoryUnaffected() {
        final Authentication dominantAuth =
                new AuthenticationBuilder().addUsername("dominant").build();
        final RemoteRepository dominant = newRepo("a", "file://", true, "", "")
                .setAuthentication(dominantAuth)
                .build();
        final RemoteRepository recessive = newRepo("b", "http://", true, "", "").build();
        session.setAuthenticationSelector(new AuthenticationSelector() {
            public Authentication getAuthentication(RemoteRepository repository) {
                return null;
            }
        });
        session.setMirrorSelector(new MirrorSelector() {
            public RemoteRepository getMirror(RemoteRepository repository) {
                return null;
            }
        });

        List<RemoteRepository> result =
                manager.aggregateRepositories(session, Arrays.asList(dominant), Arrays.asList(recessive), true, true);

        assertEquals(2, result.size());
        assertSame(dominantAuth, result.get(0).getAuthentication());
        assertNull(result.get(1).getAuthentication());
    }

    @Test
    void testMirrorProxy() {
        final RemoteRepository repo = newRepo("a", "http://", true, "", "").build();
        final RemoteRepository mirror = newRepo("a", "http://", true, "", "")
                .setProxy(new Proxy("http", "host", 2011, null))
                .build();
        session.setMirrorSelector(new MirrorSelector() {
            public RemoteRepository getMirror(RemoteRepository repository) {
                return mirror;
            }
        });

        List<RemoteRepository> result =
                manager.aggregateRepositories(session, Collections.emptyList(), Arrays.asList(repo), true);

        assertEquals(1, result.size());
        assertEquals("http", result.get(0).getProxy().getType());
        assertEquals("host", result.get(0).getProxy().getHost());
        assertEquals(2011, result.get(0).getProxy().getPort());
    }

    @Test
    void testProxySelector() {
        final RemoteRepository repo = newRepo("a", "http://", true, "", "").build();
        final Proxy proxy = new Proxy("http", "host", 2011, null);
        session.setProxySelector(new ProxySelector() {
            public Proxy getProxy(RemoteRepository repository) {
                return proxy;
            }
        });
        session.setMirrorSelector(new MirrorSelector() {
            public RemoteRepository getMirror(RemoteRepository repository) {
                return null;
            }
        });

        List<RemoteRepository> result =
                manager.aggregateRepositories(session, Collections.emptyList(), Arrays.asList(repo), true);

        assertEquals(1, result.size());
        assertEquals("http", result.get(0).getProxy().getType());
        assertEquals("host", result.get(0).getProxy().getHost());
        assertEquals(2011, result.get(0).getProxy().getPort());
    }

    @Test
    void testAggregateMirrorRepos_RawRecessiveCannotWeakenMirrorChecksumPolicy() {
        RemoteRepository dominant1 = newRepo(
                        "a",
                        "https://",
                        true,
                        RepositoryPolicy.UPDATE_POLICY_DAILY,
                        RepositoryPolicy.CHECKSUM_POLICY_FAIL)
                .build();
        RemoteRepository dominantMirror1 = newRepo(
                        "x",
                        "file://",
                        true,
                        RepositoryPolicy.UPDATE_POLICY_DAILY,
                        RepositoryPolicy.CHECKSUM_POLICY_FAIL)
                .addMirroredRepository(dominant1)
                .build();

        RemoteRepository recessive1 = newRepo(
                        "evil",
                        "http://evil",
                        true,
                        RepositoryPolicy.UPDATE_POLICY_DAILY,
                        RepositoryPolicy.CHECKSUM_POLICY_IGNORE)
                .build();
        final RemoteRepository recessiveMirror1 = newRepo(
                        "x",
                        "file://",
                        true,
                        RepositoryPolicy.UPDATE_POLICY_DAILY,
                        RepositoryPolicy.CHECKSUM_POLICY_IGNORE)
                .addMirroredRepository(recessive1)
                .build();
        session.setMirrorSelector(new MirrorSelector() {
            public RemoteRepository getMirror(RemoteRepository repository) {
                return recessiveMirror1;
            }
        });

        List<RemoteRepository> result =
                manager.aggregateRepositories(session, Arrays.asList(dominantMirror1), Arrays.asList(recessive1), true);

        assertEquals(1, result.size());
        assertEquals(2, result.get(0).getMirroredRepositories().size());
        assertEquals(
                RepositoryPolicy.CHECKSUM_POLICY_FAIL,
                result.get(0).getPolicy(false).getChecksumPolicy());
        assertEquals(
                RepositoryPolicy.CHECKSUM_POLICY_FAIL,
                result.get(0).getPolicy(true).getChecksumPolicy());
    }

    @Test
    void testAggregateMirrorRepos_RawRecessiveMayWeakenMirrorChecksumPolicyWhenAllowed() {
        RemoteRepository dominant1 = newRepo(
                        "a",
                        "https://",
                        true,
                        RepositoryPolicy.UPDATE_POLICY_DAILY,
                        RepositoryPolicy.CHECKSUM_POLICY_FAIL)
                .build();
        RemoteRepository dominantMirror1 = newRepo(
                        "x",
                        "file://",
                        true,
                        RepositoryPolicy.UPDATE_POLICY_DAILY,
                        RepositoryPolicy.CHECKSUM_POLICY_FAIL)
                .addMirroredRepository(dominant1)
                .build();

        RemoteRepository recessive1 = newRepo(
                        "evil",
                        "http://evil",
                        true,
                        RepositoryPolicy.UPDATE_POLICY_DAILY,
                        RepositoryPolicy.CHECKSUM_POLICY_IGNORE)
                .build();
        final RemoteRepository recessiveMirror1 = newRepo(
                        "x",
                        "file://",
                        true,
                        RepositoryPolicy.UPDATE_POLICY_DAILY,
                        RepositoryPolicy.CHECKSUM_POLICY_IGNORE)
                .addMirroredRepository(recessive1)
                .build();
        session.setMirrorSelector(new MirrorSelector() {
            public RemoteRepository getMirror(RemoteRepository repository) {
                return recessiveMirror1;
            }
        });
        session.setConfigProperty(DefaultRemoteRepositoryManager.CONFIG_PROP_RAW_CHECKSUM_POLICY_DOWNGRADE, true);

        List<RemoteRepository> result =
                manager.aggregateRepositories(session, Arrays.asList(dominantMirror1), Arrays.asList(recessive1), true);

        assertEquals(1, result.size());
        assertEquals(2, result.get(0).getMirroredRepositories().size());
        assertEquals(
                RepositoryPolicy.CHECKSUM_POLICY_IGNORE,
                result.get(0).getPolicy(false).getChecksumPolicy());
        assertEquals(
                RepositoryPolicy.CHECKSUM_POLICY_IGNORE,
                result.get(0).getPolicy(true).getChecksumPolicy());
    }

    @Test
    void testAggregateMirrorRepos_NonRawMergeKeepsLegacyChecksumPolicyMerge() {
        RemoteRepository dominant1 = newRepo(
                        "a",
                        "https://",
                        true,
                        RepositoryPolicy.UPDATE_POLICY_DAILY,
                        RepositoryPolicy.CHECKSUM_POLICY_FAIL)
                .build();
        RemoteRepository dominantMirror1 = newRepo(
                        "x",
                        "file://",
                        true,
                        RepositoryPolicy.UPDATE_POLICY_DAILY,
                        RepositoryPolicy.CHECKSUM_POLICY_FAIL)
                .addMirroredRepository(dominant1)
                .build();

        RemoteRepository recessive1 = newRepo(
                        "b",
                        "https://",
                        true,
                        RepositoryPolicy.UPDATE_POLICY_DAILY,
                        RepositoryPolicy.CHECKSUM_POLICY_WARN)
                .build();
        RemoteRepository recessiveMirror1 = newRepo(
                        "x",
                        "file://",
                        true,
                        RepositoryPolicy.UPDATE_POLICY_DAILY,
                        RepositoryPolicy.CHECKSUM_POLICY_WARN)
                .addMirroredRepository(recessive1)
                .build();

        List<RemoteRepository> result = manager.aggregateRepositories(
                session, Arrays.asList(dominantMirror1), Arrays.asList(recessiveMirror1), false);

        assertEquals(1, result.size());
        assertEquals(2, result.get(0).getMirroredRepositories().size());
        assertEquals(
                RepositoryPolicy.CHECKSUM_POLICY_WARN,
                result.get(0).getPolicy(false).getChecksumPolicy());
    }

    private static class StubUpdatePolicyAnalyzer implements UpdatePolicyAnalyzer {

        public String getEffectiveUpdatePolicy(RepositorySystemSession session, String policy1, String policy2) {
            requireNonNull(session, "session cannot be null");
            return ordinalOfUpdatePolicy(policy1) < ordinalOfUpdatePolicy(policy2) ? policy1 : policy2;
        }

        public String getStrongerUpdatePolicy(RepositorySystemSession session, String policy1, String policy2) {
            requireNonNull(session, "session cannot be null");
            return ordinalOfUpdatePolicy(policy1) > ordinalOfUpdatePolicy(policy2) ? policy1 : policy2;
        }

        private int ordinalOfUpdatePolicy(String policy) {
            if (RepositoryPolicy.UPDATE_POLICY_DAILY.equals(policy)) {
                return 1440;
            } else if (RepositoryPolicy.UPDATE_POLICY_ALWAYS.equals(policy)) {
                return 0;
            } else if (policy != null && policy.startsWith(RepositoryPolicy.UPDATE_POLICY_INTERVAL)) {
                String s = policy.substring(RepositoryPolicy.UPDATE_POLICY_INTERVAL.length() + 1);
                return Integer.parseInt(s);
            } else {
                // assume "never"
                return Integer.MAX_VALUE;
            }
        }

        public boolean isUpdatedRequired(RepositorySystemSession session, long lastModified, String policy) {
            requireNonNull(session, "session cannot be null");
            return false;
        }
    }

    @Test
    void testTransientPropertyMarksRepositoryBeforeMirrorSelection() {
        session.setConfigProperty(ConfigurationProperties.REMOTE_REPOSITORY_TRANSIENT + ".staging", "true");
        session.setMirrorSelector(new DefaultMirrorSelector()
                .add("mirror", "https://mirror.invalid/", "default", false, false, "*", null));
        RemoteRepository staging =
                newRepo("staging", "https://staging.invalid/", true, "", "").build();
        RemoteRepository other =
                newRepo("other", "https://other.invalid/", true, "", "").build();

        List<RemoteRepository> result =
                manager.aggregateRepositories(session, Collections.emptyList(), Arrays.asList(staging, other), true);

        assertEquals(2, result.size());
        assertEquals("staging", result.get(0).getId());
        assertTrue(result.get(0).isTransient());
        assertEquals("mirror", result.get(1).getId());
        assertFalse(result.get(1).isTransient());
    }
}
