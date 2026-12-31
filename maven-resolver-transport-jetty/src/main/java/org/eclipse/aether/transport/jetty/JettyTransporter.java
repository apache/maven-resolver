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
package org.eclipse.aether.transport.jetty;

import javax.net.ssl.SSLContext;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.regex.Matcher;

import org.eclipse.aether.ConfigurationProperties;
import org.eclipse.aether.ConfigurationProperties.HttpVersion;
import org.eclipse.aether.ConfigurationProperties.RedirectMode;
import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.repository.AuthenticationContext;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.spi.connector.transport.AbstractTransporter;
import org.eclipse.aether.spi.connector.transport.GetTask;
import org.eclipse.aether.spi.connector.transport.PeekTask;
import org.eclipse.aether.spi.connector.transport.PutTask;
import org.eclipse.aether.spi.connector.transport.TransportTask;
import org.eclipse.aether.spi.connector.transport.http.ChecksumExtractor;
import org.eclipse.aether.spi.connector.transport.http.HttpTransportPropertiesBuilder;
import org.eclipse.aether.spi.connector.transport.http.HttpTransporter;
import org.eclipse.aether.spi.connector.transport.http.HttpTransporterException;
import org.eclipse.aether.spi.io.PathProcessor;
import org.eclipse.aether.transfer.HttpTransportProperty;
import org.eclipse.aether.transfer.NoTransporterException;
import org.eclipse.aether.transfer.TransferCancelledException;
import org.eclipse.aether.transfer.TransferEvent;
import org.eclipse.aether.util.ConfigUtils;
import org.eclipse.aether.util.connector.transport.http.HttpRequestSigner;
import org.eclipse.aether.util.connector.transport.http.HttpTransporterUtils;
import org.eclipse.jetty.client.Authentication;
import org.eclipse.jetty.client.BasicAuthentication;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.HttpProxy;
import org.eclipse.jetty.client.InputStreamResponseListener;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.Response;
import org.eclipse.jetty.client.transport.HttpClientConnectionFactory;
import org.eclipse.jetty.client.transport.HttpClientTransportDynamic;
import org.eclipse.jetty.http.HttpField;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http2.client.HTTP2Client;
import org.eclipse.jetty.http2.client.transport.ClientConnectionFactoryOverHTTP2;
import org.eclipse.jetty.http3.client.HTTP3Client;
import org.eclipse.jetty.http3.client.HTTP3ClientQuicConfiguration;
import org.eclipse.jetty.http3.client.transport.ClientConnectionFactoryOverHTTP3;
import org.eclipse.jetty.io.ClientConnectionFactory;
import org.eclipse.jetty.io.ClientConnector;
import org.eclipse.jetty.io.EndPoint.SslSessionData;
import org.eclipse.jetty.quic.quiche.client.QuicheClientQuicConfiguration;
import org.eclipse.jetty.quic.quiche.client.QuicheTransport;
import org.eclipse.jetty.util.Attributes;
import org.eclipse.jetty.util.ssl.SslContextFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.eclipse.aether.spi.connector.transport.http.HttpConstants.ACCEPT_ENCODING;
import static org.eclipse.aether.spi.connector.transport.http.HttpConstants.CONTENT_LENGTH;
import static org.eclipse.aether.spi.connector.transport.http.HttpConstants.CONTENT_RANGE;
import static org.eclipse.aether.spi.connector.transport.http.HttpConstants.CONTENT_RANGE_PATTERN;
import static org.eclipse.aether.spi.connector.transport.http.HttpConstants.IF_UNMODIFIED_SINCE;
import static org.eclipse.aether.spi.connector.transport.http.HttpConstants.LAST_MODIFIED;
import static org.eclipse.aether.spi.connector.transport.http.HttpConstants.MULTIPLE_CHOICES;
import static org.eclipse.aether.spi.connector.transport.http.HttpConstants.PRECONDITION_FAILED;
import static org.eclipse.aether.spi.connector.transport.http.HttpConstants.RANGE;
import static org.eclipse.aether.spi.connector.transport.http.HttpConstants.USER_AGENT;

/**
 * A transporter for HTTP/HTTPS.
 *
 * @since 2.0.0
 */
final class JettyTransporter extends AbstractTransporter implements HttpTransporter {
    private static final Logger LOGGER = LoggerFactory.getLogger(JettyTransporter.class);

    private static final long MODIFICATION_THRESHOLD = 60L * 1000L;

    private final RepositorySystemSession session;

    private final RemoteRepository repository;

    private final ChecksumExtractor checksumExtractor;

    private final PathProcessor pathProcessor;

    private final URI baseUri;

    private final HttpClient client;

    private final int connectTimeout;

    private final int requestTimeout;

    private final JettyRetryHandler retryHandler;

    private final Map<String, String> headers;

    private final boolean preemptiveAuth;

    private final boolean preemptivePutAuth;

    private final HttpRequestSigner requestSigner;

    private final boolean sendRfc9457Accept;

    private final boolean insecure;

    private final AtomicReference<BasicAuthentication.BasicResult> basicServerAuthenticationResult;

    private final AtomicReference<BasicAuthentication.BasicResult> basicProxyAuthenticationResult;

    JettyTransporter(
            RepositorySystemSession session,
            RemoteRepository repository,
            ChecksumExtractor checksumExtractor,
            PathProcessor pathProcessor)
            throws NoTransporterException {
        this.session = session;
        this.repository = repository;
        this.checksumExtractor = checksumExtractor;
        this.pathProcessor = pathProcessor;
        try {
            this.baseUri = HttpTransporterUtils.getBaseUri(repository);
        } catch (URISyntaxException e) {
            throw new NoTransporterException(repository, e.getMessage(), e);
        }

        HashMap<String, String> headers = new HashMap<>();
        String userAgent = HttpTransporterUtils.getUserAgent(session, repository);
        if (userAgent != null) {
            headers.put(USER_AGENT, userAgent);
        }
        Map<String, String> configuredHeaders = HttpTransporterUtils.getHttpHeaders(session, repository);
        if (configuredHeaders != null) {
            headers.putAll(configuredHeaders);
        }

        this.headers = headers;

        this.connectTimeout = HttpTransporterUtils.getHttpConnectTimeout(session, repository);
        this.requestTimeout = HttpTransporterUtils.getHttpRequestTimeout(session, repository);
        this.retryHandler = new JettyRetryHandler(session, repository);
        this.preemptiveAuth = HttpTransporterUtils.isHttpPreemptiveAuth(session, repository);
        this.preemptivePutAuth = HttpTransporterUtils.isHttpPreemptivePutAuth(session, repository);
        this.sendRfc9457Accept = HttpTransporterUtils.isHttpSendRfc9457Accept(session, repository);
        final String httpsSecurityMode = HttpTransporterUtils.getHttpsSecurityMode(session, repository);
        this.insecure = ConfigurationProperties.HTTPS_SECURITY_MODE_INSECURE.equals(httpsSecurityMode);

        this.basicServerAuthenticationResult = new AtomicReference<>(null);
        this.basicProxyAuthenticationResult = new AtomicReference<>(null);
        // with a request signer the repository credentials are signing keys, not HTTP authentication
        HttpRequestSigner signer = HttpTransporterUtils.getHttpRequestSigner(session, repository);
        boolean created = false;
        try {
            this.requestSigner = signer;
            if (signer != null && "http".equalsIgnoreCase(repository.getProtocol())) {
                LOGGER.warn(
                        "Signing requests to repository {} over plain HTTP: the signature cannot leak the secret key,"
                                + " but the request and any session token can be read and replayed in transit",
                        repository.getId());
            }
            this.client = createClient();
            created = true;
        } finally {
            if (!created && signer != null) {
                // a transporter that failed to construct is never closed
                signer.close();
            }
        }
    }

    private void mayApplyPreemptiveAuth(Request request) {
        if (basicServerAuthenticationResult.get() != null) {
            basicServerAuthenticationResult.get().apply(request);
        }
        if (basicProxyAuthenticationResult.get() != null) {
            basicProxyAuthenticationResult.get().apply(request);
        }
    }

    private URI resolve(TransportTask task) {
        return baseUri.resolve(task.getLocation());
    }

    /**
     * Logs that the request is sent again right away, after the given attempt failed without a (retriable) response.
     */
    private void logImmediateRetry(Request request, int attempt, Throwable failure) {
        HttpTransporter.logImmediateRetry(
                LOGGER, request.getMethod(), request.getURI(), attempt, retryHandler.getRetryCount() + 1, failure);
    }

    /**
     * Logs and waits until the request is sent again, after the given attempt got a retriable response.
     */
    private void waitBeforeRetry(Request request, int attempt, Response response) throws InterruptedException {
        JettyRetryHandler.Delay delay = retryHandler.getDelay(response.getHeaders(), attempt);
        HttpTransporter.logRetry(
                LOGGER,
                request.getMethod(),
                request.getURI(),
                attempt,
                retryHandler.getRetryCount() + 1,
                "status " + response.getStatus(),
                delay.millis(),
                delay.reason());
        if (delay.millis() > 0L) {
            Thread.sleep(delay.millis());
        }
    }

    /**
     * The time to wait for the response headers; non-positive request timeout means no timeout (as with the idle
     * timeout of the client).
     */
    private long responseTimeoutMillis() {
        return requestTimeout > 0 ? requestTimeout : Long.MAX_VALUE;
    }

    @Override
    protected void implPeek(PeekTask task) throws Exception {
        for (int attempt = 0; ; attempt++) {
            Request request = client.newRequest(resolve(task)).method("HEAD");
            request.headers(m -> headers.forEach(m::add));
            if (preemptiveAuth) {
                mayApplyPreemptiveAuth(request);
            }
            // capture raw response headers as described in https://github.com/jetty/jetty.project/discussions/14404
            Map<String, HttpField> rawResponseHeaders = new HashMap<>();
            request.onResponseHeader((r, field) -> {
                rawResponseHeaders.put(field.getLowerCaseName(), field);
                return true; // continue processing
            });
            Response response;
            try {
                response = request.send();
            } catch (ExecutionException | TimeoutException e) {
                Throwable failure = e instanceof ExecutionException ? e.getCause() : e;
                if (retryHandler.shouldRetry(attempt, failure)) {
                    logImmediateRetry(request, attempt, failure);
                    continue;
                }
                if (failure instanceof Exception) {
                    throw (Exception) failure;
                } else {
                    throw new RuntimeException(failure);
                }
            }
            if (retryHandler.shouldRetry(attempt, response.getStatus())) {
                waitBeforeRetry(request, attempt, response);
                continue;
            }
            Map<TransferEvent.TransportPropertyKey, Object> transportProperties =
                    createTransportProperties(request, rawResponseHeaders);
            task.getListener().transportPropertiesAvailable(transportProperties);
            if (response.getStatus() >= MULTIPLE_CHOICES) {
                throw new HttpTransporterException(response.getStatus());
            }
            return;
        }
    }

    @Override
    protected void implGet(GetTask task) throws Exception {
        boolean resume = task.getResumeOffset() > 0L && task.getDataPath() != null;
        Response response;
        InputStreamResponseListener listener;

        int attempt = 0;
        while (true) {
            Request request = client.newRequest(resolve(task)).method("GET");
            request.headers(m -> headers.forEach(m::add));
            if (preemptiveAuth) {
                mayApplyPreemptiveAuth(request);
            }
            if (sendRfc9457Accept) {
                JettyRFC9457Reporter.INSTANCE.prepareRequest(request);
            }
            if (resume) {
                long resumeOffset = task.getResumeOffset();
                long lastModified =
                        Files.getLastModifiedTime(task.getDataPath()).toMillis();
                request.headers(h -> {
                    h.add(RANGE, "bytes=" + resumeOffset + '-');
                    h.addDateField(IF_UNMODIFIED_SINCE, lastModified - MODIFICATION_THRESHOLD);
                    h.remove(HttpHeader.ACCEPT_ENCODING);
                    h.add(ACCEPT_ENCODING, "identity");
                });
            }

            // capture raw response headers as described in https://github.com/jetty/jetty.project/discussions/14404
            Map<String, HttpField> rawResponseHeaders = new HashMap<>();
            request.onResponseHeader((r, field) -> {
                rawResponseHeaders.put(field.getLowerCaseName(), field);
                return true; // continue processing
            });
            listener = new InputStreamResponseListener();
            request.send(listener);
            try {
                response = listener.get(responseTimeoutMillis(), TimeUnit.MILLISECONDS);
            } catch (ExecutionException | TimeoutException e) {
                Throwable t = e instanceof ExecutionException ? e.getCause() : e;
                if (retryHandler.shouldRetry(attempt, t)) {
                    request.abort(t); // no-op if the request already failed
                    listener.close();
                    logImmediateRetry(request, attempt, t);
                    attempt++;
                    continue;
                }
                if (t instanceof Exception) {
                    throw (Exception) t;
                } else {
                    throw new RuntimeException(t);
                }
            }
            if (retryHandler.shouldRetry(attempt, response.getStatus())) {
                listener.close(); // discards the response body
                waitBeforeRetry(request, attempt, response);
                attempt++;
                continue;
            }
            if (resume && response.getStatus() == PRECONDITION_FAILED) {
                // the local contents are outdated: discard this response and fetch the whole file
                listener.close();
                resume = false;
                continue;
            }
            Map<TransferEvent.TransportPropertyKey, Object> transportProperties =
                    createTransportProperties(request, rawResponseHeaders);
            task.getListener().transportPropertiesAvailable(transportProperties);
            if (response.getStatus() >= MULTIPLE_CHOICES) {
                JettyRFC9457Reporter.INSTANCE.generateException(listener, (statusCode, reasonPhrase) -> {
                    throw new HttpTransporterException(statusCode);
                });
            }
            break;
        }

        long offset = 0L, length = response.getHeaders().getLongField(CONTENT_LENGTH);
        if (resume) {
            String range = response.getHeaders().get(CONTENT_RANGE);
            if (range != null) {
                Matcher m = CONTENT_RANGE_PATTERN.matcher(range);
                if (!m.matches()) {
                    throw new IOException("Invalid Content-Range header for partial download: " + range);
                }
                offset = Long.parseLong(m.group(1));
                length = Long.parseLong(m.group(2)) + 1L;
                if (offset < 0L || offset >= length || (offset > 0L && offset != task.getResumeOffset())) {
                    throw new IOException("Invalid Content-Range header for partial download from offset "
                            + task.getResumeOffset() + ": " + range);
                }
            }
        }

        final boolean downloadResumed = offset > 0L;
        final Path dataFile = task.getDataPath();
        if (dataFile == null) {
            try (InputStream is = listener.getInputStream()) {
                utilGet(task, is, true, length, downloadResumed);
            }
        } else {
            try (PathProcessor.CollocatedTempFile tempFile = pathProcessor.newTempFile(dataFile)) {
                task.setDataPath(tempFile.getPath(), downloadResumed);
                if (downloadResumed && Files.isRegularFile(dataFile)) {
                    try (InputStream inputStream = Files.newInputStream(dataFile)) {
                        Files.copy(inputStream, tempFile.getPath(), StandardCopyOption.REPLACE_EXISTING);
                    }
                }
                try (InputStream is = listener.getInputStream()) {
                    utilGet(task, is, true, length, downloadResumed);
                }
                tempFile.move();
            } finally {
                task.setDataPath(dataFile);
            }
        }
        if (task.getDataPath() != null && response.getHeaders().getDateField(LAST_MODIFIED) != -1) {
            long lastModified =
                    response.getHeaders().getDateField(LAST_MODIFIED); // note: Wagon also does first not last
            if (lastModified != -1) {
                pathProcessor.setLastModified(
                        task.getDataPath(), HttpTransporterUtils.clampRemoteLastModified(lastModified));
            }
        }
        Map<String, String> checksums = checksumExtractor.extractChecksums(headerGetter(response));
        if (checksums != null && !checksums.isEmpty()) {
            checksums.forEach(task::setChecksum);
        }
    }

    private Map<TransferEvent.TransportPropertyKey, Object> createTransportProperties(
            Request request, Map<String, HttpField> rawResponseHeaders) {
        HttpTransportPropertiesBuilder builder =
                new HttpTransportPropertiesBuilder(toHttpVersion(request.getVersion()));
        SslSessionData sslSessionData = request.getConnection().getSslSessionData();
        if (sslSessionData != null && sslSessionData.sslSession() != null) {
            builder.withSslProtocol(sslSessionData.sslSession().getProtocol());
            builder.withSslCipherSuite(sslSessionData.sslSession().getCipherSuite());
        }
        if (rawResponseHeaders.containsKey("content-encoding")) {
            builder.withContentCoding(rawResponseHeaders.get("content-encoding").getValue());
        }
        return builder.build();
    }

    static HttpTransportProperty.HttpVersion toHttpVersion(org.eclipse.jetty.http.HttpVersion version) {
        switch (version) {
            case HTTP_1_0:
                return HttpTransportProperty.HttpVersion.HTTP_1_0;
            case HTTP_1_1:
                return HttpTransportProperty.HttpVersion.HTTP_1_1;
            case HTTP_2:
                return HttpTransportProperty.HttpVersion.HTTP_2;
            case HTTP_3:
                return HttpTransportProperty.HttpVersion.HTTP_3;
            default:
                throw new IllegalArgumentException("Unknown version " + version.toString());
        }
    }

    private static Function<String, String> headerGetter(Response response) {
        return s -> response.getHeaders().get(s);
    }

    @Override
    protected void implPut(PutTask task) throws Exception {
        int attempt = 0;
        while (!put(task, attempt)) {
            attempt++;
        }
    }

    /**
     * Sends the PUT request once.
     *
     * @param attempt the 0-based number of this attempt
     * @return {@code true} if the upload is complete, {@code false} if it failed in a way that is worth another attempt
     */
    private boolean put(PutTask task, int attempt) throws Exception {
        Request request = client.newRequest(resolve(task)).method("PUT");
        request.headers(m -> headers.forEach(m::add));
        if (sendRfc9457Accept) {
            JettyRFC9457Reporter.INSTANCE.prepareRequest(request);
        }
        if (preemptiveAuth || preemptivePutAuth) {
            mayApplyPreemptiveAuth(request);
        }
        request.body(PutTaskRequestContent.from(task));
        // capture raw response headers as described in https://github.com/jetty/jetty.project/discussions/14404
        Map<String, HttpField> rawResponseHeaders = new HashMap<>();
        request.onResponseHeader((r, field) -> {
            rawResponseHeaders.put(field.getLowerCaseName(), field);
            return true; // continue processing
        });
        AtomicBoolean started = new AtomicBoolean(false);
        AtomicBoolean progressed = new AtomicBoolean(false);
        Response response;
        try (InputStreamResponseListener listener = new InputStreamResponseListener()) {
            request.onRequestCommit(r -> {
                        if (task.getDataLength() == 0) {
                            if (started.compareAndSet(false, true)) {
                                try {
                                    task.getListener().transportStarted(0, task.getDataLength());
                                } catch (TransferCancelledException e) {
                                    r.abort(e);
                                }
                            }
                        }
                    })
                    .onRequestContent((r, b) -> {
                        if (started.compareAndSet(false, true)) {
                            try {
                                task.getListener().transportStarted(0, task.getDataLength());
                            } catch (TransferCancelledException e) {
                                r.abort(e);
                                return;
                            }
                        }
                        progressed.set(true);
                        try {
                            task.getListener().transportProgressed(b);
                        } catch (TransferCancelledException e) {
                            r.abort(e);
                        }
                    })
                    .send(listener);
            response = listener.get(responseTimeoutMillis(), TimeUnit.MILLISECONDS);
            // On some platforms (macOS) with certain configurations (proxy auth, TLS/HTTP2),
            // Jetty may complete a small PUT without firing onRequestContent callbacks, leaving
            // the progress listener uninformed even though the upload was sent.
            // Fire the missing events regardless of response status so the listener contract
            // is honoured on both success and error paths. TransferCancelledException from
            // transportStarted is propagated to the caller (cancelStart must be observable).
            if (task.getDataLength() > 0 && !progressed.get()) {
                if (started.compareAndSet(false, true)) {
                    // propagate cancellation: even though the bytes are already sent,
                    // the TransportListener contract requires callers to observe cancelStart
                    task.getListener().transportStarted(0, task.getDataLength());
                }
                try (InputStream is = task.newInputStream()) {
                    byte[] buf = new byte[1024 * 32];
                    int n;
                    while ((n = is.read(buf)) != -1) {
                        try {
                            task.getListener().transportProgressed(ByteBuffer.wrap(buf, 0, n));
                        } catch (TransferCancelledException e) {
                            break; // exit loop; fall through to transportPropertiesAvailable
                        }
                    }
                }
            }
            if (!retryHandler.shouldRetry(attempt, response.getStatus())) {
                // transportPropertiesAvailable is called after transportStarted/transportProgressed
                // to honour the TransportListener contract: "for remote put tasks this is called
                // after transportStarted(long, long)". Placed before the status check so it is
                // reachable on both success (2xx) and error (3xx/4xx/5xx) responses.
                task.getListener().transportPropertiesAvailable(createTransportProperties(request, rawResponseHeaders));
                if (response.getStatus() >= MULTIPLE_CHOICES) {
                    JettyRFC9457Reporter.INSTANCE.generateException(listener, (statusCode, reasonPhrase) -> {
                        throw new HttpTransporterException(statusCode);
                    });
                }
                return true;
            }
        } catch (ExecutionException | TimeoutException e) {
            Throwable t = e instanceof ExecutionException ? e.getCause() : e;
            if (retryHandler.shouldRetry(attempt, t)) {
                request.abort(t); // no-op if the request already failed
                logImmediateRetry(request, attempt, t);
                return false;
            }
            if (t instanceof IOException ioex) {
                if (ioex.getCause() instanceof TransferCancelledException) {
                    throw (TransferCancelledException) ioex.getCause();
                } else {
                    throw ioex;
                }
            } else if (t instanceof Exception) {
                throw (Exception) t;
            } else {
                throw new RuntimeException(t);
            }
        }
        // the listener is closed by now, which discards the response body
        waitBeforeRetry(request, attempt, response);
        return false;
    }

    @Override
    protected void implClose() {
        try {
            this.client.stop();
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            if (requestSigner != null) {
                requestSigner.close();
            }
        }
    }

    /**
     * Basic authentication using the configured credential encoding, like the other transports do, instead of the
     * charset announced by the server challenge.
     */
    private static final class EncodedBasicAuthentication extends BasicAuthentication {
        private final String username;
        private final String password;
        private final Charset charset;

        private EncodedBasicAuthentication(URI uri, String username, String password, Charset charset) {
            super(uri, Authentication.ANY_REALM, username, password);
            this.username = username;
            this.password = password;
            this.charset = charset;
        }

        @Override
        public Result authenticate(
                Request request, ContentResponse response, HeaderInfo headerInfo, Attributes context) {
            return new BasicResult(getURI(), headerInfo.getHeader(), username, password, charset);
        }
    }

    @SuppressWarnings({"checkstyle:methodlength", "deprecation"})
    private HttpClient createClient() throws RuntimeException {
        BasicAuthentication.BasicResult serverAuth = null;
        BasicAuthentication.BasicResult proxyAuth = null;
        SSLContext sslContext = null;
        BasicAuthentication basicAuthentication = null;
        Charset credentialsEncoding = HttpTransporterUtils.getHttpCredentialsEncoding(session, repository);
        Set<String> tokenHeaders = Collections.emptySet();
        try (AuthenticationContext repoAuthContext = AuthenticationContext.forRepository(session, repository)) {
            if (repoAuthContext != null) {
                sslContext = repoAuthContext.get(AuthenticationContext.SSL_CONTEXT, SSLContext.class);
                tokenHeaders = HttpTransporterUtils.putTokenHeaders(repoAuthContext, headers);
            }
            // Authorization token takes precedence over username and password
            if (repoAuthContext != null && !tokenHeaders.contains(HttpHeader.AUTHORIZATION.asString())) {
                String username = repoAuthContext.get(AuthenticationContext.USERNAME);
                // authentication may carry no credentials at all (e.g. only SSL context)
                if (username != null && requestSigner == null) {
                    String password = repoAuthContext.get(AuthenticationContext.PASSWORD);
                    if (password == null) {
                        password = "";
                    }
                    URI uri = URI.create(repository.getUrl());
                    basicAuthentication = new EncodedBasicAuthentication(uri, username, password, credentialsEncoding);
                    if (preemptiveAuth || preemptivePutAuth) {
                        serverAuth = new BasicAuthentication.BasicResult(
                                uri, HttpHeader.AUTHORIZATION, username, password, credentialsEncoding);
                    }
                }
            }
        }
        // refuses token and configured headers the signer owns, so it has to run before the client is built
        Map<String, String> signedHeaders =
                HttpTransporterUtils.getSignedHeaders(requestSigner, tokenHeaders, headers, repository);

        SslContextFactory.Client sslContextFactory = new SslContextFactory.Client();
        if (insecure) {
            // this is also passed on to Quiche for HTTP/3
            sslContextFactory.setEndpointIdentificationAlgorithm(null);
            sslContextFactory.setHostnameVerifier((name, context) -> true);
            sslContextFactory.setTrustAll(true);
        } else {
            try {
                if (sslContext == null) {
                    // use the JVM's default SSL context (potentially with custom keystores/truststores)
                    // https://github.com/jetty/jetty.project/issues/15378
                    sslContext = SSLContext.getDefault();
                }
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException("SSL Context setup failure", e);
            }
        }

        if (sslContext != null) {
            // not properly supported by Quiche for HTTP/3, but Jetty will use it for HTTP/2 and HTTP/1.1
            sslContextFactory.setSslContext(sslContext);
        }

        ClientConnector clientConnector = new ClientConnector();
        clientConnector.setSslContextFactory(sslContextFactory);

        Collection<ClientConnectionFactory.Info> connectors = new ArrayList<>();
        if ("https".equalsIgnoreCase(repository.getProtocol())) {
            HttpVersion httpVersion = HttpTransporterUtils.getHttpVersion(session, repository);
            switch (httpVersion) {
                case MAXIMUM:
                case HTTP_3:
                    QuicheClientQuicConfiguration clientQuicConfig =
                            HTTP3ClientQuicConfiguration.configure(new QuicheClientQuicConfiguration());
                    HTTP3Client http3Client = new HTTP3Client(clientQuicConfig, clientConnector);
                    QuicheTransport transport = new QuicheTransport(clientQuicConfig);
                    ClientConnectionFactoryOverHTTP3.HTTP3 http3 =
                            new ClientConnectionFactoryOverHTTP3.HTTP3(http3Client, transport);
                    connectors.add(http3);
                    break; // fallback to HTTP/2 not supported yet (https://github.com/jetty/jetty.project/issues/15423)
                case HTTP_2:
                case DEFAULT:
                    HTTP2Client http2Client = new HTTP2Client(clientConnector);
                    ClientConnectionFactoryOverHTTP2.HTTP2 http2 =
                            new ClientConnectionFactoryOverHTTP2.HTTP2(http2Client);
                    connectors.add(http2);
                    break;
                default:
                    break;
            }
        }
        connectors.add(HttpClientConnectionFactory.HTTP11); // HTTP/1.1, always supported but has least priority

        HttpClientTransportDynamic dynamicTransport = new HttpClientTransportDynamic(
                clientConnector, connectors.toArray(new ClientConnectionFactory.Info[0]));
        HttpClient httpClient = new HttpClient(dynamicTransport);
        httpClient.setConnectTimeout(connectTimeout);
        httpClient.setIdleTimeout(requestTimeout);
        RedirectMode redirectMode = HttpTransporterUtils.getRedirectMode(
                session,
                repository,
                JettyTransporterConfigurationKeys.DEFAULT_FOLLOW_REDIRECTS,
                JettyTransporterConfigurationKeys.CONFIG_PROP_FOLLOW_REDIRECTS);
        httpClient.setFollowRedirects(redirectMode != RedirectMode.NONE);
        httpClient.setMaxRedirects(ConfigUtils.getInteger(
                session,
                JettyTransporterConfigurationKeys.DEFAULT_MAX_REDIRECTS,
                JettyTransporterConfigurationKeys.CONFIG_PROP_MAX_REDIRECTS));

        boolean followInsecureRedirects = HttpTransporterUtils.isFollowInsecureRedirect(
                session, repository, JettyTransporterConfigurationKeys.CONFIG_PROP_FOLLOW_INSECURE_REDIRECTS);
        boolean originScopedHeaders = HttpTransporterUtils.isOriginScopedHeaders(
                session, repository, JettyTransporterConfigurationKeys.CONFIG_PROP_ORIGIN_SCOPED_HEADERS);

        httpClient.setUserAgentField(null); // we manage it

        if (basicAuthentication != null) {
            httpClient.getAuthenticationStore().addAuthentication(basicAuthentication);
        }

        if (repository.getProxy() != null) {
            HttpProxy proxy = new HttpProxy(
                    repository.getProxy().getHost(), repository.getProxy().getPort());

            httpClient.getProxyConfiguration().addProxy(proxy);
            try (AuthenticationContext proxyAuthContext = AuthenticationContext.forProxy(session, repository)) {
                if (proxyAuthContext != null) {
                    String username = proxyAuthContext.get(AuthenticationContext.USERNAME);
                    if (username != null) {
                        String password = proxyAuthContext.get(AuthenticationContext.PASSWORD);
                        if (password == null) {
                            password = "";
                        }
                        BasicAuthentication proxyAuthentication =
                                new EncodedBasicAuthentication(proxy.getURI(), username, password, credentialsEncoding);

                        httpClient.getAuthenticationStore().addAuthentication(proxyAuthentication);
                        if (preemptiveAuth || preemptivePutAuth) {
                            proxyAuth = new BasicAuthentication.BasicResult(
                                    proxy.getURI(),
                                    HttpHeader.PROXY_AUTHORIZATION,
                                    username,
                                    password,
                                    credentialsEncoding);
                        }
                    }
                }
            }
        }
        if (serverAuth != null) {
            this.basicServerAuthenticationResult.set(serverAuth);
        }
        if (proxyAuth != null) {
            this.basicProxyAuthenticationResult.set(proxyAuth);
        }

        try {
            httpClient.start();

            // Register request listeners after start() so that Jetty's content decoder factories are
            // fully initialized first.
            if (!followInsecureRedirects && "https".equalsIgnoreCase(repository.getProtocol())) {
                // this client serves exactly one repository: any non-https request it ever issues can only be the
                // result of following a protocol-downgrading redirect, so refuse it before anything is sent
                httpClient.getRequestListeners().addQueuedListener(new InsecureRedirectGuard());
            }
            if (redirectMode == RedirectMode.SAME_AUTHORITY) {
                httpClient.getRequestListeners().addQueuedListener(new SameAuthorityRedirectGuard(baseUri));
            }
            if (originScopedHeaders || !tokenHeaders.isEmpty() || requestSigner != null) {
                // Jetty's redirector copies the request headers onto every redirect hop it follows; scope configured
                // headers (and preemptively applied Authorization) to the repository origin so a cross-origin redirect
                // does not replay them to the redirect target. The copied redirect request passes through the
                // client-level request listeners again, same mechanism as the InsecureRedirectGuard above.
                // Challenge-based authentication from the authentication store is URI-scoped by Jetty already.
                //
                // Only register the listener when there are actual credentials or configured headers to protect:
                // without preemptive authentication or user-configured headers, there is nothing on the request
                // that could leak to a redirect target, so registering the listener would be a no-op.
                // Token headers are authentication, so they are scoped to the origin even if configured headers are
                // not.
                TreeSet<String> scopedHeaderNames = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                if (originScopedHeaders) {
                    Map<String, String> configuredHeaders = HttpTransporterUtils.getHttpHeaders(session, repository);
                    boolean hasConfiguredHeaders = configuredHeaders != null && !configuredHeaders.isEmpty();
                    if (basicAuthentication != null || hasConfiguredHeaders) {
                        scopedHeaderNames.add(HttpHeader.AUTHORIZATION.asString());
                    }
                    if (hasConfiguredHeaders) {
                        scopedHeaderNames.addAll(configuredHeaders.keySet());
                    }
                }
                scopedHeaderNames.addAll(tokenHeaders);
                if (requestSigner != null) {
                    // the signature never leaves the origin, and is computed again for each hop to it
                    scopedHeaderNames.addAll(requestSigner.signedHeaderNames());
                }
                if (!scopedHeaderNames.isEmpty()) {
                    // reapplied on requests to the origin: redirect hops may have lost them (see listener)
                    HashMap<String, String> originHeaders = new HashMap<>(headers);
                    originHeaders.keySet().retainAll(scopedHeaderNames);
                    httpClient
                            .getRequestListeners()
                            .addHeadersListener(new OriginScopedHeadersListener(
                                    baseUri, scopedHeaderNames, originHeaders, requestSigner, signedHeaders));
                }
            }

            return httpClient;
        } catch (Exception e) {
            if (e instanceof RuntimeException) {
                throw (RuntimeException) e;
            } else {
                throw new IllegalStateException("Jetty client start failure", e);
            }
        }
    }
}
