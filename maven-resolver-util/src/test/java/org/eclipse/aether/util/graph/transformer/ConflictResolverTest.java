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
package org.eclipse.aether.util.graph.transformer;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.eclipse.aether.RepositoryException;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.graph.DefaultDependencyNode;
import org.eclipse.aether.graph.Dependency;
import org.eclipse.aether.graph.DependencyNode;
import org.eclipse.aether.graph.DependencyVisitor;
import org.eclipse.aether.internal.test.util.DependencyGraphParser;
import org.eclipse.aether.internal.test.util.TestVersion;
import org.eclipse.aether.internal.test.util.TestVersionConstraint;
import org.eclipse.aether.util.graph.visitor.DependencyGraphDumper;
import org.eclipse.aether.util.graph.visitor.TreeDependencyVisitor;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.*;

public final class ConflictResolverTest extends AbstractConflictResolverTest {
    private static Stream<Arguments> conflictResolverSource() {
        return Stream.of(
                Arguments.of(new ClassicConflictResolver(
                        new ConfigurableVersionSelector(),
                        new JavaScopeSelector(),
                        new SimpleOptionalitySelector(),
                        new JavaScopeDeriver())),
                Arguments.of(new PathConflictResolver(
                        new ConfigurableVersionSelector(),
                        new JavaScopeSelector(),
                        new SimpleOptionalitySelector(),
                        new JavaScopeDeriver())));
    }

    @Override
    protected DependencyGraphParser newParser() {
        // is unused!!!
        return new DependencyGraphParser("transformer/conflict-resolver/");
    }

    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void noTransformationRequired(ConflictResolver conflictResolver) throws RepositoryException {
        // Foo -> Bar
        DependencyNode fooNode = makeDependencyNode("group-id", "foo", "1.0");
        DependencyNode barNode = makeDependencyNode("group-id", "bar", "1.0");
        fooNode.setChildren(mutableList(barNode));

        DependencyNode transformedNode = transform(conflictResolver, fooNode);

        assertSame(fooNode, transformedNode);
        assertEquals(1, transformedNode.getChildren().size());
        assertSame(barNode, transformedNode.getChildren().get(0));
    }

    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void versionClash(ConflictResolver conflictResolver) throws RepositoryException {
        // Foo -> Bar -> Baz 2.0
        //  |---> Baz 1.0
        DependencyNode fooNode = makeDependencyNode("some-group", "foo", "1.0");
        DependencyNode barNode = makeDependencyNode("some-group", "bar", "1.0");
        DependencyNode baz1Node = makeDependencyNode("some-group", "baz", "1.0");
        DependencyNode baz2Node = makeDependencyNode("some-group", "baz", "2.0");
        fooNode.setChildren(mutableList(barNode, baz1Node));
        barNode.setChildren(mutableList(baz2Node));

        DependencyNode transformedNode = transform(conflictResolver, fooNode);

        assertSame(fooNode, transformedNode);
        assertEquals(2, fooNode.getChildren().size());
        assertSame(barNode, fooNode.getChildren().get(0));
        assertTrue(barNode.getChildren().isEmpty());
        assertSame(baz1Node, fooNode.getChildren().get(1));
    }

    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void versionClashForkedStandardVerbose(ConflictResolver conflictResolver) throws RepositoryException {
        // root -> impl1 -> api:1
        //  |----> impl2 -> api:2
        DependencyNode root = makeDependencyNode("some-group", "root", "1.0");
        DependencyNode impl1 = makeDependencyNode("some-group", "impl1", "1.0");
        DependencyNode impl2 = makeDependencyNode("some-group", "impl2", "1.0");
        DependencyNode api1 = makeDependencyNode("some-group", "api", "1.1");
        DependencyNode api2 = makeDependencyNode("some-group", "api", "1.0");

        root.setChildren(mutableList(impl1, impl2));
        impl1.setChildren(mutableList(api1));
        impl2.setChildren(mutableList(api2));

        DependencyNode transformedNode = versionRangeClash(conflictResolver, root, ConflictResolver.Verbosity.STANDARD);

        assertSame(root, transformedNode);
        assertEquals(2, root.getChildren().size());
        assertSame(impl1, root.getChildren().get(0));
        assertSame(impl2, root.getChildren().get(1));
        assertEquals(1, impl1.getChildren().size());
        assertSame(api1, impl1.getChildren().get(0));
        assertEquals(1, impl2.getChildren().size());
        assertConflictedButSameAsOriginal(api2, impl2.getChildren().get(0));
    }

    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void versionRangeClashAscOrder(ConflictResolver conflictResolver) throws RepositoryException {
        //  A -> B -> C[1..2]
        //  \--> C[1..2]
        DependencyNode a = makeDependencyNode("some-group", "a", "1.0");
        DependencyNode b = makeDependencyNode("some-group", "b", "1.0");
        DependencyNode c1 = makeDependencyNode("some-group", "c", "1.0");
        DependencyNode c2 = makeDependencyNode("some-group", "c", "2.0");
        a.setChildren(mutableList(b, c1, c2));
        b.setChildren(mutableList(c1, c2));

        DependencyNode ta = versionRangeClash(conflictResolver, a, ConflictResolver.Verbosity.NONE);

        assertSame(a, ta);
        assertEquals(2, a.getChildren().size());
        assertSame(b, a.getChildren().get(0));
        assertSame(c2, a.getChildren().get(1));
        assertEquals(0, b.getChildren().size());
    }

    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void versionRangeClashAscOrderStandardVerbose(ConflictResolver conflictResolver) throws RepositoryException {
        //  A -> B -> C[1..2]
        //  \--> C[1..2]
        DependencyNode a = makeDependencyNode("some-group", "a", "1.0");
        DependencyNode b = makeDependencyNode("some-group", "b", "1.0");
        DependencyNode c1 = makeDependencyNode("some-group", "c", "1.0");
        DependencyNode c2 = makeDependencyNode("some-group", "c", "2.0");
        a.setChildren(mutableList(b, c1, c2));
        b.setChildren(mutableList(c1, c2));

        DependencyNode ta = versionRangeClash(conflictResolver, a, ConflictResolver.Verbosity.STANDARD);

        assertSame(a, ta);
        assertEquals(2, a.getChildren().size());
        assertSame(b, a.getChildren().get(0));
        assertSame(c2, a.getChildren().get(1));
        assertEquals(1, b.getChildren().size());
        assertConflictedButSameAsOriginal(c2, b.getChildren().get(0));
    }

    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void versionRangeClashAscOrderFullVerbose(ConflictResolver conflictResolver) throws RepositoryException {
        //  A -> B -> C[1..2]
        //  \--> C[1..2]
        DependencyNode a = makeDependencyNode("some-group", "a", "1.0");
        DependencyNode b = makeDependencyNode("some-group", "b", "1.0");
        DependencyNode c1 = makeDependencyNode("some-group", "c", "1.0");
        DependencyNode c2 = makeDependencyNode("some-group", "c", "2.0");
        a.setChildren(mutableList(b, c1, c2));
        b.setChildren(mutableList(c1, c2));

        DependencyNode ta = versionRangeClash(conflictResolver, a, ConflictResolver.Verbosity.FULL);

        assertSame(a, ta);
        assertEquals(3, a.getChildren().size());
        assertSame(b, a.getChildren().get(0));
        assertConflictedButSameAsOriginal(c1, a.getChildren().get(1));
        assertSame(c2, a.getChildren().get(2));
        assertEquals(2, b.getChildren().size());
        assertConflictedButSameAsOriginal(c1, b.getChildren().get(0));
        assertConflictedButSameAsOriginal(c2, b.getChildren().get(1));
    }

    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void versionRangeClashDescOrder(ConflictResolver conflictResolver) throws RepositoryException {
        //  A -> B -> C[1..2]
        //  \--> C[1..2]
        DependencyNode a = makeDependencyNode("some-group", "a", "1.0");
        DependencyNode b = makeDependencyNode("some-group", "b", "1.0");
        DependencyNode c1 = makeDependencyNode("some-group", "c", "1.0");
        DependencyNode c2 = makeDependencyNode("some-group", "c", "2.0");
        a.setChildren(mutableList(b, c2, c1));
        b.setChildren(mutableList(c2, c1));

        DependencyNode ta = versionRangeClash(conflictResolver, a, ConflictResolver.Verbosity.NONE);

        assertSame(a, ta);
        assertEquals(2, a.getChildren().size());
        assertSame(b, a.getChildren().get(0));
        assertSame(c2, a.getChildren().get(1));
        assertEquals(0, b.getChildren().size());
    }

    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void versionRangeClashDescOrderStandardVerbose(ConflictResolver conflictResolver) throws RepositoryException {
        //  A -> B -> C[1..2]
        //  \--> C[1..2]
        DependencyNode a = makeDependencyNode("some-group", "a", "1.0");
        DependencyNode b = makeDependencyNode("some-group", "b", "1.0");
        DependencyNode c1 = makeDependencyNode("some-group", "c", "1.0");
        DependencyNode c2 = makeDependencyNode("some-group", "c", "2.0");
        a.setChildren(mutableList(b, c2, c1));
        b.setChildren(mutableList(c2, c1));

        DependencyNode ta = versionRangeClash(conflictResolver, a, ConflictResolver.Verbosity.STANDARD);

        assertSame(a, ta);
        assertEquals(2, a.getChildren().size());
        assertSame(b, a.getChildren().get(0));
        assertSame(c2, a.getChildren().get(1));
        assertEquals(1, b.getChildren().size());
        assertConflictedButSameAsOriginal(c2, b.getChildren().get(0));
    }

    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void versionRangeClashDescOrderFullVerbose(ConflictResolver conflictResolver) throws RepositoryException {
        //  A -> B -> C[1..2]
        //  \--> C[1..2]
        DependencyNode a = makeDependencyNode("some-group", "a", "1.0");
        DependencyNode b = makeDependencyNode("some-group", "b", "1.0");
        DependencyNode c1 = makeDependencyNode("some-group", "c", "1.0");
        DependencyNode c2 = makeDependencyNode("some-group", "c", "2.0");
        a.setChildren(mutableList(b, c2, c1));
        b.setChildren(mutableList(c2, c1));

        DependencyNode ta = versionRangeClash(conflictResolver, a, ConflictResolver.Verbosity.FULL);

        assertSame(a, ta);
        assertEquals(3, a.getChildren().size());
        assertSame(b, a.getChildren().get(0));
        assertSame(c2, a.getChildren().get(1));
        assertConflictedButSameAsOriginal(c1, a.getChildren().get(2));
        assertEquals(2, b.getChildren().size());
        assertConflictedButSameAsOriginal(c2, b.getChildren().get(0));
        assertConflictedButSameAsOriginal(c1, b.getChildren().get(1));
    }

    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void versionRangeClashMixedOrder(ConflictResolver conflictResolver) throws RepositoryException {
        //  A -> B -> C[1..2]
        //  \--> C[1..2]
        DependencyNode a = makeDependencyNode("some-group", "a", "1.0");
        DependencyNode b = makeDependencyNode("some-group", "b", "1.0");
        DependencyNode c1 = makeDependencyNode("some-group", "c", "1.0");
        DependencyNode c2 = makeDependencyNode("some-group", "c", "2.0");
        a.setChildren(mutableList(b, c2, c1));
        b.setChildren(mutableList(c1, c2));

        DependencyNode ta = versionRangeClash(conflictResolver, a, ConflictResolver.Verbosity.NONE);

        assertSame(a, ta);
        assertEquals(2, a.getChildren().size());
        assertSame(b, a.getChildren().get(0));
        assertSame(c2, a.getChildren().get(1));
        assertEquals(0, b.getChildren().size());
    }

    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void versionRangeClashMixedOrderStandardVerbose(ConflictResolver conflictResolver) throws RepositoryException {
        //  A -> B -> C[1..2]
        //  \--> C[1..2]
        DependencyNode a = makeDependencyNode("some-group", "a", "1.0");
        DependencyNode b = makeDependencyNode("some-group", "b", "1.0");
        DependencyNode c1 = makeDependencyNode("some-group", "c", "1.0");
        DependencyNode c2 = makeDependencyNode("some-group", "c", "2.0");
        a.setChildren(mutableList(b, c2, c1));
        b.setChildren(mutableList(c1, c2));

        DependencyNode ta = versionRangeClash(conflictResolver, a, ConflictResolver.Verbosity.STANDARD);

        assertSame(a, ta);
        assertEquals(2, a.getChildren().size());
        assertSame(b, a.getChildren().get(0));
        assertSame(c2, a.getChildren().get(1));
        assertEquals(1, b.getChildren().size());
        assertConflictedButSameAsOriginal(c2, b.getChildren().get(0));
    }

    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void versionRangeClashMixedOrderStandardVerboseLeavesOne(ConflictResolver conflictResolver)
            throws RepositoryException {
        // This is a bit different then others, is related to MRESOLVER-357 and makes sure that
        // ConflictResolver fulfils the promise of "leaving 1 loser"
        //
        //  A -> B -> C[1..2]
        //  |    \ -> D1
        //  |--> C[1..2]
        //  \--> D2
        DependencyNode a = makeDependencyNode("some-group", "a", "1.0");
        DependencyNode b = makeDependencyNode("some-group", "b", "1.0");
        DependencyNode c1 = makeDependencyNode("some-group", "c", "1.0");
        DependencyNode c2 = makeDependencyNode("some-group", "c", "2.0");
        DependencyNode d1 = makeDependencyNode("some-group", "d", "1.0");
        DependencyNode d2 = makeDependencyNode("some-group", "d", "2.0");
        a.setChildren(mutableList(b, c2, c1, d2));
        b.setChildren(mutableList(c1, c2, d1));

        DependencyNode ta = versionRangeClash(conflictResolver, a, ConflictResolver.Verbosity.STANDARD);

        assertSame(a, ta);
        assertEquals(3, a.getChildren().size());
        assertSame(b, a.getChildren().get(0));
        assertSame(c2, a.getChildren().get(1));
        assertSame(d2, a.getChildren().get(2));
        assertEquals(2, b.getChildren().size());
        assertConflictedButSameAsOriginal(c2, b.getChildren().get(0));
        assertConflictedButSameAsOriginal(d1, b.getChildren().get(1));
    }

    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void versionRangeClashMixedOrderFullVerbose(ConflictResolver conflictResolver) throws RepositoryException {
        //  A -> B -> C[1..2]
        //  \--> C[1..2]
        DependencyNode a = makeDependencyNode("some-group", "a", "1.0");
        DependencyNode b = makeDependencyNode("some-group", "b", "1.0");
        DependencyNode c1 = makeDependencyNode("some-group", "c", "1.0");
        DependencyNode c2 = makeDependencyNode("some-group", "c", "2.0");
        a.setChildren(mutableList(b, c2, c1));
        b.setChildren(mutableList(c1, c2));

        DependencyNode ta = versionRangeClash(conflictResolver, a, ConflictResolver.Verbosity.FULL);

        assertSame(a, ta);
        assertEquals(3, a.getChildren().size());
        assertSame(b, a.getChildren().get(0));
        assertSame(c2, a.getChildren().get(1));
        assertConflictedButSameAsOriginal(c1, a.getChildren().get(2));
        assertEquals(2, b.getChildren().size());
        assertConflictedButSameAsOriginal(c1, b.getChildren().get(0));
        assertConflictedButSameAsOriginal(c2, b.getChildren().get(1));
    }

    /**
     * Conflict resolver in case of conflict replaces {@link DependencyNode} instances with copies to keep them
     * stateful on different levels of graph and records conflict data. This method assert that two nodes do represent
     * same dependency (same GAV, scope, optionality), but that original is not conflicted while current is.
     */
    private void assertConflictedButSameAsOriginal(DependencyNode original, DependencyNode current) {
        assertNotSame(original, current);
        assertEquals(
                original.getDependency().getArtifact(), current.getDependency().getArtifact());
        assertEquals(
                original.getDependency().getScope(), current.getDependency().getScope());
        assertEquals(
                original.getDependency().getOptional(), current.getDependency().getOptional());
        assertNull(original.getData().get(ConflictResolver.NODE_DATA_WINNER));
        assertNotNull(current.getData().get(ConflictResolver.NODE_DATA_WINNER));
    }

    private static final DependencyGraphDumper DUMPER_SOUT = new DependencyGraphDumper(System.out::println);

    /**
     * Performs a verbose conflict resolution on passed in root.
     */
    private DependencyNode versionRangeClash(
            ConflictResolver conflictResolver, DependencyNode root, ConflictResolver.Verbosity verbosity)
            throws RepositoryException {
        System.out.println();
        System.out.println("Input node:");
        root.accept(DUMPER_SOUT);

        setVerbosity(verbosity);
        DependencyNode transformedRoot = transform(conflictResolver, root);

        System.out.println();
        System.out.println("Transformed node:");
        transformedRoot.accept(DUMPER_SOUT);

        return transformedRoot;
    }

    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void derivedScopeChange(ConflictResolver conflictResolver) throws RepositoryException {
        // Foo -> Bar (test) -> Jaz
        //  |---> Baz -> Jaz
        DependencyNode fooNode = makeDependencyNode("some-group", "foo", "1.0");
        DependencyNode barNode = makeDependencyNode("some-group", "bar", "1.0", "test");
        DependencyNode bazNode = makeDependencyNode("some-group", "baz", "1.0");
        DependencyNode jazNode = makeDependencyNode("some-group", "jaz", "1.0");
        fooNode.setChildren(mutableList(barNode, bazNode));

        List<DependencyNode> jazList = mutableList(jazNode);
        barNode.setChildren(jazList);
        bazNode.setChildren(jazList);

        DependencyNode transformedNode = transform(conflictResolver, fooNode);

        assertSame(fooNode, transformedNode);
        assertEquals(2, fooNode.getChildren().size());
        assertSame(barNode, fooNode.getChildren().get(0));
        assertEquals(1, barNode.getChildren().size());
        assertSame(jazNode, barNode.getChildren().get(0));
        assertSame(bazNode, fooNode.getChildren().get(1));
        assertEquals(1, barNode.getChildren().size());
        assertSame(jazNode, barNode.getChildren().get(0));
    }

    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void derivedOptionalStatusChange(ConflictResolver conflictResolver) throws RepositoryException {
        // Foo -> Bar (optional) -> Jaz
        //  |---> Baz -> Jaz
        DependencyNode fooNode = makeDependencyNode("some-group", "foo", "1.0");
        DependencyNode barNode = makeDependencyNode("some-group", "bar", "1.0");
        barNode.setOptional(true);
        DependencyNode bazNode = makeDependencyNode("some-group", "baz", "1.0");
        DependencyNode jazNode = makeDependencyNode("some-group", "jaz", "1.0");
        fooNode.setChildren(mutableList(barNode, bazNode));

        List<DependencyNode> jazList = mutableList(jazNode);
        barNode.setChildren(jazList);
        bazNode.setChildren(jazList);

        DependencyNode transformedNode = transform(conflictResolver, fooNode);

        assertSame(fooNode, transformedNode);
        assertEquals(2, fooNode.getChildren().size());
        assertSame(barNode, fooNode.getChildren().get(0));
        assertEquals(1, barNode.getChildren().size());
        assertSame(jazNode, barNode.getChildren().get(0));
        assertSame(bazNode, fooNode.getChildren().get(1));
        assertEquals(1, barNode.getChildren().size());
        assertSame(jazNode, barNode.getChildren().get(0));
    }

    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void winnerCycleRemoved(ConflictResolver conflictResolver) throws RepositoryException {
        // reproducer for MENFORCER-408:
        // - foo1 and foo2 are different instances of same dep (foo2 was managed into foo1 during collection)
        // - foo2 parent baz has more than one child
        // - bug was: baz on being declared winner left foo2 in place (and hence cycle as well)
        // Layout:
        //  root -> foo1 -> bar
        //            \---> baz -> foo2
        //                   \---> bam

        // another issue: "classic" CR does NOT leave all cycles in place when verbosity is FULL
        // the "path" CR does obey FULL verbosity
        for (ConflictResolver.Verbosity verbosity : ConflictResolver.Verbosity.values()) {
            DependencyNode root = makeDependencyNode("some-group", "root", "1.0");
            DependencyNode foo1 = makeDependencyNode("some-group", "foo", "1.0");
            DependencyNode foo2 = makeDependencyNode("some-group", "foo", "1.0");
            DependencyNode bar = makeDependencyNode("some-group", "bar", "1.0");
            DependencyNode baz = makeDependencyNode("some-group", "baz", "1.0");
            DependencyNode bam = makeDependencyNode("some-group", "bam", "1.0");
            root.setChildren(mutableList(foo1));
            foo1.setChildren(mutableList(bar, baz));
            baz.setChildren(mutableList(foo2, bam));
            foo2.setChildren(foo1.getChildren());

            boolean cyclesLeftInPlace = verbosity == ConflictResolver.Verbosity.FULL;
            setVerbosity(verbosity);
            session.setConfigProperty(
                    PathConflictResolver.CONFIG_PROP_SHOW_CYCLES_IN_STANDARD_VERBOSITY, String.valueOf(true));
            DependencyNode transformed = transform(conflictResolver, root);
            System.out.println("CR=" + conflictResolver.getClass().getSimpleName() + "; verbosity=" + verbosity.name());
            if (!cyclesLeftInPlace) {
                transformed.accept(DUMPER_SOUT);
            } else {
                transformed.accept(new TreeDependencyVisitor(DUMPER_SOUT));
            }

            assertSame(transformed, root);
            assertEquals(1, transformed.getChildren().size());
            assertSame(foo1, transformed.getChildren().get(0));
            assertEquals(2, foo1.getChildren().size());
            assertSame(bar, foo1.getChildren().get(0));
            assertSame(baz, foo1.getChildren().get(1));
            assertEquals(0, bar.getChildren().size());
            if (conflictResolver.getClass().equals(PathConflictResolver.class)) {
                switch (verbosity) {
                    case NONE:
                        assertEquals(1, baz.getChildren().size());
                        assertSame(bam, baz.getChildren().get(0));
                        break;
                    case STANDARD:
                        assertEquals(2, baz.getChildren().size());
                        assertConflictedButSameAsOriginal(
                                foo2, baz.getChildren().get(0)); // was copied; not same
                        assertEquals(0, baz.getChildren().get(0).getChildren().size()); // cycle removed
                        assertSame(bam, baz.getChildren().get(1));
                        break;
                    case FULL:
                        assertEquals(2, baz.getChildren().size());
                        assertConflictedButSameAsOriginal(
                                foo2, baz.getChildren().get(0)); // was copied; not same
                        assertEquals(2, baz.getChildren().get(0).getChildren().size()); // cycle remains
                        assertSame(bam, baz.getChildren().get(1));
                        break;
                }
            } else if (conflictResolver.getClass().equals(ClassicConflictResolver.class)) {
                assertEquals(1, baz.getChildren().size());
                assertSame(bam, baz.getChildren().get(0));
            } else {
                fail("Unknown conflict resolver");
            }
        }
    }

    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void subtreeRepeatedSameInstance(ConflictResolver conflictResolver) throws RepositoryException {
        // root -> d1 ----> st1* -> st2 -> st3
        //   |---> st1* --> st2 --> st3
        //          |-----> st3
        // Note: st1* are TWO DIFFERENT instances, but st2->st3 are same instances on different paths
        DependencyNode root = makeDependencyNode("some-group", "root", "1.0");
        DependencyNode d1 = makeDependencyNode("some-group", "d1", "1.0");
        DependencyNode st1a = makeDependencyNode("some-group", "st1", "1.0");
        DependencyNode st1b = makeDependencyNode("some-group", "st1", "1.0");
        DependencyNode st2 = makeDependencyNode("some-group", "st2", "1.0");
        DependencyNode st3 = makeDependencyNode("some-group", "st3", "1.0");

        root.setChildren(mutableList(d1, st1b));
        d1.setChildren(mutableList(st1a));
        st1a.setChildren(mutableList(st2));
        st2.setChildren(mutableList(st3));
        st1b.setChildren(mutableList(st2, st3));

        System.out.println();
        System.out.println("Input node:");
        root.accept(DUMPER_SOUT);

        DependencyNode transformedRoot = transform(conflictResolver, root);

        System.out.println();
        System.out.println("Transformed node:");
        transformedRoot.accept(DUMPER_SOUT);

        assertSame(transformedRoot, root);
        AtomicInteger occurrenceOfSt3 = new AtomicInteger(0);
        root.accept(new DependencyVisitor() {
            @Override
            public boolean visitEnter(DependencyNode node) {
                if (node.getArtifact() != null
                        && node.getArtifact().getArtifactId().equals("st3")) {
                    occurrenceOfSt3.incrementAndGet();
                }
                return true;
            }

            @Override
            public boolean visitLeave(DependencyNode node) {
                return true;
            }
        });
        assertEquals(1, occurrenceOfSt3.get()); // st3 must be present only once in tree
    }

    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void subtreeRepeatedSameInstanceWithRealCycle(ConflictResolver conflictResolver) throws RepositoryException {
        // root -> d1 ----> st1* -> st2 -> st3
        //   |---> st1* --> st2 --> st3* -> st2
        //          |-----> st3
        // Note: st1* are TWO DIFFERENT instances, but st2->st3 are same instances on different paths
        // Note: st3* are TWO DIFFERENT instances
        DependencyNode root = makeDependencyNode("some-group", "root", "1.0");
        DependencyNode d1 = makeDependencyNode("some-group", "d1", "1.0");
        DependencyNode st1a = makeDependencyNode("some-group", "st1", "1.0");
        DependencyNode st1b = makeDependencyNode("some-group", "st1", "1.0");
        DependencyNode st2 = makeDependencyNode("some-group", "st2", "1.0");
        DependencyNode st3 = makeDependencyNode("some-group", "st3", "1.0");
        DependencyNode st3a = makeDependencyNode("some-group", "st3", "1.0");

        root.setChildren(mutableList(d1, st1b));
        d1.setChildren(mutableList(st1a));
        st1a.setChildren(mutableList(st2));
        st2.setChildren(mutableList(st3a));
        st1b.setChildren(mutableList(st2, st3));
        st3a.setChildren(mutableList(st2));

        System.out.println();
        System.out.println("Input node:");
        root.accept(new TreeDependencyVisitor(DUMPER_SOUT)); // we have a cycle, so must wrap it

        DependencyNode transformedRoot = transform(conflictResolver, root);

        System.out.println();
        System.out.println("Transformed node:");
        // transformedRoot.accept(DUMPER_SOUT);

        assertSame(transformedRoot, root);
        AtomicInteger occurrenceOfSt3 = new AtomicInteger(0);
        root.accept(new DependencyVisitor() {
            @Override
            public boolean visitEnter(DependencyNode node) {
                if (node.getArtifact() != null
                        && node.getArtifact().getArtifactId().equals("st3")) {
                    occurrenceOfSt3.incrementAndGet();
                }
                return true;
            }

            @Override
            public boolean visitLeave(DependencyNode node) {
                return true;
            }
        });
        assertEquals(1, occurrenceOfSt3.get()); // st3 must be present only once in tree
    }

    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void nettyBoringSslExample(ConflictResolver conflictResolver) throws RepositoryException {
        // root -> nbc1 ---> nbc2
        //   |---> nbc2 ---> nbc1
        DependencyNode root = makeDependencyNode("some-group", "root", "1.0");
        DependencyNode nbc1 = makeDependencyNode("some-group", "nbc", "1.0", "arch1", "compile");
        DependencyNode nbc2 = makeDependencyNode("some-group", "nbc", "1.0", "arch2", "compile");

        root.setChildren(mutableList(nbc1, nbc2));
        nbc1.setChildren(mutableList(nbc2));
        nbc2.setChildren(mutableList(nbc1));

        System.out.println();
        System.out.println("Input node:");
        root.accept(new TreeDependencyVisitor(DUMPER_SOUT)); // we have a cycle, so must wrap it

        DependencyNode transformedRoot = transform(conflictResolver, root);

        System.out.println();
        System.out.println("Transformed node:");
        transformedRoot.accept(DUMPER_SOUT);

        assertSame(transformedRoot, root);
        AtomicInteger occurrence = new AtomicInteger(0);
        root.accept(new DependencyVisitor() {
            @Override
            public boolean visitEnter(DependencyNode node) {
                if (node.getArtifact() != null
                        && node.getArtifact().getArtifactId().equals("nbc")) {
                    occurrence.incrementAndGet();
                }
                return true;
            }

            @Override
            public boolean visitLeave(DependencyNode node) {
                return true;
            }
        });
        assertEquals(2, occurrence.get()); // st3 must be present only once in tree
    }

    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void issue1903(ConflictResolver conflictResolver) throws RepositoryException {
        // The "dom4j:dom4j:1.6.1" case
        // root -> A -> B (in cycle with A via cyclicPredecessors) -> C (unique, only reachable through B)
        //                                                         -> A' (same conflictId as A, actual cycle)
        DependencyNode root = makeDependencyNode("some-group", "root", "1.0");
        DependencyNode aPrim = makeDependencyNode("some-group", "a", "1.0", "compile");
        DependencyNode aSec = makeDependencyNode("some-group", "a", "1.1", "compile");
        DependencyNode b = makeDependencyNode("some-group", "b", "1.0", "compile");
        DependencyNode c = makeDependencyNode("some-group", "c", "1.0", "compile");

        root.setChildren(mutableList(aPrim));
        aPrim.setChildren(mutableList(b));
        b.setChildren(mutableList(c, aSec));
        aSec.setChildren(mutableList(b));

        System.out.println();
        System.out.println("Input node:");
        root.accept(new TreeDependencyVisitor(DUMPER_SOUT)); // we have a cycle, so must wrap it

        DependencyNode transformedRoot = transform(conflictResolver, root);

        System.out.println();
        System.out.println("Transformed node:");
        transformedRoot.accept(DUMPER_SOUT);

        assertSame(transformedRoot, root);
        AtomicInteger occurrence = new AtomicInteger(0);
        root.accept(new DependencyVisitor() {
            @Override
            public boolean visitEnter(DependencyNode node) {
                if (node.getArtifact() != null
                        && node.getArtifact().getArtifactId().equals("a")) {
                    occurrence.incrementAndGet();
                }
                return true;
            }

            @Override
            public boolean visitLeave(DependencyNode node) {
                return true;
            }
        });
        assertEquals(1, occurrence.get()); // a must be present only once in tree
    }

    // ---- Auto-selection / delegating ConflictResolver tests ----

    /**
     * Verifies that the delegating {@link ConflictResolver} with {@code "auto"} mode (default)
     * correctly resolves conflicts. The auto-selection heuristic chooses between PathConflictResolver
     * and ClassicConflictResolver based on available memory; this test confirms the delegation
     * produces the same correct result regardless of which implementation is selected.
     */
    @org.junit.jupiter.api.Test
    void autoSelectionResolvesConflictsCorrectly() throws RepositoryException {
        // explicit "auto" config
        session.setConfigProperty(ConflictResolver.CONFIG_PROP_CONFLICT_RESOLVER_IMPL, "auto");
        ConflictResolver delegating = new ConflictResolver(
                new ConfigurableVersionSelector(),
                new JavaScopeSelector(),
                new SimpleOptionalitySelector(),
                new JavaScopeDeriver());

        // Foo -> Bar -> Baz 2.0
        //  |---> Baz 1.0
        DependencyNode fooNode = makeDependencyNode("some-group", "foo", "1.0");
        DependencyNode barNode = makeDependencyNode("some-group", "bar", "1.0");
        DependencyNode baz1Node = makeDependencyNode("some-group", "baz", "1.0");
        DependencyNode baz2Node = makeDependencyNode("some-group", "baz", "2.0");
        fooNode.setChildren(mutableList(barNode, baz1Node));
        barNode.setChildren(mutableList(baz2Node));

        DependencyNode transformedNode = transform(delegating, fooNode);

        assertSame(fooNode, transformedNode);
        assertEquals(2, fooNode.getChildren().size());
        assertSame(barNode, fooNode.getChildren().get(0));
        assertTrue(barNode.getChildren().isEmpty());
        assertSame(baz1Node, fooNode.getChildren().get(1));
    }

    /**
     * Verifies that the delegating {@link ConflictResolver} with explicit {@code "path"} config
     * correctly selects PathConflictResolver.
     */
    @org.junit.jupiter.api.Test
    void explicitPathConfigResolvesConflicts() throws RepositoryException {
        session.setConfigProperty(ConflictResolver.CONFIG_PROP_CONFLICT_RESOLVER_IMPL, "path");
        ConflictResolver delegating = new ConflictResolver(
                new ConfigurableVersionSelector(),
                new JavaScopeSelector(),
                new SimpleOptionalitySelector(),
                new JavaScopeDeriver());

        DependencyNode fooNode = makeDependencyNode("some-group", "foo", "1.0");
        DependencyNode barNode = makeDependencyNode("some-group", "bar", "1.0");
        DependencyNode baz1Node = makeDependencyNode("some-group", "baz", "1.0");
        DependencyNode baz2Node = makeDependencyNode("some-group", "baz", "2.0");
        fooNode.setChildren(mutableList(barNode, baz1Node));
        barNode.setChildren(mutableList(baz2Node));

        DependencyNode transformedNode = transform(delegating, fooNode);

        assertSame(fooNode, transformedNode);
        assertEquals(2, fooNode.getChildren().size());
        assertTrue(barNode.getChildren().isEmpty());
        assertSame(baz1Node, fooNode.getChildren().get(1));
    }

    /**
     * Verifies that the delegating {@link ConflictResolver} with explicit {@code "classic"} config
     * correctly selects ClassicConflictResolver.
     */
    @org.junit.jupiter.api.Test
    void explicitClassicConfigResolvesConflicts() throws RepositoryException {
        session.setConfigProperty(ConflictResolver.CONFIG_PROP_CONFLICT_RESOLVER_IMPL, "classic");
        ConflictResolver delegating = new ConflictResolver(
                new ConfigurableVersionSelector(),
                new JavaScopeSelector(),
                new SimpleOptionalitySelector(),
                new JavaScopeDeriver());

        DependencyNode fooNode = makeDependencyNode("some-group", "foo", "1.0");
        DependencyNode barNode = makeDependencyNode("some-group", "bar", "1.0");
        DependencyNode baz1Node = makeDependencyNode("some-group", "baz", "1.0");
        DependencyNode baz2Node = makeDependencyNode("some-group", "baz", "2.0");
        fooNode.setChildren(mutableList(barNode, baz1Node));
        barNode.setChildren(mutableList(baz2Node));

        DependencyNode transformedNode = transform(delegating, fooNode);

        assertSame(fooNode, transformedNode);
        assertEquals(2, fooNode.getChildren().size());
        assertTrue(barNode.getChildren().isEmpty());
        assertSame(baz1Node, fooNode.getChildren().get(1));
    }

    /**
     * Verifies that the delegating {@link ConflictResolver} rejects an unknown config value.
     */
    @org.junit.jupiter.api.Test
    void unknownConfigThrows() {
        session.setConfigProperty(ConflictResolver.CONFIG_PROP_CONFLICT_RESOLVER_IMPL, "bogus");
        ConflictResolver delegating = new ConflictResolver(
                new ConfigurableVersionSelector(),
                new JavaScopeSelector(),
                new SimpleOptionalitySelector(),
                new JavaScopeDeriver());

        DependencyNode fooNode = makeDependencyNode("some-group", "foo", "1.0");
        DependencyNode barNode = makeDependencyNode("some-group", "bar", "1.0");
        fooNode.setChildren(mutableList(barNode));

        assertThrows(IllegalArgumentException.class, () -> transform(delegating, fooNode));
    }

    /**
     * Verifies that the default config (no explicit setting) works — exercises the auto-selection
     * code path with default config properties.
     */
    @org.junit.jupiter.api.Test
    void defaultConfigUsesAutoSelection() throws RepositoryException {
        // No explicit config property set — should use AUTO_CONFLICT_RESOLVER default
        ConflictResolver delegating = new ConflictResolver(
                new ConfigurableVersionSelector(),
                new JavaScopeSelector(),
                new SimpleOptionalitySelector(),
                new JavaScopeDeriver());

        DependencyNode fooNode = makeDependencyNode("some-group", "foo", "1.0");
        DependencyNode barNode = makeDependencyNode("some-group", "bar", "1.0");
        DependencyNode baz1Node = makeDependencyNode("some-group", "baz", "1.0");
        DependencyNode baz2Node = makeDependencyNode("some-group", "baz", "2.0");
        fooNode.setChildren(mutableList(barNode, baz1Node));
        barNode.setChildren(mutableList(baz2Node));

        DependencyNode transformedNode = transform(delegating, fooNode);

        assertSame(fooNode, transformedNode);
        assertEquals(2, fooNode.getChildren().size());
        assertTrue(barNode.getChildren().isEmpty());
        assertSame(baz1Node, fooNode.getChildren().get(1));
    }

    /**
     * Regression test: shared {@link DependencyNode} instance reachable at depth 1 and depth 2.
     * With DFS traversal the depth-2 path was expanded first, causing {@code expandedNodes} to
     * record depth 2 for the shared node. When the depth-1 path was later processed, the guard
     * allowed re-expansion — but a subsequent loser {@code push()} on the depth-2 parent removed
     * the shared node's children from the actual {@link DependencyNode} graph, corrupting the
     * winner path's subtree.
     * <p>
     * Graph:
     * <pre>
     *   root → A → shared (depth 2, same DependencyNode)
     *   root → shared   (depth 1, same DependencyNode)
     *   shared → Z
     * </pre>
     * Expected result: shared and Z both reachable; shared nearest at depth 1 wins.
     */
    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void sharedNodeAtDifferentDepthsPreservesSubtree(ConflictResolver conflictResolver) throws RepositoryException {
        DependencyNode root = makeDependencyNode("test", "root", "1.0");
        DependencyNode a = makeDependencyNode("test", "a", "1.0");
        DependencyNode shared = makeDependencyNode("test", "shared", "1.0");
        DependencyNode z = makeDependencyNode("test", "z", "1.0");

        // shared appears as root→A→shared (depth 2) AND root→shared (depth 1)
        // Z is a child of shared — must survive in the resolved graph via the depth-1 path
        shared.setChildren(mutableList(z));
        a.setChildren(mutableList(shared)); // root → A → shared
        root.setChildren(mutableList(a, shared)); // root → shared (depth 1, same instance)

        DependencyNode result = transform(conflictResolver, root);

        assertSame(root, result);
        // root has 2 children: a and shared
        assertEquals(2, result.getChildren().size());
        assertSame(a, result.getChildren().get(0));
        assertSame(shared, result.getChildren().get(1));
        // shared at depth 1 wins; A's reference to shared is removed (loser)
        assertEquals(0, a.getChildren().size(), "a's reference to shared (depth 2, loser) must be removed");
        // shared's child Z must still be reachable — the loser removal must not corrupt winner's subtree
        assertEquals(1, shared.getChildren().size(), "shared must retain its child Z");
        assertSame(z, shared.getChildren().get(0));
    }

    /**
     * Regression test: shared {@link DependencyNode} with children reachable via multiple parents at the same depth.
     * With DFS, if the same node was reached via parent-B at depth 2 first (pushed before parent-A's child),
     * and then via parent-A at depth 2, the guard would skip parent-A's expansion — but then a loser
     * {@code push()} from parent-B's path would incorrectly remove the node's children from the shared
     * {@link DependencyNode}, corrupting the resolved graph seen via parent-A.
     * <p>
     * Graph:
     * <pre>
     *   root → A → shared (depth 2, same DependencyNode)
     *   root → B → shared (depth 2, same DependencyNode)
     *   shared → Z
     * </pre>
     * Expected: shared reachable via exactly one parent; Z still present as shared's child.
     */
    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void sharedNodeMultipleParentsSameDepthPreservesSubtree(ConflictResolver conflictResolver)
            throws RepositoryException {
        DependencyNode root = makeDependencyNode("test", "root", "1.0");
        DependencyNode a = makeDependencyNode("test", "a", "1.0");
        DependencyNode b = makeDependencyNode("test", "b", "1.0");
        DependencyNode shared = makeDependencyNode("test", "shared", "1.0");
        DependencyNode z = makeDependencyNode("test", "z", "1.0");

        shared.setChildren(mutableList(z));
        a.setChildren(mutableList(shared)); // root → A → shared (depth 2)
        b.setChildren(mutableList(shared)); // root → B → shared (depth 2, same instance)
        root.setChildren(mutableList(a, b));

        DependencyNode result = transform(conflictResolver, root);

        assertSame(root, result);
        assertEquals(2, result.getChildren().size());

        // shared wins on one path and is a loser on the other; check Z survives
        AtomicInteger sharedCount = new AtomicInteger();
        AtomicInteger zCount = new AtomicInteger();
        result.accept(new TreeDependencyVisitor(new DependencyVisitor() {
            @Override
            public boolean visitEnter(DependencyNode node) {
                if (node.getArtifact() != null) {
                    String id = node.getArtifact().getArtifactId();
                    if ("shared".equals(id)) {
                        sharedCount.incrementAndGet();
                    } else if ("z".equals(id)) {
                        zCount.incrementAndGet();
                    }
                }
                return true;
            }

            @Override
            public boolean visitLeave(DependencyNode node) {
                return true;
            }
        }));
        assertEquals(1, sharedCount.get(), "shared must appear exactly once in resolved graph");
        assertEquals(1, zCount.get(), "z must appear exactly once as shared's child");
    }

    private static DependencyNode makeDependencyNode(String groupId, String artifactId, String version) {
        return makeDependencyNode(groupId, artifactId, version, "compile");
    }

    private static DependencyNode makeDependencyNode(String groupId, String artifactId, String version, String scope) {
        return makeDependencyNode(groupId, artifactId, version, null, "compile");
    }

    private static DependencyNode makeDependencyNode(
            String groupId, String artifactId, String version, String classifier, String scope) {
        DefaultDependencyNode node = (classifier != null && !classifier.isEmpty())
                ? new DefaultDependencyNode(new Dependency(
                        new DefaultArtifact(groupId + ':' + artifactId + ":jar:" + classifier + ":" + version), scope))
                : new DefaultDependencyNode(
                        new Dependency(new DefaultArtifact(groupId + ':' + artifactId + ':' + version), scope));
        node.setVersion(new TestVersion(version));
        node.setVersionConstraint(new TestVersionConstraint(node.getVersion()));
        return node;
    }

    /**
     * Regression test for exponential Path creation (OOM) in dense dependency graphs.
     * <p>
     * Constructs a 3-level graph where hub nodes (which have their own shared children)
     * are each reachable via M distinct parent paths:
     * <pre>
     *   root → p0, p1, … p(M-1)              (M parent modules)
     *   each pi → hub0, hub1, … hub(N-1)      (N shared hub nodes, with children)
     *   each hub → sub0, sub1, … sub(K-1)     (K shared sub-hub leaf nodes)
     * </pre>
     * Without the {@code expandedNodes} guard in {@link PathConflictResolver#gatherCRNodes},
     * each hub node would be pushed onto the expansion stack M times (once per parent),
     * causing its K sub-hubs to be expanded M times each. Every expansion adds new
     * {@code Path} objects to the conflict partitions, so without the guard:
     * M×N paths are created for hubs and M×N×K paths for sub-hubs in the partitions.
     * With M=N=K=100 that is 100×100 + 100×100×100 = 1,010,000 {@code Path} objects,
     * consuming ~80 MB of heap and triggering {@link OutOfMemoryError} on CI.
     * <p>
     * With the fix, only N+K = 200 unique nodes are expanded, regardless of M.
     * The {@link #assertTimeout} bound of 5 seconds provides an additional safety net:
     * even if heap is generous enough to avoid OOM, the quadratic work would take seconds.
     */
    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void denseGraphDoesNotOom(ConflictResolver conflictResolver) throws RepositoryException {
        // M=N=K=100: without the fix, creates M*N + M*N*K = 1,010,000 Path objects (~80 MB)
        // → OutOfMemoryError on CI. With the fix: O(N+K) = 200 expansions, trivial memory.
        int M = 100; // parent modules
        int N = 100; // hub modules (shared, each with children)
        int K = 100; // sub-hub leaf modules (shared across hubs)

        DependencyNode root = makeDependencyNode("test", "root", "1.0");

        // K shared leaf sub-hub nodes (shared instances across all hubs)
        List<DependencyNode> subHubs = new ArrayList<>(K);
        for (int s = 0; s < K; s++) {
            subHubs.add(makeDependencyNode("test", "sub-hub-" + s, "1.0"));
        }

        // N shared hub nodes, each depending on all K sub-hubs (shared instances)
        List<DependencyNode> hubs = new ArrayList<>(N);
        for (int h = 0; h < N; h++) {
            DependencyNode hub = makeDependencyNode("test", "hub-" + h, "1.0");
            hub.setChildren(new ArrayList<>(subHubs));
            hubs.add(hub);
        }

        // M parent nodes, each depending on all N hubs (shared instances)
        List<DependencyNode> parents = new ArrayList<>(M);
        for (int p = 0; p < M; p++) {
            DependencyNode parent = makeDependencyNode("test", "parent-" + p, "1.0");
            parent.setChildren(new ArrayList<>(hubs));
            parents.add(parent);
        }
        root.setChildren(parents);

        // Must complete without OOM, StackOverflowError, and within a time bound that
        // would expire on the pathological (un-fixed) expansion pattern.
        DependencyNode result = assertTimeout(Duration.ofSeconds(5), () -> transform(conflictResolver, root));
        assertNotNull(result);

        // All parents must survive (no conflicts among them)
        assertEquals(M, result.getChildren().size());

        // All hub and sub-hub nodes must be reachable somewhere in the resolved graph
        AtomicInteger hubCount = new AtomicInteger();
        AtomicInteger subHubCount = new AtomicInteger();
        result.accept(new TreeDependencyVisitor(new DependencyVisitor() {
            @Override
            public boolean visitEnter(DependencyNode node) {
                if (node.getArtifact() != null) {
                    String id = node.getArtifact().getArtifactId();
                    if (id.startsWith("hub-") && !id.startsWith("hub-sub")) {
                        hubCount.incrementAndGet();
                    } else if (id.startsWith("sub-hub-")) {
                        subHubCount.incrementAndGet();
                    }
                }
                return true;
            }

            @Override
            public boolean visitLeave(DependencyNode node) {
                return true;
            }
        }));
        assertEquals(N, hubCount.get(), "All hub nodes must survive in the resolved graph");
        assertEquals(K, subHubCount.get(), "All sub-hub nodes must survive in the resolved graph");
    }

    /**
     * A hard version range below a cycle must still be honoured: c:1 has range [1,1], so it wins over the nearer
     * but incompatible c:2. See maven-resolver#2325.
     */
    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void hardVersionConstraintInsideCycle(ConflictResolver conflictResolver) throws Exception {
        DependencyNode root = parseResource("issue-2325-w-cycle.txt");
        DependencyNode result = transform(conflictResolver, root);

        List<DependencyNode> path = find(result, "c");
        assertEquals(5, path.size(), "the hard-constrained c:1 under b must win");
        assertEquals("1", path.get(0).getArtifact().getVersion());
    }

    /**
     * A hard version range below a losing cycle member must not decide the version: a:1 loses to a:2, so the range
     * [1,1] of c:1 below it goes away with it, and the direct dependency c:2 must stay. See maven-resolver#2325.
     */
    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void hardVersionConstraintInsideCycleDeeper(ConflictResolver conflictResolver) throws Exception {
        DependencyNode root = parseResource("issue-2325-w-cycle-consequence.txt");
        DependencyNode result = transform(conflictResolver, root);

        List<DependencyNode> path = find(result, "c");
        assertEquals(2, path.size(), "the direct dependency c:2 must win");
        assertEquals("2", path.get(0).getArtifact().getVersion());
    }

    /**
     * A conflict id that the graph reaches only below a node closing a conflict id cycle must not break
     * resolution. Here x:1 -> y:1 -> x:2 closes the cycle on x, so z hangs below x:2 only. The sorted conflict
     * ids still list z, while the path tree stops at x:2 and never records a path for z.
     */
    @ParameterizedTest
    @MethodSource("conflictResolverSource")
    void conflictIdOnlyReachableBelowCycleEntry(ConflictResolver conflictResolver) throws RepositoryException {
        // root -> x:1 -> y:1 -> x:2 -> z:1
        DependencyNode root = makeDependencyNode("some-group", "root", "1.0");
        DependencyNode x1 = makeDependencyNode("some-group", "x", "1.0");
        DependencyNode y1 = makeDependencyNode("some-group", "y", "1.0");
        DependencyNode x2 = makeDependencyNode("some-group", "x", "2.0");
        DependencyNode z1 = makeDependencyNode("some-group", "z", "1.0");
        root.setChildren(mutableList(x1));
        x1.setChildren(mutableList(y1));
        y1.setChildren(mutableList(x2));
        x2.setChildren(mutableList(z1));

        DependencyNode result = transform(conflictResolver, root);

        // x:1 is nearest so it wins, taking the losing x:2 and the z below it out of the graph
        assertSame(root, result);
        assertEquals(1, result.getChildren().size());
        assertSame(x1, result.getChildren().get(0));
        assertEquals(1, x1.getChildren().size());
        assertSame(y1, x1.getChildren().get(0));
        assertTrue(y1.getChildren().isEmpty(), "the losing x:2 must be gone");
        assertTrue(find(result, "z").isEmpty(), "z must not survive below the losing x:2");
    }

    private static List<DependencyNode> mutableList(DependencyNode... nodes) {
        return new ArrayList<>(Arrays.asList(nodes));
    }
}
