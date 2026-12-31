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
package org.apache.maven.resolver.examples;

import java.net.URI;
import java.nio.file.Files;
import java.util.Collections;

import org.apache.maven.resolver.examples.util.Booter;
import org.eclipse.aether.RepositorySystem;
import org.eclipse.aether.RepositorySystemSession.CloseableSession;
import org.eclipse.aether.metadata.DefaultMetadata;
import org.eclipse.aether.metadata.Metadata;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.resolution.MetadataRequest;
import org.eclipse.aether.resolution.MetadataResult;

/**
 * Shows how to download any resource using Resolver.
 */
public class DownloadAnyResource {

    /**
     * Main.
     * @param args
     * @throws Exception
     */
    public static void main(String[] args) throws Exception {
        System.out.println("------------------------------------------------------------");
        System.out.println(DownloadAnyResource.class.getSimpleName());

        try (RepositorySystem system = Booter.newRepositorySystem(Booter.selectFactory(args));
                CloseableSession session = Booter.newRepositorySystemSession(system, Booter.selectFs(args))
                        .build()) {

            // the resource we want to download with all the settings of Maven transport applied
            String url = "https://downloads.apache.org/maven/KEYS";
            URI uri = new URI(url);

            // type must not start with "/", so we cut it
            Metadata resource = new DefaultMetadata(uri.getPath().substring(1), Metadata.Nature.RELEASE_OR_SNAPSHOT);
            MetadataRequest request = new MetadataRequest();
            request.setRepository(new RemoteRepository.Builder(
                            "whatever-or-configurable-if-auth-needed",
                            "default",
                            uri.getScheme() + "://" + uri.getAuthority())
                    .build());
            request.setMetadata(resource);
            request.setRequestContext("demo");

            MetadataResult result = system.resolveMetadata(session, Collections.singleton(request))
                    .get(0);

            // content via result.metadata.path/file
            System.out.println(Files.readString(result.getMetadata().getPath()));

            // IMPORTANT: resource landed is local repository; make sure you clean up if needed, or just let caching
            // apply
        }
    }
}
