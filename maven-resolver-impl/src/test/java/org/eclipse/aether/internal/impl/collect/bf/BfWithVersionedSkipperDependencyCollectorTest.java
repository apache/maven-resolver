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
package org.eclipse.aether.internal.impl.collect.bf;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.eclipse.aether.collection.CollectRequest;
import org.eclipse.aether.collection.CollectResult;
import org.eclipse.aether.collection.DependencyCollectionException;
import org.eclipse.aether.graph.Dependency;
import org.eclipse.aether.graph.DependencyNode;
import org.eclipse.aether.graph.Exclusion;
import org.eclipse.aether.util.graph.selector.ExclusionDependencySelector;
import org.eclipse.aether.util.graph.transformer.ClassicConflictResolver;
import org.eclipse.aether.util.graph.transformer.ConfigurableVersionSelector;
import org.eclipse.aether.util.graph.transformer.JavaScopeDeriver;
import org.eclipse.aether.util.graph.transformer.JavaScopeSelector;
import org.eclipse.aether.util.graph.transformer.SimpleOptionalitySelector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * UT for {@link BfDependencyCollector} with the "versioned" skipper.
 */
public class BfWithVersionedSkipperDependencyCollectorTest extends BfWithVersionlessSkipperDependencyCollectorTest {
    @Override
    protected String skipperMode() {
        return BfDependencyCollector.VERSIONED_SKIPPER;
    }

    /**
     * Regression test for <a href="https://github.com/apache/maven/issues/14155">Maven #14155</a>.
     * <pre>
     *   root
     *   ├── connector → grpc-stub:1 → grpc-core:1
     *   └── contract  ├── grpc-stub:2     → grpc-core:2   → grpc-context:2
     *                 ├── grpc-protobuf:2 → grpc-core:2   → grpc-context:2
     *                 └── grpc-netty:2    → grpc-core:[2] → grpc-context:2
     * </pre>
     * Both versions of {@code grpc-core} are at the same depth, and the exact-version requirement {@code [2]} from
     * {@code grpc-netty} makes conflict resolution select {@code grpc-core:2} under {@code grpc-protobuf}. The versionless
     * skipper skipped that node as a version conflict with the earlier {@code grpc-core:1}, so the selected version
     * ended up without dependencies. This is one of the reasons the "versionless" skipper is deprecated, so this test is
     * defined here and does not run with {@link BfWithVersionlessSkipperDependencyCollectorTest}.
     */
    @Test
    void testSelectedVersionDependenciesAreNotSkipped() throws DependencyCollectionException {
        collector = setupCollector(newReader("maven14155/"));
        session.setDependencyGraphTransformer(new ClassicConflictResolver(
                new ConfigurableVersionSelector(),
                new JavaScopeSelector(),
                new SimpleOptionalitySelector(),
                new JavaScopeDeriver()));

        CollectResult result = collector.collectDependencies(
                session,
                new CollectRequest(newDep("maven14155:root:ext:1", "compile"), Collections.singletonList(repository)));

        assertEquals(0, result.getExceptions().size());

        DependencyNode grpcCore = find(result.getRoot(), "grpc-core");
        assertNotNull(grpcCore, "grpc-core must be in the resolved graph");
        assertEquals("2", grpcCore.getArtifact().getVersion());
        assertNotNull(find(grpcCore, "grpc-context"), "dependencies of the selected grpc-core:2 must be collected");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void testSelectedVersionKeepsTransitiveDependenciesInBothOrders(boolean leftFirst)
            throws DependencyCollectionException {
        collector = setupCollector(newReader("gh2432/"));
        session.setDependencySelector(new ExclusionDependencySelector());
        session.setDependencyGraphTransformer(new ClassicConflictResolver(
                new ConfigurableVersionSelector(),
                new JavaScopeSelector(),
                new SimpleOptionalitySelector(),
                new JavaScopeDeriver()));
        Dependency left = newDep("gh2432:left:ext:1", "compile")
                .setExclusions(Collections.singleton(new Exclusion("not", "there", "*", "*")));
        Dependency x = newDep("gh2432:x:ext:1", "compile");
        List<Dependency> dependencies = leftFirst ? Arrays.asList(left, x) : Arrays.asList(x, left);

        CollectResult result = collector.collectDependencies(
                session, new CollectRequest(dependencies, null, Collections.singletonList(repository)));

        assertEquals(0, result.getExceptions().size());
        DependencyNode selectedX = find(result.getRoot(), "x");
        assertNotNull(selectedX, "x must be in the resolved graph");
        assertEquals("1", selectedX.getArtifact().getVersion());
        DependencyNode f = find(selectedX, "f");
        assertNotNull(f, "the selected x:1 must retain f");
        DependencyNode c = find(f, "c");
        assertNotNull(c, "f must retain c");
        assertNotNull(find(c, "d"), "c must retain d regardless of declaration order: " + leftFirst);
    }

    private static DependencyNode find(DependencyNode node, String artifactId) {
        if (node.getArtifact() != null && artifactId.equals(node.getArtifact().getArtifactId())) {
            return node;
        }
        for (DependencyNode child : node.getChildren()) {
            DependencyNode found = find(child, artifactId);
            if (found != null) {
                return found;
            }
        }
        return null;
    }
}
