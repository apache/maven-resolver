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
package org.eclipse.aether.impl;

import org.eclipse.aether.RepositorySystem;
import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.resolution.VersionRequest;
import org.eclipse.aether.resolution.VersionResolutionException;
import org.eclipse.aether.resolution.VersionResult;

import static java.util.Objects.requireNonNull;

/**
 * Evaluates artifact meta/pseudo versions. Resolver does not implement this component: the integrating application,
 * such as Maven, provides it.
 *
 * @provisional This type is provisional and can be changed, moved or removed without prior notice.
 */
public interface VersionResolver {

    /**
     * Tells whether the version of the artifact is a meta version, that is a version that
     * {@link #resolveVersion(RepositorySystemSession, VersionRequest)} turns into a concrete version, possibly by
     * reading metadata from the remote repositories. A version range is not a meta version: version ranges are
     * expanded by {@link VersionRangeResolver}.
     * <p>
     * The caller may skip {@link #resolveVersion(RepositorySystemSession, VersionRequest)} when this method returns
     * {@code false}, so an implementation must return {@code false} only for a version that
     * {@link #resolveVersion(RepositorySystemSession, VersionRequest)} returns unchanged, with no repository and
     * without reading any repository. Returning {@code true} is always safe; it only costs performance. An
     * implementation that supports other meta versions must override this method. Blank versions are not meta
     * versions; callers must handle them on their own.
     * <p>
     * The default implementation follows the Maven conventions: unresolved {@code SNAPSHOT} versions and the two
     * meta versions {@code RELEASE} and {@code LATEST} are reported as meta versions.
     *
     * @param artifact The artifact, must not be {@code null}.
     * @return {@code true} if the version of the artifact may need resolution, {@code false} if
     *         {@link #resolveVersion(RepositorySystemSession, VersionRequest)} returns it unchanged.
     * @since 2.0.27
     */
    default boolean isMetaVersioned(Artifact artifact) {
        requireNonNull(artifact);
        String version = artifact.getVersion();
        return version.endsWith("SNAPSHOT") || "RELEASE".equals(version) || "LATEST".equals(version);
    }

    /**
     * Resolves an artifact's meta version (if any) to a concrete version. For example, resolves "1.0-SNAPSHOT" to
     * "1.0-20090208.132618-23" or "RELEASE"/"LATEST" to "2.0".
     *
     * @param session The repository session, must not be {@code null}.
     * @param request The version request, must not be {@code null}
     * @return The version result, never {@code null}.
     * @throws VersionResolutionException If the metaversion could not be resolved.
     * @see RepositorySystem#resolveVersion(RepositorySystemSession, VersionRequest)
     */
    VersionResult resolveVersion(RepositorySystemSession session, VersionRequest request)
            throws VersionResolutionException;
}
