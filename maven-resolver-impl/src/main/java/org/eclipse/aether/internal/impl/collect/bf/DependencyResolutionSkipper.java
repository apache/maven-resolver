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

import java.io.Closeable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.graph.DependencyNode;
import org.eclipse.aether.util.artifact.ArtifactIdUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static java.util.Objects.requireNonNull;

/**
 * A skipper that determines whether to skip resolving given node during the dependency collection.
 * Internal helper for {@link BfDependencyCollector}.
 *
 * @since 1.8.0
 */
abstract class DependencyResolutionSkipper implements Closeable {
    /**
     * Check whether the resolution of current node can be skipped before resolving.
     *
     * @param node    Current node
     * @param parents All parent nodes of current node
     *
     * @return {@code true} if the node can be skipped for resolution, {@code false} if resolution required.
     */
    abstract boolean skipResolution(DependencyNode node, List<DependencyNode> parents);

    /**
     * Cache the resolution result when a node is resolved by {@link BfDependencyCollector) after resolution.
     *
     * @param node    Current node
     * @param parents All parent nodes of current node
     */
    abstract void cache(DependencyNode node, List<DependencyNode> parents);

    /**
     * Close: Print the skip/resolve status report for all nodes.
     */
    @Override
    public abstract void close();

    /**
     * Returns new instance of "default" GACE skipper.
     *
     * Note: type is specialized for testing purposes.
     */
    public static DefaultDependencyResolutionSkipper defaultGACESkipper() {
        return new DefaultDependencyResolutionSkipper(ArtifactIdUtils::toVersionlessId, false);
    }

    /**
     * Returns new instance of "default" GACEV skipper.
     *
     * Note: type is specialized for testing purposes.
     */
    public static DefaultDependencyResolutionSkipper defaultGACEVSkipper() {
        return new DefaultDependencyResolutionSkipper(ArtifactIdUtils::toId, true);
    }

    /**
     * Returns instance of "never" skipper.
     */
    public static DependencyResolutionSkipper neverSkipper() {
        return NeverDependencyResolutionSkipper.INSTANCE;
    }

    /**
     * NEVER implementation.
     */
    private static final class NeverDependencyResolutionSkipper extends DependencyResolutionSkipper {
        private static final DependencyResolutionSkipper INSTANCE = new NeverDependencyResolutionSkipper();

        @Override
        public boolean skipResolution(DependencyNode node, List<DependencyNode> parents) {
            return false;
        }

        @Override
        public void cache(DependencyNode node, List<DependencyNode> parents) {}

        @Override
        public void close() {}
    }

    /**
     * Default implementation with selectable key function. Visible for testing.
     */
    static final class DefaultDependencyResolutionSkipper extends DependencyResolutionSkipper {
        private static final Logger LOGGER = LoggerFactory.getLogger(DependencyResolutionSkipper.class);

        private final Map<DependencyNode, DependencyResolutionResult> results;
        private final CacheManager cacheManager;
        private final CoordinateManager coordinateManager;

        private DefaultDependencyResolutionSkipper(Function<Artifact, String> keyFunction, boolean checkAncestorPath) {
            this.results = new LinkedHashMap<>(256);
            this.cacheManager = new CacheManager(keyFunction, checkAncestorPath);
            this.coordinateManager = new CoordinateManager();
        }

        @Override
        public boolean skipResolution(DependencyNode node, List<DependencyNode> parents) {
            DependencyResolutionResult result = new DependencyResolutionResult(node);
            results.put(node, result);

            int depth = parents.size() + 1;
            coordinateManager.createCoordinate(node, depth);

            if (cacheManager.isVersionConflict(node)) {
                /*
                 * Skip resolving version conflict losers (omitted for conflict)
                 */
                result.skippedAsVersionConflict = true;
                if (LOGGER.isTraceEnabled()) {
                    LOGGER.trace(
                            "Skipped resolving node: {} as version conflict", ArtifactIdUtils.toId(node.getArtifact()));
                }
            } else if (cacheManager.isDuplicate(node, parents)) {
                if (coordinateManager.isLeftmost(node, parents)) {
                    /*
                     * Force resolving the node to retain conflict paths when its coordinate is
                     * more left than last resolved
                     * This is because Maven picks the widest scope present among conflicting dependencies
                     */
                    result.forceResolution = true;
                    if (LOGGER.isTraceEnabled()) {
                        LOGGER.trace(
                                "Force resolving node: {} for scope selection",
                                ArtifactIdUtils.toId(node.getArtifact()));
                    }
                } else {
                    /*
                     * Skip resolving as duplicate (depth deeper, omitted for duplicate)
                     * No need to compare depth as the depth of winner for given artifact is always shallower
                     */
                    result.skippedAsDuplicate = true;
                    if (LOGGER.isTraceEnabled()) {
                        LOGGER.trace(
                                "Skipped resolving node: {} as duplicate", ArtifactIdUtils.toId(node.getArtifact()));
                    }
                }
            } else {
                result.resolve = true;
                if (LOGGER.isTraceEnabled()) {
                    LOGGER.trace("Resolving node: {}", ArtifactIdUtils.toId(node.getArtifact()));
                }
            }

            if (result.toResolve()) {
                coordinateManager.updateLeftmost(node);
                return false;
            }

            return true;
        }

        @Override
        public void cache(DependencyNode node, List<DependencyNode> parents) {
            boolean parentForceResolution =
                    parents.stream().anyMatch(n -> results.containsKey(n) && results.get(n).forceResolution);
            if (parentForceResolution) {
                if (LOGGER.isTraceEnabled()) {
                    LOGGER.trace(
                            "Won't cache as node: {} inherits from a force-resolved node "
                                    + "and will be omitted for duplicate",
                            ArtifactIdUtils.toId(node.getArtifact()));
                }
            } else {
                cacheManager.cacheWinner(node, parents);
            }
        }

        @Override
        public void close() {
            if (LOGGER.isTraceEnabled()) {
                LOGGER.trace(
                        "Skipped {} nodes as duplicate",
                        results.entrySet().stream()
                                .filter(n -> n.getValue().skippedAsDuplicate)
                                .count());
                LOGGER.trace(
                        "Skipped {} nodes as having version conflict",
                        results.entrySet().stream()
                                .filter(n -> n.getValue().skippedAsVersionConflict)
                                .count());
                LOGGER.trace(
                        "Resolved {} nodes",
                        results.entrySet().stream()
                                .filter(n -> n.getValue().resolve)
                                .count());
                LOGGER.trace(
                        "Forced resolving {} nodes for scope selection",
                        results.entrySet().stream()
                                .filter(n -> n.getValue().forceResolution)
                                .count());
            }
        }

        public Map<DependencyNode, DependencyResolutionResult> getResults() {
            return results;
        }

        private static final class CacheManager {

            /**
             * artifact -> path to the previously resolved node
             */
            private final Map<Artifact, List<DependencyNode>> winners;

            /**
             * versionLessId -> Artifact, only cache winners
             */
            private final Map<String, Artifact> winnerGAs;

            /**
             * artifact -> key function (GACE or GACEV is what makes sense primarily)
             */
            private final Function<Artifact, String> keyFunction;

            private final boolean checkAncestorPath;

            private CacheManager(Function<Artifact, String> keyFunction, boolean checkAncestorPath) {
                this.winners = new HashMap<>(256);
                this.winnerGAs = new HashMap<>(256);
                this.keyFunction = requireNonNull(keyFunction);
                this.checkAncestorPath = checkAncestorPath;
            }

            boolean isVersionConflict(DependencyNode node) {
                if (isRangeDependency(node)) {
                    // A version range can select a different version than one already seen. Resolve it so its
                    // dependencies are available to the conflict resolver.
                    return false;
                }

                String ga = keyFunction.apply(node.getArtifact());
                if (winnerGAs.containsKey(ga)) {
                    Artifact result = winnerGAs.get(ga);
                    return !node.getArtifact().getVersion().equals(result.getVersion());
                }

                return false;
            }

            void cacheWinner(DependencyNode node, List<DependencyNode> parents) {
                // The collector includes the resolved node when caching, but not when checking for a skip.
                int parentCount = parents.size();
                if (parentCount > 0 && parents.get(parentCount - 1) == node) {
                    parentCount--;
                }
                winners.put(
                        node.getArtifact(),
                        checkAncestorPath ? new ArrayList<>(parents.subList(0, parentCount)) : Collections.emptyList());
                // A range candidate is not a reliable winner for the versionless key.
                if (!isRangeDependency(node)) {
                    winnerGAs.put(keyFunction.apply(node.getArtifact()), node.getArtifact());
                }
            }

            boolean isDuplicate(DependencyNode node, List<DependencyNode> parents) {
                List<DependencyNode> winnerPath = winners.get(node.getArtifact());
                if (winnerPath == null) {
                    return false;
                }
                if (!checkAncestorPath) {
                    return true;
                }

                // An earlier occurrence on a different branch can disappear with a conflict loser
                // above it. On a pool cache miss, only skip when that occurrence shares the
                // current ancestry, so both remain reachable whenever the current path survives.
                if (winnerPath.size() > parents.size()) {
                    return false;
                }
                for (int i = 0; i < winnerPath.size(); i++) {
                    if (winnerPath.get(i) != parents.get(i)) {
                        return false;
                    }
                }
                return true;
            }

            private static boolean isRangeDependency(DependencyNode node) {
                return node.getVersionConstraint() != null
                        && node.getVersionConstraint().getRange() != null;
            }
        }

        private static final class CoordinateManager {
            private final Map<Integer, AtomicInteger> sequenceGen = new HashMap<>(256);

            /**
             * Dependency node -> Coordinate
             */
            private final Map<DependencyNode, Coordinate> coordinateMap = new HashMap<>(256);

            /**
             * Leftmost coordinate of given artifact
             */
            private final Map<Artifact, Coordinate> leftmostCoordinates = new HashMap<>(256);

            Coordinate getCoordinate(DependencyNode node) {
                return coordinateMap.get(node);
            }

            Coordinate createCoordinate(DependencyNode node, int depth) {
                int seq = sequenceGen
                        .computeIfAbsent(depth, k -> new AtomicInteger())
                        .incrementAndGet();
                Coordinate coordinate = new Coordinate(depth, seq);
                coordinateMap.put(node, coordinate);
                return coordinate;
            }

            void updateLeftmost(DependencyNode current) {
                leftmostCoordinates.put(current.getArtifact(), getCoordinate(current));
            }

            boolean isLeftmost(DependencyNode node, List<DependencyNode> parents) {
                Coordinate leftmost = leftmostCoordinates.get(node.getArtifact());
                if (leftmost != null && leftmost.depth <= parents.size()) {
                    DependencyNode sameLevelNode = parents.get(leftmost.depth - 1);
                    return getCoordinate(sameLevelNode).sequence < leftmost.sequence;
                }

                return false;
            }
        }

        private static final class Coordinate {
            int depth;
            int sequence;

            Coordinate(int depth, int sequence) {
                this.depth = depth;
                this.sequence = sequence;
            }

            @Override
            public String toString() {
                return "{" + "depth=" + depth + ", sequence=" + sequence + '}';
            }
        }
    }

    /**
     * Visible for testing.
     */
    static final class DependencyResolutionResult {
        DependencyNode current;
        boolean skippedAsVersionConflict; // omitted for conflict
        boolean skippedAsDuplicate; // omitted for duplicate, depth is deeper
        boolean resolve; // node to resolve (winner node)
        boolean forceResolution; // force resolving (duplicate node) for scope selection

        DependencyResolutionResult(DependencyNode current) {
            this.current = current;
        }

        boolean toResolve() {
            return resolve || forceResolution;
        }
    }
}
