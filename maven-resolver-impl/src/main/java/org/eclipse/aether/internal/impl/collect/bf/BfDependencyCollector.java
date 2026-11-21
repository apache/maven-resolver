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

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;

import java.io.Closeable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.RequestTrace;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.collection.CollectRequest;
import org.eclipse.aether.collection.DependencyCollectionException;
import org.eclipse.aether.collection.DependencyManager;
import org.eclipse.aether.collection.DependencySelector;
import org.eclipse.aether.collection.DependencyTraverser;
import org.eclipse.aether.collection.VersionFilter;
import org.eclipse.aether.graph.DefaultDependencyNode;
import org.eclipse.aether.graph.Dependency;
import org.eclipse.aether.graph.DependencyNode;
import org.eclipse.aether.impl.ArtifactDescriptorReader;
import org.eclipse.aether.impl.RemoteRepositoryManager;
import org.eclipse.aether.impl.VersionRangeResolver;
import org.eclipse.aether.internal.impl.collect.DataPool;
import org.eclipse.aether.internal.impl.collect.DefaultDependencyCollectionContext;
import org.eclipse.aether.internal.impl.collect.DefaultDependencyCollector;
import org.eclipse.aether.internal.impl.collect.DefaultVersionFilterContext;
import org.eclipse.aether.internal.impl.collect.DependencyCollectorDelegate;
import org.eclipse.aether.internal.impl.collect.PremanagedDependency;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.resolution.ArtifactDescriptorRequest;
import org.eclipse.aether.resolution.ArtifactDescriptorResult;
import org.eclipse.aether.resolution.VersionRangeRequest;
import org.eclipse.aether.resolution.VersionRangeResult;
import org.eclipse.aether.spi.artifact.decorator.ArtifactDecoratorFactory;
import org.eclipse.aether.util.ConfigUtils;
import org.eclipse.aether.util.artifact.ArtifactIdUtils;
import org.eclipse.aether.util.concurrency.SmartExecutor;
import org.eclipse.aether.util.concurrency.SmartExecutorUtils;
import org.eclipse.aether.util.graph.manager.DependencyManagerUtils;
import org.eclipse.aether.version.Version;

import static org.eclipse.aether.internal.impl.collect.DefaultDependencyCycle.find;

/**
 * Breadth-first {@link org.eclipse.aether.impl.DependencyCollector}
 *
 * @since 1.8.0
 */
@Singleton
@Named(BfDependencyCollector.NAME)
public class BfDependencyCollector extends DependencyCollectorDelegate {
    public static final String NAME = "bf";

    private static final String CONFIG_PROPS_PREFIX = DefaultDependencyCollector.CONFIG_PROPS_PREFIX + NAME + ".";

    /**
     * The key in the repository session's {@link RepositorySystemSession#getConfigProperties()
     * configuration properties} used to store a {@link String} flag controlling the resolver's skip mode.
     * Supported modes are "versioned" (default), "versionless" and "false" (to not use skipper). The first two modes
     * are defining "function" how to map artifact coordinates to (String) key while deciding "skip" logic.
     * The "versionless" uses {@code G:A:C:E} coordinate elements only (without version), while "versioned" uses
     * all {@code G:A:C:E:V} artifact coordinates.
     * <em>Important:</em> the "versionless" mode is deprecated, as it may silently omit the transitive dependencies
     * of the selected version; see {@link #VERSIONLESS_SKIPPER} for details.
     *
     * @since 1.8.0
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.String}
     * @configurationDefaultValue {@link #DEFAULT_SKIPPER}
     */
    public static final String CONFIG_PROP_SKIPPER = CONFIG_PROPS_PREFIX + "skipper";

    public static final String NONE_SKIPPER = "false";

    /**
     * The "versionless" skipper mode, that uses {@code G:A:C:E} keys.
     *
     * @deprecated The "versionless" skipper skips collecting the dependencies of an artifact when another version of
     * the same artifact was already collected nearer to the root (or at the same depth, but earlier), assuming that
     * the already collected version will win conflict resolution. This saves resolving the artifact descriptors of
     * the losing versions and their subtrees, but the assumption cannot be verified during collection, as conflict
     * resolution happens only after the whole graph is collected. When the assumption fails, the selected version
     * ends up in the resolved graph without its transitive dependencies, without any error or warning. It fails
     * when:
     * <ul>
     *     <li>the skipped dependency itself uses a version range (fixed for that case only, see
     *     <a href="https://github.com/apache/maven/issues/13430">apache/maven#13430</a>);</li>
     *     <li>a version range or an exact version requirement (like {@code [1.8.0]}) anywhere else in the graph
     *     excludes the already collected version, so a skipped version is selected instead (see
     *     <a href="https://github.com/apache/maven/issues/14155">apache/maven#14155</a>);</li>
     *     <li>any version selection strategy other than "nearest" is used.</li>
     * </ul>
     * Users cannot tell whether their build is affected, as the triggering ranges usually come from third party
     * POMs. The "versioned" mode ({@link #VERSIONED_SKIPPER}, the default) does not rely on this assumption: it
     * only skips exact duplicates (same {@code G:A:C:E:V}) and always resolves the leftmost occurrence, which is the
     * one conflict resolution selects. Use "versioned" instead; this mode will be removed in a future version.
     */
    @Deprecated
    public static final String VERSIONLESS_SKIPPER = "versionless";

    public static final String VERSIONED_SKIPPER = "versioned";

    /**
     * The default value for {@link #CONFIG_PROP_SKIPPER}, {@code "versioned"}.
     *
     * @since 1.8.0
     */
    public static final String DEFAULT_SKIPPER = VERSIONED_SKIPPER;

    /**
     * The count of threads to be used when collecting POMs in parallel.
     *
     * @since 1.9.0
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.Integer}
     * @configurationDefaultValue {@link #DEFAULT_THREADS}
     */
    public static final String CONFIG_PROP_THREADS = CONFIG_PROPS_PREFIX + "threads";

    /**
     * The default value for {@link #CONFIG_PROP_THREADS}, default value 5.
     *
     * @since 1.9.0
     */
    public static final int DEFAULT_THREADS = 5;

    @Inject
    public BfDependencyCollector(
            RemoteRepositoryManager remoteRepositoryManager,
            ArtifactDescriptorReader artifactDescriptorReader,
            VersionRangeResolver versionRangeResolver,
            Map<String, ArtifactDecoratorFactory> artifactDecoratorFactories) {
        super(remoteRepositoryManager, artifactDescriptorReader, versionRangeResolver, artifactDecoratorFactories);
    }

    @SuppressWarnings("checkstyle:parameternumber")
    @Override
    protected void doCollectDependencies(
            RepositorySystemSession session,
            RequestTrace trace,
            DataPool pool,
            DefaultDependencyCollectionContext context,
            DefaultVersionFilterContext versionContext,
            CollectRequest request,
            DependencyNode node,
            List<RemoteRepository> repositories,
            List<Dependency> dependencies,
            List<Dependency> managedDependencies,
            Results results)
            throws DependencyCollectionException {
        String skipperMode = ConfigUtils.getString(session, DEFAULT_SKIPPER, CONFIG_PROP_SKIPPER);
        Supplier<DependencyResolutionSkipper> skipperSupplier;
        if (NONE_SKIPPER.equals(skipperMode)) {
            logger.debug("Collector skip mode disabled");
            skipperSupplier = DependencyResolutionSkipper::neverSkipper;
        } else if (VERSIONLESS_SKIPPER.equals(skipperMode)) {
            logger.warn(
                    "Collector skip mode '{}' is deprecated and may omit transitive dependencies of the selected"
                            + " version; use '{}' (the default) instead",
                    skipperMode,
                    VERSIONED_SKIPPER);
            skipperSupplier = DependencyResolutionSkipper::defaultGACESkipper;
        } else if (VERSIONED_SKIPPER.equals(skipperMode)) {
            logger.debug("Collector skip mode enabled: {} (key function GACEV)", skipperMode);
            skipperSupplier = DependencyResolutionSkipper::defaultGACEVSkipper;
        } else {
            throw new IllegalArgumentException("Unknown skipper mode: " + skipperMode + "; known are "
                    + Arrays.asList(VERSIONLESS_SKIPPER, VERSIONED_SKIPPER, NONE_SKIPPER));
        }

        try (DependencyResolutionSkipper skipper = skipperSupplier.get();
                ParallelDescriptorResolver parallelDescriptorResolver =
                        new ParallelDescriptorResolver(SmartExecutorUtils.smartExecutor(
                                session,
                                null, // we don't know ahead of time; we want global executor
                                ConfigUtils.getInteger(session, DEFAULT_THREADS, CONFIG_PROP_THREADS),
                                getClass().getSimpleName() + "-"))) {
            Args args = new Args(session, pool, context, versionContext, request, skipper, parallelDescriptorResolver);

            DependencySelector rootDepSelector = session.getDependencySelector() != null
                    ? session.getDependencySelector().deriveChildSelector(context)
                    : null;
            DependencyManager rootDepManager = session.getDependencyManager() != null
                    ? session.getDependencyManager().deriveChildManager(context)
                    : null;
            DependencyTraverser rootDepTraverser = session.getDependencyTraverser() != null
                    ? session.getDependencyTraverser().deriveChildTraverser(context)
                    : null;
            VersionFilter rootVerFilter = session.getVersionFilter() != null
                    ? session.getVersionFilter().deriveChildFilter(context)
                    : null;

            List<DependencyNode> parents = Collections.singletonList(node);
            for (Dependency dependency : dependencies) {
                PremanagedDependency premanagedDependency =
                        PremanagedDependency.create(rootDepManager, dependency, false, args.premanagedState);
                Dependency managedDependency = premanagedDependency.getManagedDependency();

                // Dependency management must run before selection: selectors reason about the managed state.
                if (rootDepSelector != null && !rootDepSelector.selectDependency(managedDependency)) {
                    continue;
                }
                RequestTrace childTrace =
                        collectStepTrace(trace, args.request.getRequestContext(), parents, managedDependency);
                DependencyProcessingContext processingContext = new DependencyProcessingContext(
                        rootDepSelector,
                        rootDepManager,
                        rootDepTraverser,
                        rootVerFilter,
                        childTrace,
                        repositories,
                        managedDependencies,
                        parents,
                        dependency,
                        premanagedDependency);
                processingContext.withDependency(managedDependency);
                resolveArtifactDescriptorAsync(args, processingContext, results);
                args.dependencyProcessingQueue.add(processingContext);
            }

            while (!args.dependencyProcessingQueue.isEmpty()) {
                processDependency(
                        args, results, args.dependencyProcessingQueue.remove(), Collections.emptyList(), false);
            }

            if (args.interruptedException.get() != null) {
                // Thread.interrupted() cleared the flag when the interrupt was detected; restore it for the caller
                Thread.currentThread().interrupt();
                throw new DependencyCollectionException(
                        results.getResult(), "Collection interrupted", args.interruptedException.get());
            }
        }
    }

    @SuppressWarnings("checkstyle:parameternumber")
    private void processDependency(
            Args args,
            Results results,
            DependencyProcessingContext context,
            List<Artifact> relocations,
            boolean disableVersionManagement) {
        if (Thread.interrupted()) {
            args.interruptedException.set(new InterruptedException());
        }
        if (args.interruptedException.get() != null) {
            return;
        }
        Dependency dependency = context.dependency;
        PremanagedDependency preManaged = context.premanagedDependency;

        boolean noDescriptor = isLackingDescriptor(args.session, dependency.getArtifact());
        boolean traverse =
                !noDescriptor && (context.depTraverser == null || context.depTraverser.traverseDependency(dependency));

        Future<DescriptorResolutionResult> resolutionResultFuture = args.resolver.find(dependency.getArtifact());
        DescriptorResolutionResult resolutionResult;
        VersionRangeResult rangeResult;
        try {
            resolutionResult = resolutionResultFuture.get();
            rangeResult = resolutionResult.rangeResult;
        } catch (Exception e) {
            results.addException(dependency, e, context.parents);
            return;
        }

        Set<Version> versions = resolutionResult.descriptors.keySet();
        for (Version version : versions) {
            Artifact originalArtifact = dependency.getArtifact().setVersion(version.toString());
            Dependency d = dependency.setArtifact(originalArtifact);

            final ArtifactDescriptorResult descriptorResult = resolutionResult.descriptors.get(version);
            if (descriptorResult != null) {
                d = d.setArtifact(descriptorResult.getArtifact());

                int cycleEntry = find(context.parents, d.getArtifact());
                if (cycleEntry >= 0) {
                    results.addCycle(context.parents, cycleEntry, d);
                    DependencyNode cycleNode = context.parents.get(cycleEntry);
                    if (cycleNode.getDependency() != null) {
                        DefaultDependencyNode child = createDependencyNode(
                                relocations, preManaged, rangeResult, version, d, descriptorResult, cycleNode);
                        context.getParent().getChildren().add(child);
                        continue;
                    }
                }

                if (!descriptorResult.getRelocations().isEmpty()) {
                    boolean disableVersionManagementSubsequently = originalArtifact
                                    .getGroupId()
                                    .equals(d.getArtifact().getGroupId())
                            && originalArtifact
                                    .getArtifactId()
                                    .equals(d.getArtifact().getArtifactId());

                    PremanagedDependency premanagedDependency = PremanagedDependency.create(
                            context.depManager, d, disableVersionManagementSubsequently, args.premanagedState);
                    Dependency managedDependency = premanagedDependency.getManagedDependency();

                    // Dependency management must run before selection: selectors reason about the managed state.
                    if (context.depSelector == null || context.depSelector.selectDependency(managedDependency)) {
                        DependencyProcessingContext relocatedContext = new DependencyProcessingContext(
                                context.depSelector,
                                context.depManager,
                                context.depTraverser,
                                context.verFilter,
                                context.trace,
                                context.repositories,
                                descriptorResult.getManagedDependencies(),
                                context.parents,
                                d,
                                premanagedDependency);

                        relocatedContext.withDependency(managedDependency);
                        resolveArtifactDescriptorAsync(args, relocatedContext, results);
                        processDependency(
                                args,
                                results,
                                relocatedContext,
                                descriptorResult.getRelocations(),
                                disableVersionManagementSubsequently);
                    }
                    continue;
                } else {
                    d = args.pool.intern(d.setArtifact(args.pool.intern(d.getArtifact())));

                    List<RemoteRepository> repos =
                            getRemoteRepositories(rangeResult.getRepository(version), context.repositories);

                    DefaultDependencyNode child = createDependencyNode(
                            relocations,
                            preManaged,
                            rangeResult,
                            version,
                            d,
                            descriptorResult.getAliases(),
                            repos,
                            args.request.getRequestContext());

                    context.getParent().getChildren().add(child);

                    boolean recurse =
                            traverse && !descriptorResult.getDependencies().isEmpty();
                    DependencyProcessingContext parentContext = context.withDependency(d);
                    if (recurse) {
                        doRecurse(args, parentContext, descriptorResult, child, results, disableVersionManagement);
                    } else if (!args.skipper.skipResolution(child, parentContext.parents)) {
                        List<DependencyNode> parents = new ArrayList<>(parentContext.parents.size() + 1);
                        parents.addAll(parentContext.parents);
                        parents.add(child);
                        args.skipper.cache(child, parents);
                    }
                }
            } else {
                List<RemoteRepository> repos =
                        getRemoteRepositories(rangeResult.getRepository(version), context.repositories);
                DefaultDependencyNode child = createDependencyNode(
                        relocations,
                        preManaged,
                        rangeResult,
                        version,
                        d,
                        null,
                        repos,
                        args.request.getRequestContext());
                context.getParent().getChildren().add(child);
            }
        }
    }

    @SuppressWarnings("checkstyle:parameternumber")
    private void doRecurse(
            Args args,
            DependencyProcessingContext parentContext,
            ArtifactDescriptorResult descriptorResult,
            DefaultDependencyNode child,
            Results results,
            boolean disableVersionManagement) {
        DefaultDependencyCollectionContext context = args.collectionContext.get();
        args.collectionContext.compareAndSet(
                context, context.set(parentContext.dependency, descriptorResult.getManagedDependencies()));
        context = args.collectionContext.get();

        DependencySelector childSelector =
                parentContext.depSelector != null ? parentContext.depSelector.deriveChildSelector(context) : null;
        DependencyTraverser childTraverser =
                parentContext.depTraverser != null ? parentContext.depTraverser.deriveChildTraverser(context) : null;
        VersionFilter childFilter =
                parentContext.verFilter != null ? parentContext.verFilter.deriveChildFilter(context) : null;

        final List<RemoteRepository> childRepos = args.ignoreRepos
                ? parentContext.repositories
                : remoteRepositoryManager.aggregateRepositories(
                        args.session, parentContext.repositories, descriptorResult.getRepositories(), true, true);

        // Optimization: try pool cache with the parent manager as a speculative key BEFORE
        // calling deriveChildManager. When deriveChildManager returns `this` (the common case —
        // no new management data at this depth), the parent manager IS the child manager, so
        // this speculative key matches any previously stored entry. On pool hit, we skip
        // deriveChildManager entirely, saving even the memoization cache lookup.
        Object speculativeKey = args.pool.toKey(
                parentContext.dependency.getArtifact(),
                childRepos,
                childSelector,
                parentContext.depManager,
                childTraverser,
                childFilter);
        List<DependencyNode> children = args.pool.getChildren(speculativeKey);
        if (children != null) {
            child.setChildren(children);
            return;
        }

        // Speculative miss — compute the actual derived manager
        DependencyManager childManager =
                parentContext.depManager != null ? parentContext.depManager.deriveChildManager(context) : null;

        Object key;
        if (childManager == parentContext.depManager) {
            // Manager unchanged — speculative key was correct, already checked and missed
            key = speculativeKey;
        } else {
            // Manager changed — recompute key and check pool again with the correct manager
            key = args.pool.toKey(
                    parentContext.dependency.getArtifact(),
                    childRepos,
                    childSelector,
                    childManager,
                    childTraverser,
                    childFilter);
            children = args.pool.getChildren(key);
            if (children != null) {
                child.setChildren(children);
                return;
            }
        }

        // True cache miss — do full resolution
        boolean skipResolution = args.skipper.skipResolution(child, parentContext.parents);
        if (!skipResolution) {
            List<DependencyNode> parents = new ArrayList<>(parentContext.parents.size() + 1);
            parents.addAll(parentContext.parents);
            parents.add(child);
            for (Dependency dependency : descriptorResult.getDependencies()) {
                PremanagedDependency premanagedDependency = PremanagedDependency.create(
                        childManager, dependency, disableVersionManagement, args.premanagedState);
                Dependency managedDependency = premanagedDependency.getManagedDependency();

                // Dependency management must run before selection: selectors reason about the managed state.
                if (childSelector != null && !childSelector.selectDependency(managedDependency)) {
                    continue;
                }
                RequestTrace childTrace = collectStepTrace(
                        parentContext.trace, args.request.getRequestContext(), parents, managedDependency);
                DependencyProcessingContext processingContext = new DependencyProcessingContext(
                        childSelector,
                        childManager,
                        childTraverser,
                        childFilter,
                        childTrace,
                        childRepos,
                        descriptorResult.getManagedDependencies(),
                        parents,
                        dependency,
                        premanagedDependency);
                // resolve descriptors ahead for managed dependency
                processingContext.withDependency(managedDependency);
                resolveArtifactDescriptorAsync(args, processingContext, results);
                args.dependencyProcessingQueue.add(processingContext);
            }
            args.pool.putChildren(key, child.getChildren());
            args.skipper.cache(child, parents);
        }
    }

    private void resolveArtifactDescriptorAsync(Args args, DependencyProcessingContext context, Results results) {
        Dependency dependency = context.dependency;
        args.resolver.resolveDescriptors(dependency.getArtifact(), () -> {
            VersionRangeRequest rangeRequest = createVersionRangeRequest(
                    args.request.getRequestContext(), context.trace, context.repositories, dependency);
            VersionRangeResult rangeResult = cachedResolveRangeResult(rangeRequest, args.pool, args.session);
            List<? extends Version> versions =
                    filterVersions(dependency, rangeResult, context.verFilter, args.versionContext);

            // resolve newer version first to maximize benefits of skipper
            Collections.reverse(versions);

            Map<Version, ArtifactDescriptorResult> descriptors = new ConcurrentHashMap<>(versions.size());
            Stream<? extends Version> stream = versions.size() > 1 ? versions.parallelStream() : versions.stream();
            stream.forEach(version -> Optional.ofNullable(
                            resolveDescriptorForVersion(args, context, results, dependency, version))
                    .ifPresent(r -> descriptors.put(version, r)));

            DescriptorResolutionResult resolutionResult =
                    new DescriptorResolutionResult(dependency.getArtifact(), rangeResult);
            // keep original sequence
            versions.forEach(version -> resolutionResult.descriptors.put(version, descriptors.get(version)));
            // populate for versions in version range
            resolutionResult.flatten().forEach(dr -> args.resolver.cacheVersionRangeDescriptor(dr.artifact, dr));

            return resolutionResult;
        });
    }

    private ArtifactDescriptorResult resolveDescriptorForVersion(
            Args args, DependencyProcessingContext context, Results results, Dependency dependency, Version version) {
        Artifact original = dependency.getArtifact();
        Artifact newArtifact = original.setVersion(version.toString());
        Dependency newDependency =
                new Dependency(newArtifact, dependency.getScope(), dependency.isOptional(), dependency.getExclusions());
        DependencyProcessingContext newContext = context.copy();

        ArtifactDescriptorRequest descriptorRequest = createArtifactDescriptorRequest(
                args.request.getRequestContext(), context.trace, newContext.repositories, newDependency);
        return isLackingDescriptor(args.session, newArtifact)
                ? new ArtifactDescriptorResult(descriptorRequest)
                : resolveCachedArtifactDescriptor(
                        args.pool,
                        descriptorRequest,
                        args.session,
                        newContext.withDependency(newDependency).dependency,
                        results,
                        context.parents);
    }

    static class ParallelDescriptorResolver implements Closeable {
        private final SmartExecutor smartExecutor;

        /**
         * Artifact ID -> Future of DescriptorResolutionResult
         */
        private final Map<String, Future<DescriptorResolutionResult>> results = new ConcurrentHashMap<>(256);

        ParallelDescriptorResolver(SmartExecutor smartExecutor) {
            this.smartExecutor = smartExecutor;
        }

        void resolveDescriptors(Artifact artifact, Callable<DescriptorResolutionResult> callable) {
            results.computeIfAbsent(ArtifactIdUtils.toId(artifact), key -> smartExecutor.submit(callable));
        }

        void cacheVersionRangeDescriptor(Artifact artifact, DescriptorResolutionResult resolutionResult) {
            results.computeIfAbsent(
                    ArtifactIdUtils.toId(artifact), key -> CompletableFuture.completedFuture(resolutionResult));
        }

        Future<DescriptorResolutionResult> find(Artifact artifact) {
            return results.get(ArtifactIdUtils.toId(artifact));
        }

        @Override
        public void close() {
            smartExecutor.close();
        }
    }

    static class DescriptorResolutionResult {
        Artifact artifact;

        VersionRangeResult rangeResult;

        Map<Version, ArtifactDescriptorResult> descriptors;

        DescriptorResolutionResult(Artifact artifact, VersionRangeResult rangeResult) {
            this.artifact = artifact;
            this.rangeResult = rangeResult;
            this.descriptors = new LinkedHashMap<>(rangeResult.getVersions().size());
        }

        DescriptorResolutionResult(
                VersionRangeResult rangeResult, Version version, ArtifactDescriptorResult descriptor) {
            // NOTE: In case of A1 -> A2 relocation this happens:
            // ArtifactDescriptorResult read by ArtifactDescriptorResultReader for A1
            // will return instance that will have artifact = A2 (as RelocatedArtifact).
            // So to properly "key" this instance, we need to use "originally requested" A1 instead!
            // In short:
            // ArtifactDescriptorRequest.artifact != ArtifactDescriptorResult.artifact WHEN relocation in play
            // otherwise (no relocation), they are EQUAL.
            this(descriptor.getRequest().getArtifact(), rangeResult);
            this.descriptors.put(version, descriptor);
        }

        List<DescriptorResolutionResult> flatten() {
            if (descriptors.size() > 1) {
                return descriptors.entrySet().stream()
                        .map(e -> new DescriptorResolutionResult(rangeResult, e.getKey(), e.getValue()))
                        .collect(Collectors.toList());
            } else {
                return Collections.emptyList();
            }
        }
    }

    static class Args {

        final RepositorySystemSession session;

        final boolean ignoreRepos;

        final boolean premanagedState;

        final DataPool pool;

        final Queue<DependencyProcessingContext> dependencyProcessingQueue = new ArrayDeque<>(128);

        final AtomicReference<DefaultDependencyCollectionContext> collectionContext;

        final DefaultVersionFilterContext versionContext;

        final CollectRequest request;

        final DependencyResolutionSkipper skipper;

        final ParallelDescriptorResolver resolver;

        final AtomicReference<InterruptedException> interruptedException;

        Args(
                RepositorySystemSession session,
                DataPool pool,
                DefaultDependencyCollectionContext collectionContext,
                DefaultVersionFilterContext versionContext,
                CollectRequest request,
                DependencyResolutionSkipper skipper,
                ParallelDescriptorResolver resolver) {
            this.session = session;
            this.request = request;
            this.ignoreRepos = session.isIgnoreArtifactDescriptorRepositories();
            this.premanagedState = ConfigUtils.getBoolean(session, false, DependencyManagerUtils.CONFIG_PROP_VERBOSE);
            this.pool = pool;
            this.collectionContext = new AtomicReference<>(collectionContext);
            this.versionContext = versionContext;
            this.skipper = skipper;
            this.resolver = resolver;
            this.interruptedException = new AtomicReference<>(null);
        }
    }
}
