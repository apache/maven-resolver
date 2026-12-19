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
package org.eclipse.aether.spi.resolution;

import java.util.Collection;

import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.resolution.ArtifactRequest;

/**
 * Artifact resolver pre-resolution processor component, is able to hook into resolver and make it resolve extra
 * artifacts (like signatures) together with caller-provided ones, without affecting the caller.
 *
 * @since 2.0.28
 */
public interface ArtifactResolverPreProcessor {
    /**
     * Returns extra requests to resolve together with the caller-provided requests. Extra requests are locked,
     * resolved and post-processed (see {@link ArtifactResolverPostProcessor}) like any other request, but their
     * results are not returned to the caller, and their failure does not fail the resolution. Extra requests for
     * artifacts already requested (by caller or other pre-processors) are ignored.
     * <p>
     * This method is invoked before resolution, so implementations do not know where the caller-provided
     * artifacts will resolve from (e.g. workspace); they should skip artifacts they do not want extras for, as
     * every extra request may cause remote access. Setting {@link ArtifactRequest#setTrace(org.eclipse.aether.RequestTrace)}
     * on extra requests to a child of the originating request trace is recommended.
     * <p>
     * The implementations must be aware that this call may be "hot", so it directly affects the performance of
     * resolver in general. Same as with {@link ArtifactResolverPostProcessor}, this method is invoked unguarded: any
     * exception thrown by it propagates to the caller and fails the resolution.
     *
     * @param session the repository system session, never {@code null}
     * @param artifactRequests the caller-provided requests (unmodifiable view, the requests must not be modified
     *                         either), never {@code null}
     * @return the extra requests to resolve, never {@code null}, may be empty
     */
    Collection<ArtifactRequest> preProcessExtraRequests(
            RepositorySystemSession session, Collection<? extends ArtifactRequest> artifactRequests);
}
