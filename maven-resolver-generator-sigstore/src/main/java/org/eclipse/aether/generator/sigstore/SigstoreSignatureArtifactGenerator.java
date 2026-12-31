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
package org.eclipse.aether.generator.sigstore;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.cert.X509Certificate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

import dev.sigstore.KeylessSigner;
import dev.sigstore.KeylessSignerException;
import dev.sigstore.bundle.Bundle;
import dev.sigstore.encryption.certificates.Certificates;
import dev.sigstore.trustroot.SigstoreConfigurationException;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.generator.sigstore.internal.FulcioOidHelper;
import org.eclipse.aether.spi.artifact.generator.ArtifactGenerator;
import org.eclipse.aether.spi.io.PathProcessor;
import org.eclipse.aether.util.artifact.SubArtifact;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class SigstoreSignatureArtifactGenerator implements ArtifactGenerator {
    private static final String ARTIFACT_EXTENSION = ".sigstore.json";
    private final Logger logger = LoggerFactory.getLogger(getClass());
    private final PathProcessor pathProcessor;
    private final List<Artifact> artifacts;
    private final Predicate<Artifact> signableArtifactPredicate;
    private final boolean publicStaging;
    private final List<Path> signatureTempFiles;
    private final AtomicBoolean closed;

    SigstoreSignatureArtifactGenerator(
            PathProcessor pathProcessor,
            Collection<Artifact> artifacts,
            Predicate<Artifact> signableArtifactPredicate,
            boolean publicStaging) {
        this.pathProcessor = pathProcessor;
        this.artifacts = new ArrayList<>(artifacts);
        this.signableArtifactPredicate = signableArtifactPredicate;
        this.publicStaging = publicStaging;
        this.signatureTempFiles = new ArrayList<>();
        this.closed = new AtomicBoolean(false);
        logger.debug("Created sigstore generator (publicStaging={})", publicStaging);
    }

    @Override
    public String generatorId() {
        return SigstoreSignatureArtifactGeneratorFactory.NAME;
    }

    @Override
    public synchronized Collection<? extends Artifact> generate(Collection<? extends Artifact> generatedArtifacts) {
        if (closed.get()) {
            throw new IllegalStateException("generator " + generatorId() + " is closed");
        }
        try {
            artifacts.addAll(generatedArtifacts);

            // Determine, per artifact, which signable artifacts still need a signature. A pre-existing signature
            // skips only the artifact it covers; it must not disable signing of the whole artifact set, which
            // would silently publish partially unsigned releases.
            ArrayList<Artifact> artifactsToSign = new ArrayList<>();
            for (Artifact artifact : artifacts) {
                if (isSignatureArtifact(artifact)) {
                    continue; // never sign a signature
                }
                if (!signableArtifactPredicate.test(artifact)) {
                    continue;
                }
                if (hasSignature(artifact)) {
                    logger.debug("Sigstore signature already present for {}, not signing it again", artifact);
                    continue;
                }
                artifactsToSign.add(artifact);
            }
            if (artifactsToSign.isEmpty()) {
                logger.debug("Sigstore signatures are present for all signable artifacts, nothing to sign");
                return Collections.emptyList();
            }
            if (artifacts.stream().anyMatch(this::isSignatureArtifact)) {
                logger.info(
                        "Sigstore signatures are present for some artifacts only; signing the remaining {} artifact(s)",
                        artifactsToSign.size());
            }

            // sign relevant artifacts
            ArrayList<Artifact> result = new ArrayList<>();
            ClassLoader originalClassLoader = Thread.currentThread().getContextClassLoader();
            Thread.currentThread().setContextClassLoader(KeylessSigner.class.getClassLoader());
            try (KeylessSigner signer = publicStaging
                    ? KeylessSigner.builder().sigstoreStagingDefaults().build()
                    : KeylessSigner.builder().sigstorePublicDefaults().build()) {
                for (Artifact artifact : artifactsToSign) {
                    Path fileToSign = onDefaultFileSystem(artifact.getPath());
                    Path signatureTempFile = Files.createTempFile("signer-sigstore", "tmp");
                    signatureTempFiles.add(signatureTempFile);

                    logger.debug("Signing " + artifact);
                    long start = System.currentTimeMillis();
                    Bundle bundle = signer.signFile(fileToSign);

                    X509Certificate cert = (X509Certificate)
                            bundle.getCertPath().getCertificates().get(0);
                    long durationMinutes = Certificates.validity(cert, ChronoUnit.MINUTES);

                    logger.debug("  Fulcio certificate (valid for "
                            + durationMinutes
                            + " m) obtained for "
                            + cert.getSubjectAlternativeNames()
                                    .iterator()
                                    .next()
                                    .get(1)
                            + " (by "
                            + FulcioOidHelper.getIssuerV2(cert)
                            + " IdP)");

                    pathProcessor.write(signatureTempFile, bundle.toJson());

                    long duration = System.currentTimeMillis() - start;
                    logger.debug("  > Rekor entry "
                            + bundle.getEntries().get(0).getLogIndex()
                            + " obtained in "
                            + duration
                            + " ms, saved to "
                            + signatureTempFile);

                    result.add(new SubArtifact(
                            artifact,
                            artifact.getClassifier(),
                            artifact.getExtension() + ARTIFACT_EXTENSION,
                            signatureTempFile.toFile()));
                }
            } finally {
                Thread.currentThread().setContextClassLoader(originalClassLoader);
            }
            logger.info("Signed {} artifacts with Sigstore", result.size());
            return result;
        } catch (SigstoreConfigurationException e) {
            throw new IllegalArgumentException("Configuration problem", e);
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("Preparation problem", e);
        } catch (KeylessSignerException e) {
            throw new IllegalStateException("Processing problem", e);
        } catch (IOException e) {
            throw new UncheckedIOException("IO problem", e);
        }
    }

    /**
     * Returns a path on the default file system with the content of the given path: the path itself if it is on the
     * default file system, otherwise a temporary copy that is deleted when this generator is closed. This is needed
     * because {@link KeylessSigner#signFile(Path)} reads the file with {@link Path#toFile()}, which is supported only
     * on the default file system.
     */
    Path onDefaultFileSystem(Path path) throws IOException {
        if (path.getFileSystem() == FileSystems.getDefault()) {
            return path;
        }
        Path copy = Files.createTempFile("signer-sigstore", "tmp");
        signatureTempFiles.add(copy);
        Files.copy(path, copy, StandardCopyOption.REPLACE_EXISTING);
        return copy;
    }

    private boolean isSignatureArtifact(Artifact artifact) {
        return artifact.getExtension().endsWith(ARTIFACT_EXTENSION);
    }

    private boolean hasSignature(Artifact artifact) {
        String signatureExtension = artifact.getExtension() + ARTIFACT_EXTENSION;
        return artifacts.stream()
                .anyMatch(a -> a.getExtension().equals(signatureExtension)
                        && a.getClassifier().equals(artifact.getClassifier())
                        && a.getArtifactId().equals(artifact.getArtifactId())
                        && a.getGroupId().equals(artifact.getGroupId())
                        && a.getVersion().equals(artifact.getVersion()));
    }

    @Override
    public synchronized void close() {
        if (closed.compareAndSet(false, true)) {
            signatureTempFiles.forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    p.toFile().deleteOnExit();
                }
            });
        }
    }
}
