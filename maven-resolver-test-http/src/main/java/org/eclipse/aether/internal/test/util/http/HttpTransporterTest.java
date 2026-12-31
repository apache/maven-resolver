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
package org.eclipse.aether.internal.test.util.http;

import javax.net.ssl.SSLContext;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.awaitility.Awaitility;
import org.eclipse.aether.ConfigurationProperties;
import org.eclipse.aether.DefaultRepositoryCache;
import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.DefaultSessionData;
import org.eclipse.aether.internal.impl.transport.http.DefaultChecksumExtractor;
import org.eclipse.aether.internal.impl.transport.http.Nx2ChecksumExtractor;
import org.eclipse.aether.internal.impl.transport.http.XChecksumExtractor;
import org.eclipse.aether.internal.test.util.TestFileUtils;
import org.eclipse.aether.internal.test.util.TestLocalRepositoryManager;
import org.eclipse.aether.repository.Authentication;
import org.eclipse.aether.repository.Proxy;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.spi.connector.transport.GetTask;
import org.eclipse.aether.spi.connector.transport.PeekTask;
import org.eclipse.aether.spi.connector.transport.PutTask;
import org.eclipse.aether.spi.connector.transport.Transporter;
import org.eclipse.aether.spi.connector.transport.http.ChecksumExtractor;
import org.eclipse.aether.spi.connector.transport.http.ChecksumExtractorStrategy;
import org.eclipse.aether.spi.connector.transport.http.HttpTransporter;
import org.eclipse.aether.spi.connector.transport.http.HttpTransporterException;
import org.eclipse.aether.spi.connector.transport.http.HttpTransporterFactory;
import org.eclipse.aether.spi.connector.transport.http.RFC9457.HttpRFC9457Exception;
import org.eclipse.aether.transfer.HttpTransportProperty;
import org.eclipse.aether.transfer.NoTransporterException;
import org.eclipse.aether.transfer.TransferCancelledException;
import org.eclipse.aether.util.repository.AuthenticationBuilder;
import org.eclipse.jetty.http.HttpVersion;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.server.handler.ConnectHandler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertLinesMatch;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Common set of tests against Http transporter.
 */
@SuppressWarnings({"checkstyle:methodname", "checkstyle:sizes"})
@TestMethodOrder(MethodOrderer.MethodName.class)
public abstract class HttpTransporterTest {

    protected static SSLContext defaultSslContext;

    static {
        // uncomment to enable SSL debugging for easier troubleshooting of SSL related test failures
        // System.setProperty("javax.net.debug", "all");
    }

    @BeforeAll
    protected static void beforeAll() throws NoSuchAlgorithmException {
        SslTestSupport.installKeyStores();
        // override default SSLContext to include our custom keystore and truststore (which are "cross connected" with
        // HttpServer)
        defaultSslContext = SSLContext.getDefault();
        SSLContext.setDefault(SslTestSupport.createClientSSLContext());
    }

    @AfterAll
    protected static void afterAll() {
        if (defaultSslContext != null) {
            SSLContext.setDefault(defaultSslContext);
        }
    }

    private final Supplier<HttpTransporterFactory> transporterFactorySupplier;

    protected DefaultRepositorySystemSession session;

    protected HttpTransporterFactory factory;

    protected HttpTransporter transporter;

    protected Runnable closer;

    @TempDir
    protected Path tempDir;

    protected File repoDir;

    protected HttpServer httpServer;

    protected Authentication auth;

    protected Proxy proxy;

    protected HttpTransporterTest(Supplier<HttpTransporterFactory> transporterFactorySupplier) {
        this.transporterFactorySupplier = requireNonNull(transporterFactorySupplier);
    }

    protected static ChecksumExtractor standardChecksumExtractor() {
        HashMap<String, ChecksumExtractorStrategy> strategies = new HashMap<>();
        strategies.put("1", new Nx2ChecksumExtractor());
        strategies.put("2", new XChecksumExtractor());
        return new DefaultChecksumExtractor(strategies);
    }

    protected RemoteRepository newRepo(String url) {
        return new RemoteRepository.Builder("test", "default", url)
                .setAuthentication(auth)
                .setProxy(proxy)
                .build();
    }

    protected void newTransporter(String url) throws Exception {
        if (transporter != null) {
            transporter.close();
            transporter = null;
        }
        if (closer != null) {
            closer.run();
            closer = null;
        }
        session = new DefaultRepositorySystemSession(session);
        session.setData(new DefaultSessionData());
        transporter = factory.newInstance(session, newRepo(url));
    }

    protected static final long OLD_FILE_TIMESTAMP = 160660800000L;

    /** HTTP status code for "Too Many Requests". */
    private static final int SC_TOO_MANY_REQUESTS = 429;

    @BeforeEach
    protected void setUp(TestInfo testInfo) throws Exception {
        System.out.println("=== " + testInfo.getDisplayName() + " ===");
        session = new DefaultRepositorySystemSession(h -> {
            this.closer = h;
            return true;
        });
        session.setLocalRepositoryManager(new TestLocalRepositoryManager());
        factory = transporterFactorySupplier.get();
        repoDir = Files.createDirectories(tempDir.resolve("repo")).toFile();
        repoFile("file.txt", "test");
        repoFile("artifact.pom", "<xml>pom</xml>");
        repoFile("dir/file.txt", "test");
        Files.setLastModifiedTime(repoFile("dir/oldFile.txt", "oldTest"), FileTime.fromMillis(OLD_FILE_TIMESTAMP));
        repoFile("empty.txt", "");
        repoFile("some space.txt", "space");
        try (InputStream is = getCompressibleFileStream()) {
            Files.copy(is, repoDir.toPath().resolve("compressible-file.xml"));
        }
        Files.setLastModifiedTime(
                repoFile("resume.txt", "resumable"), FileTime.fromMillis(System.currentTimeMillis() - 90 * 1000));
        httpServer = new HttpServer().setRepoDir(repoDir).start();
        // always create a transporter connecting to the Http URL
        newTransporter(httpServer.getHttpUrl());
    }

    private static InputStream getCompressibleFileStream() {
        return HttpTransporterTest.class.getClassLoader().getResourceAsStream("compressible-file.xml");
    }

    /**
     * Writes a file with the given relative name and content into the repository directory served by the test server.
     */
    protected Path repoFile(String name, String content) throws IOException {
        Path file = repoDir.toPath().resolve(name);
        Files.createDirectories(file.getParent());
        return Files.write(file, content.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Creates a file with the given content in the per-test temporary directory.
     */
    protected File tempFile(String content) throws IOException {
        Path file = Files.createTempFile(tempDir, "tmpfile-", ".data");
        Files.write(file, content.getBytes(StandardCharsets.UTF_8));
        return file.toFile();
    }

    @AfterEach
    protected void tearDown() throws Exception {
        if (transporter != null) {
            transporter.close();
            transporter = null;
        }
        if (closer != null) {
            closer.run();
            closer = null;
        }
        if (httpServer != null) {
            if (closesAllConnectionsOnTransporterClose()) {
                // check for leaked connections (e.g., due to not closing response body streams)
                Awaitility.await().atMost(3, TimeUnit.SECONDS).until(() -> httpServer.getNumConnectedEndPoints() == 0);
            }
            httpServer.stop();
            httpServer = null;
        }
        factory = null;
        session = null;
    }

    /**
     * Indicates whether the transporter implementation closes all connections when the transporter is closed.
     * @return {@code true} if all connections are closed on transporter close, {@code false} otherwise.
     */
    protected boolean closesAllConnectionsOnTransporterClose() {
        return true;
    }

    /**
     * Indicates whether the transporter implementation supports preemptive authentication (i.e., sending credentials with the first request).
     * @return {@code true} if preemptive authentication is supported, {@code false} otherwise.
     */
    protected boolean supportsPreemptiveAuth() {
        return true;
    }

    /**
     * Indicates whether the transporter implementation supports HTTP/3.
     * @return {@code true} if HTTP/3 is supported, {@code false} otherwise.
     */
    protected boolean supportsHttp3() {
        return true;
    }

    /**
     * Indicates whether the transporter implementation supports HTTP/2.
     * @return {@code true} if HTTP/2 is supported, {@code false} otherwise.
     */
    protected boolean supportsHttp2() {
        return true;
    }

    /**
     * Indicates whether the transporter implementation signs requests, see
     * {@link ConfigurationProperties#HTTP_REQUEST_SIGNER}.
     * @return {@code true} if request signing is supported, {@code false} otherwise.
     */
    protected boolean supportsRequestSigner() {
        return true;
    }

    @Test
    protected void testClassify() {
        assertEquals(Transporter.ERROR_OTHER, transporter.classify(new FileNotFoundException()));
        assertEquals(Transporter.ERROR_OTHER, transporter.classify(new HttpTransporterException(403)));
        assertEquals(Transporter.ERROR_NOT_FOUND, transporter.classify(new HttpTransporterException(404)));
        assertEquals(Transporter.ERROR_NOT_FOUND, transporter.classify(new HttpTransporterException(410)));
    }

    @Test
    protected void testPeek() throws Exception {
        transporter.peek(new PeekTask(URI.create("repo/file.txt")));
    }

    @Test
    protected void testPeek_DoesNotAcceptRfc9457() throws Exception {
        // peek is HEAD request, therefore cannot support RFC 9457
        transporter.peek(new PeekTask(URI.create("repo/file.txt")));
        String accept = httpServer.getLogEntries().get(0).getRequestHeaders().get("Accept");
        assertNull(accept, "No accept header expected for HEAD request, but was: " + accept);
    }

    @Test
    protected void testRetryHandler_defaultCount_positive() throws Exception {
        httpServer.setConnectionsToClose(3);
        transporter.peek(new PeekTask(URI.create("repo/file.txt")));
    }

    protected boolean supportsRetryLogging() {
        return true;
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 503})
    protected void testRetryLogging_HttpStatus(int status) throws Exception {
        assumeTrue(supportsRetryLogging());
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_COUNT, 2);
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_INTERVAL, 1);
        newTransporter(httpServer.getHttpUrl());
        httpServer.setServerErrorsBeforeWorks(2, status);

        try (RetryLogCapture capture = new RetryLogCapture(transporter.getClass())) {
            transporter.peek(new PeekTask(URI.create("repo/file.txt")));
            String request = "HEAD request to " + httpServer.getHttpUrl() + "/repo/file.txt";
            assertLinesMatch(
                    List.of(
                            Pattern.quote(request + " failed (attempt 1 of 3) due to status " + status
                                            + ". Retrying in 1 ms")
                                    + ".*\\.\\.\\.",
                            Pattern.quote(request + " failed (attempt 2 of 3) due to status " + status
                                            + ". Retrying in 2 ms")
                                    + ".*\\.\\.\\."),
                    capture.messages());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 503})
    protected void testRetryLogging_HttpStatusWithRetryAfter(int status) throws Exception {
        assumeTrue(supportsRetryLogging());
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_COUNT, 1);
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_INTERVAL, 1);
        newTransporter(httpServer.getHttpUrl());
        httpServer.setServerErrorsBeforeWorks(1, status, Map.of("Retry-After", "1"));

        try (RetryLogCapture capture = new RetryLogCapture(transporter.getClass())) {
            transporter.peek(new PeekTask(URI.create("repo/file.txt")));
            String request = "HEAD request to " + httpServer.getHttpUrl() + "/repo/file.txt";
            assertLinesMatch(
                    List.of(Pattern.quote(request + " failed (attempt 1 of 2) due to status " + status
                                    + ". Retrying in 1000 ms")
                            + ".*\\.\\.\\."),
                    capture.messages());
        }
    }

    @Test
    protected void testRetryLogging_IoException() throws Exception {
        assumeTrue(supportsRetryLogging());
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_COUNT, 1);
        newTransporter(httpServer.getHttpUrl());
        // Exhaust the JDK client's internal retries as well as the transporter's retries.
        httpServer.setConnectionsToClose(100);

        try (RetryLogCapture capture = new RetryLogCapture(transporter.getClass())) {
            assertThrows(IOException.class, () -> transporter.peek(new PeekTask(URI.create("repo/file.txt"))));
            String request = "HEAD request to " + httpServer.getHttpUrl() + "/repo/file.txt";
            assertLinesMatch(
                    List.of(Pattern.quote(request + " failed (attempt 1 of 2) due to ") + ".*"
                            + Pattern.quote("Retrying immediately...")),
                    capture.messages());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    protected void testRetryLogging_NoRetry(int retryCount) throws Exception {
        assumeTrue(supportsRetryLogging());
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_COUNT, retryCount);
        newTransporter(httpServer.getHttpUrl());
        httpServer.setServerErrorsBeforeWorks(1, retryCount == 0 ? 503 : 404);

        try (RetryLogCapture capture = new RetryLogCapture(transporter.getClass())) {
            assertThrows(
                    HttpTransporterException.class, () -> transporter.peek(new PeekTask(URI.create("repo/file.txt"))));
            assertEquals(List.of(), capture.messages());
        }
    }

    @Test
    protected void testRetryLogging_IntervalTooLong() throws Exception {
        assumeTrue(supportsRetryLogging());
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_COUNT, 1);
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_INTERVAL_MAX, 1);
        newTransporter(httpServer.getHttpUrl());
        httpServer.setServerErrorsBeforeWorks(1, 503, Map.of("Retry-After", "1"));

        try (RetryLogCapture capture = new RetryLogCapture(transporter.getClass())) {
            transporter.peek(new PeekTask(URI.create("repo/file.txt")));
            String request = "HEAD request to " + httpServer.getHttpUrl() + "/repo/file.txt";
            assertEquals(
                    List.of(
                            request + " failed (attempt 1 of 2) due to status " + 503
                                    + ". Retrying in 1 ms (due to Retry-After header with seconds value 1, capped at max value)..."),
                    capture.messages());
        }
    }

    @Test
    protected void testRetryHandler_defaultCount_negative() throws Exception {
        httpServer.setConnectionsToClose(4);
        try {
            transporter.peek(new PeekTask(URI.create("repo/file.txt")));
            fail("Expected error");
        } catch (Exception expected) {
        }
    }

    @Test
    protected void testRetryHandler_tooManyRequests_explicitCount_positive() throws Exception {
        // set low retry count as this involves back off delays
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_COUNT, 1);
        int retryIntervalMs = 500;
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_INTERVAL, retryIntervalMs);
        newTransporter(httpServer.getHttpUrl());
        httpServer.setServerErrorsBeforeWorks(1, SC_TOO_MANY_REQUESTS);
        long startTime = System.currentTimeMillis();
        transporter.peek(new PeekTask(URI.create("repo/file.txt")));
        assertTrue(
                System.currentTimeMillis() - startTime >= retryIntervalMs,
                "Expected back off delay of at least " + retryIntervalMs);
    }

    @Test
    protected void testRetryHandler_tooManyRequests_withRetryAfterHeader_explicitCount_positive() throws Exception {
        // set low retry count as this involves back off delays
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_COUNT, 1);
        int retryIntervalMs = 5000;
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_INTERVAL, retryIntervalMs);
        newTransporter(httpServer.getHttpUrl());
        Duration retryAfterDuration = Duration.ofSeconds(1);
        httpServer.setServerErrorsBeforeWorks(
                1, SC_TOO_MANY_REQUESTS, Map.of("Retry-After", String.valueOf(retryAfterDuration.getSeconds())));
        long startTime = System.currentTimeMillis();
        transporter.peek(new PeekTask(URI.create("repo/file.txt")));
        long elapsedTimeMs = System.currentTimeMillis() - startTime;
        assertTrue(
                elapsedTimeMs >= retryAfterDuration.toMillis(),
                "Expected back off delay of at least " + retryAfterDuration.toMillis() + " ms");
        assertTrue(elapsedTimeMs < retryIntervalMs, "Expected back off delay of less than " + retryIntervalMs + " ms");
    }

    @Test
    protected void testRetryHandler_tooManyRequests_explicitCount_negative() throws Exception {
        // set low retry count as this involves back off delays
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_COUNT, 3);
        int retryIntervalMs = 100;
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_INTERVAL, retryIntervalMs);
        newTransporter(httpServer.getHttpUrl());
        httpServer.setServerErrorsBeforeWorks(4, SC_TOO_MANY_REQUESTS);
        long startTime = System.currentTimeMillis();
        try {
            transporter.peek(new PeekTask(URI.create("repo/file.txt")));
            fail("Expected error");
        } catch (Exception expected) {
        }
        // linear backoff: 1x + 2x + 3x
        long expectedMinimumDuration = retryIntervalMs * (1 + 2 + 3);
        assertTrue(
                System.currentTimeMillis() - startTime >= expectedMinimumDuration,
                "Expected back off delay of at least " + expectedMinimumDuration);
    }

    @Test
    protected void testRetryHandler_explicitCount_positive() throws Exception {
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_COUNT, 10);
        newTransporter(httpServer.getHttpUrl());
        httpServer.setConnectionsToClose(10);
        transporter.peek(new PeekTask(URI.create("repo/file.txt")));
    }

    @Test
    protected void testRetryHandler_disabled() throws Exception {
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_COUNT, 0);
        newTransporter(httpServer.getHttpUrl());
        httpServer.setConnectionsToClose(1);
        try {
            transporter.peek(new PeekTask(URI.create("repo/file.txt")));
        } catch (Exception expected) {
        }
    }

    @Test
    protected void testPeek_NotFound() throws Exception {
        try {
            transporter.peek(new PeekTask(URI.create("repo/missing.txt")));
            fail("Expected error");
        } catch (HttpTransporterException e) {
            assertEquals(404, e.getStatusCode());
            assertEquals(Transporter.ERROR_NOT_FOUND, transporter.classify(e));
        }
    }

    @Test
    protected void testPeek_Closed() throws Exception {
        transporter.close();
        try {
            transporter.peek(new PeekTask(URI.create("repo/missing.txt")));
            fail("Expected error");
        } catch (IllegalStateException e) {
            assertEquals(Transporter.ERROR_OTHER, transporter.classify(e));
        }
    }

    @Test
    protected void testPeek_Authenticated() throws Exception {
        httpServer.setAuthentication("testuser", "testpass");
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();
        newTransporter(httpServer.getHttpUrl());
        transporter.peek(new PeekTask(URI.create("repo/file.txt")));
    }

    @Test
    protected void testPeek_Unauthenticated() throws Exception {
        httpServer.setAuthentication("testuser", "testpass");
        try {
            transporter.peek(new PeekTask(URI.create("repo/file.txt")));
            fail("Expected error");
        } catch (HttpTransporterException e) {
            assertEquals(401, e.getStatusCode());
            assertEquals(Transporter.ERROR_OTHER, transporter.classify(e));
        }
    }

    @Test
    protected void testPeek_ProxyAuthenticated() throws Exception {
        httpServer.setProxyAuthentication("testuser", "testpass");
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();
        proxy = new Proxy(Proxy.TYPE_HTTP, httpServer.getHost(), httpServer.getHttpPort(), auth);
        newTransporter("http://bad.localhost:1/");
        transporter.peek(new PeekTask(URI.create("repo/file.txt")));
    }

    @Test
    protected void testPeek_ProxyUnauthenticated() throws Exception {
        httpServer.setProxyAuthentication("testuser", "testpass");
        proxy = new Proxy(Proxy.TYPE_HTTP, httpServer.getHost(), httpServer.getHttpPort());
        newTransporter("http://bad.localhost:1/");
        try {
            transporter.peek(new PeekTask(URI.create("repo/file.txt")));
            fail("Expected error");
        } catch (HttpTransporterException e) {
            assertEquals(407, e.getStatusCode());
            assertEquals(Transporter.ERROR_OTHER, transporter.classify(e));
        }
    }

    @Test
    protected void testPeek_SSL() throws Exception {
        httpServer.addHttp2ConnectorWithMutualTLS();
        newTransporter(httpServer.getHttpsUrl());
        RecordingTransportListener listener = new RecordingTransportListener();
        PeekTask task = new PeekTask(URI.create("repo/file.txt")).setListener(listener);
        transporter.peek(task);
        if (exposeContentCodingInTransportProperties()) {
            assertEquals(
                    HttpTransportProperty.SslProtocol.TLS_1_3,
                    listener.getTransportProperties().get(HttpTransportProperty.Key.SSL_PROTOCOL));
        }
    }

    @Test
    protected void testPeek_Redirect() throws Exception {
        httpServer.addHttp2ConnectorWithMutualTLS();
        transporter.peek(new PeekTask(URI.create("redirect/file.txt")));
        transporter.peek(new PeekTask(URI.create("redirect/file.txt?scheme=https")));
    }

    @Test
    protected void testGet_ToMemory() throws Exception {
        RecordingTransportListener listener = new RecordingTransportListener();
        GetTask task = new GetTask(URI.create("repo/file.txt")).setListener(listener);
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(0L, listener.getDataOffset());
        assertEquals(4L, listener.getDataLength());
        assertEquals(1, listener.getStartedCount());
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals(task.getDataString(), listener.getBaos().toString(StandardCharsets.UTF_8));
    }

    @Test
    protected void testGet_ToFile() throws Exception {
        File file = tempFile("failure");
        RecordingTransportListener listener = new RecordingTransportListener();
        GetTask task = new GetTask(URI.create("repo/file.txt"))
                .setDataPath(file.toPath())
                .setListener(listener);
        transporter.get(task);
        assertEquals("test", TestFileUtils.readString(file));
        assertEquals(0L, listener.getDataOffset());
        assertEquals(4L, listener.getDataLength());
        assertEquals(1, listener.getStartedCount());
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals("test", listener.getBaos().toString(StandardCharsets.UTF_8));
    }

    @Test
    protected void testGet_ToFileTimestamp() throws Exception {
        File file = tempFile("failure");
        RecordingTransportListener listener = new RecordingTransportListener();
        GetTask task = new GetTask(URI.create("repo/dir/oldFile.txt"))
                .setDataPath(file.toPath())
                .setListener(listener);
        transporter.get(task);
        assertEquals("oldTest", TestFileUtils.readString(file));
        assertEquals(0L, listener.getDataOffset());
        assertEquals(7L, listener.getDataLength());
        assertEquals(1, listener.getStartedCount());
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals("oldTest", listener.getBaos().toString(StandardCharsets.UTF_8));
        assertEquals(OLD_FILE_TIMESTAMP, file.lastModified());
    }

    @Test
    protected void testGet_AcceptsRfc9457() throws Exception {
        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        String accept = httpServer.getLogEntries().get(0).getRequestHeaders().get("Accept");
        assertNotNull(accept, "Missing Accept header when retrieving artifact");
        assertTrue(
                accept.contains("application/problem+json"),
                "Expected Accept header to contain application/problem+json, but was: " + accept);
    }

    @Test
    protected void testGet_ParseRfc9457() throws Exception {
        // use Maven Central (Cloudflare CDN) as endpoints that return RFC 9457 responses
        newTransporter("https://repo.maven.apache.org");
        try {
            // https://blog.cloudflare.com/rfc-9457-agent-error-pages/#how-to-use-it
            GetTask task = new GetTask(URI.create("cdn-cgi/error/1020"));
            transporter.get(task);
            fail("Should have throw HttpRFC9457Exception");
        } catch (HttpRFC9457Exception e) {
            // Expected exception, verify the content of the RFC 9457 message.
            assertEquals(403, e.getStatusCode());
            assertEquals("Error 1020: Access denied", e.getPayload().getTitle());
            assertEquals(
                    "The request was blocked by a Cloudflare firewall rule configured by the site owner.",
                    e.getPayload().getDetail());
        }
    }

    /**
     * Provides compression algorithms supported by the transporter implementation.
     * This should be the string value passed in the {@code Accept-Encoding} header.
     *
     * @return stream of supported compression algorithm names
     * @see <a href="https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Accept-Encoding#directives">Accept-Encoding directives</a>
     */
    protected abstract Stream<String> supportedCompressionAlgorithms();

    protected boolean exposeContentCodingInTransportProperties() {
        return true;
    }

    @ParameterizedTest
    // DEFLATE isn't supported by Jetty server (https://github.com/jetty/jetty.project/issues/280)
    @ValueSource(strings = {"br", "gzip", "zstd"})
    protected void testGet_WithCompression(String encoding) throws Exception {
        assumeTrue(
                supportedCompressionAlgorithms().anyMatch(supported -> supported.equals(encoding)),
                () -> "Transporter does not support compression algorithm: " + encoding);
        RecordingTransportListener listener = new RecordingTransportListener();
        // requires a file with at least 48/50 bytes (otherwise compression is disabled,
        // https://github.com/jetty/jetty.project/blob/2264d3d9f9586f3e5e9040fba779ed72e931cb46/jetty-core/jetty-compression/jetty-compression-brotli/src/main/java/org/eclipse/jetty/compression/brotli/BrotliCompression.java#L61)
        GetTask task = new GetTask(URI.create(encoding + "/repo/compressible-file.xml")).setListener(listener);
        transporter.get(task);
        String acceptEncoding =
                httpServer.getLogEntries().get(0).getRequestHeaders().get("Accept-Encoding");
        assertNotNull(acceptEncoding, "Missing Accept-Encoding header when retrieving pom");
        assertTrue(acceptEncoding.contains(encoding));
        // check original response header sent by server (client transparently handles compression and removes it)
        // see https://issues.apache.org/jira/browse/HTTPCORE-792
        // and https://github.com/mizosoft/methanol/issues/182
        for (HttpServer.LogEntry log : httpServer.getLogEntries()) {
            assertEquals(encoding, log.getResponseHeaders().get("Content-Encoding"));
        }
        String expectedResourceData;
        try (InputStream is = getCompressibleFileStream()) {
            expectedResourceData = new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertEquals(expectedResourceData, task.getDataString());
        assertEquals(0L, listener.getDataOffset());
        // data length is unknown as chunked transfer encoding is used with compression
        assertEquals(-1, listener.getDataLength());
        assertEquals(1, listener.getStartedCount());
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals(task.getDataString(), listener.getBaos().toString(StandardCharsets.UTF_8));
        if (exposeContentCodingInTransportProperties()) {
            assertEquals(encoding, listener.getTransportProperties().get(HttpTransportProperty.Key.CONTENT_CODING));
        }
    }

    @Test
    protected void testGet_EmptyResource() throws Exception {
        File file = tempFile("failure");
        RecordingTransportListener listener = new RecordingTransportListener();
        GetTask task = new GetTask(URI.create("repo/empty.txt"))
                .setDataPath(file.toPath())
                .setListener(listener);
        transporter.get(task);
        assertEquals("", TestFileUtils.readString(file));
        assertEquals(0L, listener.getDataOffset());
        assertEquals(0L, listener.getDataLength());
        assertEquals(1, listener.getStartedCount());
        assertEquals(0, listener.getProgressedCount());
        assertEquals("", listener.getBaos().toString(StandardCharsets.UTF_8));
    }

    @Test
    protected void testGet_EncodedResourcePath() throws Exception {
        GetTask task = new GetTask(URI.create("repo/some%20space.txt"));
        transporter.get(task);
        assertEquals("space", task.getDataString());
    }

    @Test
    protected void testGet_Authenticated() throws Exception {
        httpServer.setAuthentication("testuser", "testpass");
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();
        newTransporter(httpServer.getHttpUrl());
        RecordingTransportListener listener = new RecordingTransportListener();
        GetTask task = new GetTask(URI.create("repo/file.txt")).setListener(listener);
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(0L, listener.getDataOffset());
        assertEquals(4L, listener.getDataLength());
        assertEquals(1, listener.getStartedCount());
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals(task.getDataString(), listener.getBaos().toString(StandardCharsets.UTF_8));
    }

    private static Authentication tokenAuth(String header, String token) {
        AuthenticationBuilder builder = new AuthenticationBuilder();
        return ("Authorization".equals(header) ? builder.addBearerToken(token) : builder.addTokenHeader(header, token))
                .build();
    }

    @ParameterizedTest
    @CsvSource({"Authorization, Bearer testtoken", "Private-Token, testtoken"})
    protected void testGet_TokenAuthentication(String header, String value) throws Exception {
        httpServer.setTokenAuthentication(header, value);
        auth = tokenAuth(header, "wrongtoken");
        newTransporter(httpServer.getHttpUrl());
        HttpTransporterException e = assertThrows(
                HttpTransporterException.class, () -> transporter.get(new GetTask(URI.create("repo/file.txt"))));
        assertEquals(401, e.getStatusCode());

        auth = tokenAuth(header, "testtoken");
        session.setConfigProperty(ConfigurationProperties.HTTP_HEADERS, Map.of(header.toLowerCase(), "wrong"));
        newTransporter(httpServer.getHttpUrl());
        RecordingTransportListener listener = new RecordingTransportListener();
        GetTask task = new GetTask(URI.create("repo/file.txt")).setListener(listener);
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(1, listener.getStartedCount());
    }

    private static Authentication cfAccessAuth(String secret) {
        // Cloudflare Access service token: both headers are required
        return new AuthenticationBuilder()
                .addTokenHeader("CF-Access-Client-Id", "client-id")
                .addTokenHeader("CF-Access-Client-Secret", secret)
                .build();
    }

    @Test
    protected void testGet_MultipleTokenHeaders() throws Exception {
        httpServer.setTokenAuthentication("CF-Access-Client-Id", "client-id");
        httpServer.setTokenAuthentication("CF-Access-Client-Secret", "client-secret");
        auth = cfAccessAuth("wrong-secret");
        newTransporter(httpServer.getHttpUrl());
        HttpTransporterException e = assertThrows(
                HttpTransporterException.class, () -> transporter.get(new GetTask(URI.create("repo/file.txt"))));
        assertEquals(401, e.getStatusCode());

        auth = cfAccessAuth("client-secret");
        newTransporter(httpServer.getHttpUrl());
        RecordingTransportListener listener = new RecordingTransportListener();
        GetTask task = new GetTask(URI.create("repo/file.txt")).setListener(listener);
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(1, listener.getStartedCount());
    }

    @ParameterizedTest
    @CsvSource({"Authorization, Bearer testtoken", "Private-Token, testtoken"})
    protected void testGet_TokenWithBasic(String header, String value) throws Exception {
        // Authorization token takes precedence over username and password, any other token header goes along
        httpServer.setAuthentication("Authorization".equals(header) ? null : "testuser", "testpass");
        httpServer.setTokenAuthentication(header, value);
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .addCustom(tokenAuth(header, "testtoken"))
                .build();
        newTransporter(httpServer.getHttpUrl());
        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
    }

    @ParameterizedTest
    @CsvSource({"Authorization, Bearer testtoken", "Private-Token, testtoken"})
    protected void testGet_TokenWithPreemptiveBasic(String header, String value) throws Exception {
        session.setConfigProperty(ConfigurationProperties.HTTP_PREEMPTIVE_AUTH, true);
        testGet_TokenWithBasic(header, value);
        if ("Authorization".equals(header)) {
            // preemptive Basic credentials must neither replace nor accompany an Authorization token
            for (HttpServer.LogEntry entry : httpServer.getLogEntries()) {
                assertEquals(value, entry.getRequestHeaders().get("Authorization"), entry.getPath());
            }
        }
    }

    @Test
    protected void testGet_Unauthenticated() throws Exception {
        httpServer.setAuthentication("testuser", "testpass");
        try {
            transporter.get(new GetTask(URI.create("repo/file.txt")));
            fail("Expected error");
        } catch (HttpTransporterException e) {
            assertEquals(401, e.getStatusCode());
            assertEquals(Transporter.ERROR_OTHER, transporter.classify(e));
        }
    }

    @Test
    protected void testGet_ProxyAuthenticated() throws Exception {
        httpServer.setProxyAuthentication("testuser", "testpass");
        Authentication auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();
        proxy = new Proxy(Proxy.TYPE_HTTP, httpServer.getHost(), httpServer.getHttpPort(), auth);
        newTransporter("http://bad.localhost:1/");
        RecordingTransportListener listener = new RecordingTransportListener();
        GetTask task = new GetTask(URI.create("repo/file.txt")).setListener(listener);
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(0L, listener.getDataOffset());
        assertEquals(4L, listener.getDataLength());
        assertEquals(1, listener.getStartedCount());
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals(task.getDataString(), listener.getBaos().toString(StandardCharsets.UTF_8));
    }

    @Test
    protected void testGet_AuthenticationWithoutUsername() throws Exception {
        // authentication present (e.g. only TLS material) but no username: no Basic credentials must be made up
        session.setConfigProperty(ConfigurationProperties.HTTP_PREEMPTIVE_AUTH, true);
        auth = new AuthenticationBuilder().addString("custom", "value").build();
        newTransporter(httpServer.getHttpUrl());
        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertNull(httpServer.getLogEntries().get(0).getRequestHeaders().get("Authorization"));
    }

    @Test
    protected void testGet_AuthenticatedWithoutPassword() throws Exception {
        httpServer.setAuthentication("testuser", "");
        auth = new AuthenticationBuilder().addUsername("testuser").build();
        newTransporter(httpServer.getHttpUrl());
        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
    }

    @Test
    protected void testGet_PreemptiveAuthenticatedWithoutPassword() throws Exception {
        session.setConfigProperty(ConfigurationProperties.HTTP_PREEMPTIVE_AUTH, true);
        testGet_AuthenticatedWithoutPassword();
        if (supportsPreemptiveAuth()) {
            // the credentials, with an empty password, are already on the first request
            assertEquals(
                    "Basic " + Base64.getEncoder().encodeToString("testuser:".getBytes(StandardCharsets.ISO_8859_1)),
                    httpServer.getLogEntries().get(0).getRequestHeaders().get("Authorization"));
        }
    }

    @Test
    protected void testGet_PreemptiveProxyAuthenticatedWithoutPassword() throws Exception {
        session.setConfigProperty(ConfigurationProperties.HTTP_PREEMPTIVE_AUTH, true);
        testGet_ProxyAuthenticatedWithoutPassword();
    }

    @Test
    protected void testGet_AuthenticationWithoutUsernameChallenged() throws Exception {
        // the server asks for credentials, but the authentication has none: fail with 401, without made up credentials
        httpServer.setAuthentication("testuser", "testpass");
        auth = new AuthenticationBuilder().addString("custom", "value").build();
        newTransporter(httpServer.getHttpUrl());
        Exception e = assertThrows(Exception.class, () -> transporter.get(new GetTask(URI.create("repo/file.txt"))));
        assertTrue(e instanceof HttpTransporterException, () -> "Expected HTTP 401, got " + e);
        assertEquals(401, ((HttpTransporterException) e).getStatusCode());
        httpServer
                .getLogEntries()
                .forEach(entry -> assertNull(entry.getRequestHeaders().get("Authorization")));
    }

    @Test
    protected void testGet_ProxyAuthenticatedWithoutPassword() throws Exception {
        httpServer.setProxyAuthentication("testuser", "");
        Authentication auth =
                new AuthenticationBuilder().addUsername("testuser").build();
        proxy = new Proxy(Proxy.TYPE_HTTP, httpServer.getHost(), httpServer.getHttpPort(), auth);
        newTransporter("http://bad.localhost:1/");
        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
    }

    @Test
    protected void testGet_ProxyAuthenticationWithoutUsername() throws Exception {
        session.setConfigProperty(ConfigurationProperties.HTTP_PREEMPTIVE_AUTH, true);
        Authentication auth =
                new AuthenticationBuilder().addString("custom", "value").build();
        proxy = new Proxy(Proxy.TYPE_HTTP, httpServer.getHost(), httpServer.getHttpPort(), auth);
        newTransporter("http://bad.localhost:1/");
        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertNull(httpServer.getLogEntries().get(0).getRequestHeaders().get("Proxy-Authorization"));
    }

    @Test
    protected void testGet_ProxyUnauthenticated() throws Exception {
        httpServer.setProxyAuthentication("testuser", "testpass");
        proxy = new Proxy(Proxy.TYPE_HTTP, httpServer.getHost(), httpServer.getHttpPort());
        newTransporter("http://bad.localhost:1/");
        try {
            transporter.get(new GetTask(URI.create("repo/file.txt")));
            fail("Expected error");
        } catch (HttpTransporterException e) {
            assertEquals(407, e.getStatusCode());
            assertEquals(Transporter.ERROR_OTHER, transporter.classify(e));
        }
    }

    @Test
    protected void testGet_RFC9457Response() throws Exception {
        try {
            transporter.get(new GetTask(URI.create("rfc9457/file.txt")));
            fail("Expected error");
        } catch (HttpRFC9457Exception e) {
            assertEquals(403, e.getStatusCode());
            assertEquals(e.getPayload().getType(), URI.create("https://example.com/probs/out-of-credit"));
            assertEquals(403, e.getPayload().getStatus());
            assertEquals("You do not have enough credit.", e.getPayload().getTitle());
            assertEquals(
                    "Your current balance is 30, but that costs 50.",
                    e.getPayload().getDetail());
            assertEquals(URI.create("/account/12345/msgs/abc"), e.getPayload().getInstance());
        }
    }

    @Test
    protected void testGet_RFC9457Response_with_missing_fields() throws Exception {
        try {
            transporter.get(new GetTask(URI.create("rfc9457/missing_fields.txt")));
            fail("Expected error");
        } catch (HttpRFC9457Exception e) {
            assertEquals(403, e.getStatusCode());
            assertEquals(e.getPayload().getType(), URI.create("about:blank"));
            assertNull(e.getPayload().getStatus());
            assertNull(e.getPayload().getTitle());
            assertNull(e.getPayload().getDetail());
            assertNull(e.getPayload().getInstance());
        }
    }

    @Test
    protected void testGet_SSL() throws Exception {
        httpServer.addHttp2ConnectorWithMutualTLS();
        newTransporter(httpServer.getHttpsUrl());
        RecordingTransportListener listener = new RecordingTransportListener();
        GetTask task = new GetTask(URI.create("repo/file.txt")).setListener(listener);
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(0L, listener.getDataOffset());
        assertEquals(4L, listener.getDataLength());
        assertEquals(1, listener.getStartedCount());
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals(task.getDataString(), listener.getBaos().toString(StandardCharsets.UTF_8));
        if (exposeContentCodingInTransportProperties()) {
            assertEquals(
                    HttpTransportProperty.SslProtocol.TLS_1_3,
                    listener.getTransportProperties().get(HttpTransportProperty.Key.SSL_PROTOCOL));
            assertEquals(
                    "TLS_AES_256_GCM_SHA384",
                    listener.getTransportProperties().get(HttpTransportProperty.Key.SSL_CIPHER_SUITE));
        }
    }

    @Test
    protected void testGet_SSL_WithServerErrors() throws Exception {
        httpServer.setServerErrorsBeforeWorks(1);
        httpServer.addHttp2ConnectorWithMutualTLS();
        newTransporter(httpServer.getHttpsUrl());
        for (int i = 1; i < 3; i++) {
            try {
                RecordingTransportListener listener = new RecordingTransportListener();
                GetTask task = new GetTask(URI.create("repo/file.txt")).setListener(listener);
                transporter.get(task);
                assertEquals("test", task.getDataString());
                assertEquals(0L, listener.getDataOffset());
                assertEquals(4L, listener.getDataLength());
                assertEquals(1, listener.getStartedCount());
                assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
                assertEquals(task.getDataString(), listener.getBaos().toString(StandardCharsets.UTF_8));
            } catch (HttpTransporterException e) {
                assertEquals(500, e.getStatusCode());
            }
        }
    }

    @Test
    protected void testGet_HTTPS_Unknown_SecurityMode() throws Exception {
        session.setConfigProperty(ConfigurationProperties.HTTPS_SECURITY_MODE, "unknown");
        httpServer.addHttp2Connector();
        try {
            newTransporter(httpServer.getHttpsUrl());
            fail("Unsupported security mode");
        } catch (IllegalArgumentException a) {
            // good
        }
    }

    @Test
    protected void testGet_HTTPS_Insecure_SecurityMode() throws Exception {
        // we have to reset the default ssl context to avoid the default truststore being used, which would make the
        // test pass even if the security mode is not set to insecure
        SSLContext.setDefault(defaultSslContext);
        try {
            session.setConfigProperty(
                    ConfigurationProperties.HTTPS_SECURITY_MODE, ConfigurationProperties.HTTPS_SECURITY_MODE_INSECURE);
            httpServer.addHttp2Connector();
            newTransporter(httpServer.getHttpsUrl());
            RecordingTransportListener listener = new RecordingTransportListener();
            GetTask task = new GetTask(URI.create("repo/file.txt")).setListener(listener);
            transporter.get(task);
            assertEquals("test", task.getDataString());
            assertEquals(0L, listener.getDataOffset());
            assertEquals(4L, listener.getDataLength());
            assertEquals(1, listener.getStartedCount());
            assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
            assertEquals(task.getDataString(), listener.getBaos().toString(StandardCharsets.UTF_8));
        } finally {
            // restore the default SSL context used for all other tests
            SSLContext.setDefault(SslTestSupport.createClientSSLContext());
        }
    }

    @Test
    protected void testGet_HTTPS_HTTP2Only_Insecure_SecurityMode() throws Exception {
        assumeTrue(supportsHttp2(), "Transporter does not support HTTP/2");
        // we have to reset the default ssl context to avoid the default truststore being used, which would make the
        // test pass even if the security mode is not set to insecure
        SSLContext.setDefault(defaultSslContext);
        try {
            session.setConfigProperty(ConfigurationProperties.HTTP_VERSION, ConfigurationProperties.HttpVersion.HTTP_2);
            session.setConfigProperty(
                    ConfigurationProperties.HTTPS_SECURITY_MODE, ConfigurationProperties.HTTPS_SECURITY_MODE_INSECURE);
            httpServer.addHttp2OnlyConnector();
            newTransporter(httpServer.getHttpsUrl());
            RecordingTransportListener listener = new RecordingTransportListener();
            GetTask task = new GetTask(URI.create("repo/file.txt")).setListener(listener);
            transporter.get(task);
            assertEquals("test", task.getDataString());
            assertEquals(0L, listener.getDataOffset());
            assertEquals(4L, listener.getDataLength());
            assertEquals(1, listener.getStartedCount());
            assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
            assertEquals(task.getDataString(), listener.getBaos().toString(StandardCharsets.UTF_8));
            httpServer.getLogEntries().forEach(log -> {
                assertEquals(HttpVersion.HTTP_2, log.getVersion());
            });
        } finally {
            // restore the default SSL context used for all other tests
            SSLContext.setDefault(SslTestSupport.createClientSSLContext());
        }
    }

    @Test
    protected void testGet_HTTP3Only() throws Exception {
        assumeTrue(supportsHttp3(), "Transporter does not support HTTP/3");
        session.setConfigProperty(ConfigurationProperties.HTTP_VERSION, ConfigurationProperties.HttpVersion.HTTP_3);
        httpServer.addHttp3Connector(false);
        httpServer.start();
        newTransporter(httpServer.getHttp3Url());
        RecordingTransportListener listener = new RecordingTransportListener();
        GetTask task = new GetTask(URI.create("repo/file.txt")).setListener(listener);
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(0L, listener.getDataOffset());
        assertEquals(4L, listener.getDataLength());
        assertEquals(1, listener.getStartedCount());
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals(task.getDataString(), listener.getBaos().toString(StandardCharsets.UTF_8));
        httpServer.getLogEntries().forEach(log -> {
            assertEquals(HttpVersion.HTTP_3, log.getVersion());
        });
    }

    @Test
    protected void testGet_HTTP3() throws Exception {
        assumeTrue(supportsHttp3(), "Transporter does not support HTTP/3");
        session.setConfigProperty(ConfigurationProperties.HTTP_VERSION, ConfigurationProperties.HttpVersion.HTTP_3);
        // both HTTP2 and HTTP3 endpoints are available at the same port
        // reserve a port free for both TCP and UDP, as the same-numbered UDP port of an OS-assigned TCP port may be
        // taken (https://github.com/apache/maven-resolver/issues/2036)
        int port = httpServer.findFreeTcpAndUdpPort();
        httpServer.addHttp2OnlyConnectorWithMutualTLS(port);
        httpServer.addHttp3Connector(false, port);
        // alt-svc header should point to http/3
        httpServer.start();
        newTransporter(httpServer.getHttp3Url());
        RecordingTransportListener listener = new RecordingTransportListener();
        GetTask task = new GetTask(URI.create("repo/file.txt")).setListener(listener);
        // issue 2 requests to ensure that the second request is HTTP/3 (the first one may be HTTP/2 if the TCP
        // connection is faster)
        transporter.get(task);
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(0L, listener.getDataOffset());
        assertEquals(4L, listener.getDataLength());
        assertEquals(2, listener.getStartedCount());
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals(task.getDataString(), listener.getBaos().toString(StandardCharsets.UTF_8));
        // the last request should be HTTP/3 finally
        assertEquals(
                HttpVersion.HTTP_3,
                httpServer
                        .getLogEntries()
                        .get(httpServer.getLogEntries().size() - 1)
                        .getVersion());
    }

    @Test
    protected void testGet_HTTP3FallbackToHTTP2() throws Exception {
        assumeTrue(supportsHttp3(), "Transporter does not support HTTP/3");
        session.setConfigProperty(ConfigurationProperties.HTTP_VERSION, ConfigurationProperties.HttpVersion.HTTP_3);
        httpServer.addHttp2OnlyConnectorWithMutualTLS();
        httpServer.start();
        newTransporter(httpServer.getHttpsUrl());
        RecordingTransportListener listener = new RecordingTransportListener();
        GetTask task = new GetTask(URI.create("repo/file.txt")).setListener(listener);
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(0L, listener.getDataOffset());
        assertEquals(4L, listener.getDataLength());
        assertEquals(1, listener.getStartedCount());
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals(task.getDataString(), listener.getBaos().toString(StandardCharsets.UTF_8));
        assertEquals(
                HttpTransportProperty.HttpVersion.HTTP_2,
                listener.getTransportProperties().get(HttpTransportProperty.Key.HTTP_VERSION));
        httpServer.getLogEntries().forEach(log -> {
            assertEquals(HttpVersion.HTTP_2, log.getVersion());
        });
    }

    @Test
    protected void testGet_Redirect() throws Exception {
        httpServer.addHttp2ConnectorWithMutualTLS();
        RecordingTransportListener listener = new RecordingTransportListener();
        GetTask task = new GetTask(URI.create("redirect/file.txt?scheme=https")).setListener(listener);
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(0L, listener.getDataOffset());
        assertEquals(4L, listener.getDataLength());
        assertEquals(1, listener.getStartedCount());
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals(task.getDataString(), listener.getBaos().toString(StandardCharsets.UTF_8));
    }

    @Test
    protected void testGet_Redirect_ModeNone() throws Exception {
        session.setConfigProperty(
                ConfigurationProperties.HTTP_REDIRECT_MODE + ".test", ConfigurationProperties.RedirectMode.NONE);
        newTransporter(httpServer.getHttpUrl());

        assertThrows(Exception.class, () -> transporter.get(new GetTask(URI.create("redirect/file.txt"))));
        assertEquals(1, httpServer.getLogEntries().size());
    }

    @Test
    protected void testGet_Redirect_ModeSameAuthority() throws Exception {
        session.setConfigProperty(
                ConfigurationProperties.HTTP_REDIRECT_MODE + ".test",
                ConfigurationProperties.RedirectMode.SAME_AUTHORITY);
        newTransporter(httpServer.getHttpUrl());

        GetTask task = new GetTask(URI.create("redirect/file.txt"));
        transporter.get(task);

        assertEquals("test", task.getDataString());
        assertEquals(2, httpServer.getLogEntries().size());
    }

    @Test
    protected void testGet_Redirect_ModeSameAuthorityRefusesDifferentAuthority() throws Exception {
        session.setConfigProperty(
                ConfigurationProperties.HTTP_REDIRECT_MODE + ".test",
                ConfigurationProperties.RedirectMode.SAME_AUTHORITY);
        newTransporter(httpServer.getHttpUrl());

        assertThrows(
                Exception.class, () -> transporter.get(new GetTask(URI.create("redirect/file.txt?host=127.0.0.1"))));
        assertEquals(1, httpServer.getLogEntries().size());
    }

    @Test
    protected void testGet_Redirect_ModeAnyAllowsDifferentAuthority() throws Exception {
        session.setConfigProperty(ConfigurationProperties.HTTP_REDIRECT_MODE, ConfigurationProperties.RedirectMode.ANY);
        newTransporter(httpServer.getHttpUrl());

        GetTask task = new GetTask(URI.create("redirect/file.txt?host=127.0.0.1"));
        transporter.get(task);

        assertEquals("test", task.getDataString());
        assertEquals(2, httpServer.getLogEntries().size());
    }

    @Test
    protected void testGet_Redirect_OriginScopedHeadersByDefault() throws Exception {
        Map<String, String> headers = Map.of("X-Secret", "secret");
        session.setConfigProperty(ConfigurationProperties.HTTP_HEADERS + ".test", headers);
        newTransporter(httpServer.getHttpUrl());

        transporter.get(new GetTask(URI.create("redirect/file.txt?host=127.0.0.1")));

        assertEquals(2, httpServer.getLogEntries().size());
        assertEquals(
                "secret", httpServer.getLogEntries().get(0).getRequestHeaders().get("X-Secret"));
        assertNull(httpServer.getLogEntries().get(1).getRequestHeaders().get("X-Secret"));
    }

    @Test
    protected void testGet_Redirect_OriginScopedHeadersDisabled() throws Exception {
        Map<String, String> headers = Map.of("X-Secret", "secret");
        session.setConfigProperty(ConfigurationProperties.HTTP_HEADERS + ".test", headers);
        session.setConfigProperty(ConfigurationProperties.HTTP_ORIGIN_SCOPED_HEADERS, false);
        newTransporter(httpServer.getHttpUrl());

        transporter.get(new GetTask(URI.create("redirect/file.txt?host=127.0.0.1")));

        assertEquals(2, httpServer.getLogEntries().size());
        assertEquals(
                "secret", httpServer.getLogEntries().get(0).getRequestHeaders().get("X-Secret"));
        assertEquals(
                "secret", httpServer.getLogEntries().get(1).getRequestHeaders().get("X-Secret"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    protected void testGet_Redirect_OriginScopedAuthenticationNotReplayed(boolean scoped) throws Exception {
        // credentials are authentication, not configured headers: they must stay on the origin regardless
        session.setConfigProperty(ConfigurationProperties.HTTP_ORIGIN_SCOPED_HEADERS, scoped);
        httpServer.setAuthentication("testuser", "testpass");
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();
        newTransporter(httpServer.getHttpUrl());

        assertThrows(
                Exception.class, () -> transporter.get(new GetTask(URI.create("redirect/file.txt?host=127.0.0.1"))));

        HttpServer.LogEntry redirectTarget =
                httpServer.getLogEntries().get(httpServer.getLogEntries().size() - 1);
        assertTrue(redirectTarget.getPath().startsWith("/repo/file.txt"));
        assertNull(redirectTarget.getRequestHeaders().get("Authorization"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    protected void testGet_Redirect_OriginScopedPreemptiveAuthenticationNotSent(boolean scoped) throws Exception {
        // preemptively sent credentials must stay on the origin as well, regardless of origin scoped headers
        session.setConfigProperty(ConfigurationProperties.HTTP_ORIGIN_SCOPED_HEADERS, scoped);
        session.setConfigProperty(ConfigurationProperties.HTTP_PREEMPTIVE_AUTH, true);
        httpServer.setAuthentication("testuser", "testpass");
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();
        newTransporter(httpServer.getHttpUrl());

        assertThrows(
                Exception.class, () -> transporter.get(new GetTask(URI.create("redirect/file.txt?host=127.0.0.1"))));

        HttpServer.LogEntry origin = httpServer.getLogEntries().get(0);
        assertTrue(origin.getPath().startsWith("/redirect/file.txt"));
        if (supportsPreemptiveAuth()) {
            assertNotNull(
                    origin.getRequestHeaders().get("Authorization"), "preemptive auth must be sent to the origin");
        }
        HttpServer.LogEntry redirectTarget =
                httpServer.getLogEntries().get(httpServer.getLogEntries().size() - 1);
        assertTrue(redirectTarget.getPath().startsWith("/repo/file.txt"));
        assertNull(redirectTarget.getRequestHeaders().get("Authorization"));
    }

    @ParameterizedTest
    @CsvSource({"Authorization, true", "Authorization, false", "Private-Token, true", "Private-Token, false"})
    protected void testGet_Redirect_TokenNotReplayed(String header, boolean scoped) throws Exception {
        String value = "Authorization".equals(header) ? "Bearer testtoken" : "testtoken";
        session.setConfigProperty(ConfigurationProperties.HTTP_ORIGIN_SCOPED_HEADERS, scoped);
        httpServer.setTokenAuthentication(header, value);
        auth = tokenAuth(header, "testtoken");
        newTransporter(httpServer.getHttpUrl());

        assertThrows(
                Exception.class, () -> transporter.get(new GetTask(URI.create("redirect/file.txt?host=127.0.0.1"))));

        assertEquals(
                value, httpServer.getLogEntries().get(0).getRequestHeaders().get(header));
        HttpServer.LogEntry redirectTarget =
                httpServer.getLogEntries().get(httpServer.getLogEntries().size() - 1);
        assertTrue(redirectTarget.getPath().startsWith("/repo/file.txt"));
        assertNull(redirectTarget.getRequestHeaders().get(header));
    }

    @ParameterizedTest
    @CsvSource({"Authorization, true", "Authorization, false", "Private-Token, true", "Private-Token, false"})
    protected void testGet_Redirect_SameOriginKeepsToken(String header, boolean scoped) throws Exception {
        String value = "Authorization".equals(header) ? "Bearer testtoken" : "testtoken";
        session.setConfigProperty(ConfigurationProperties.HTTP_ORIGIN_SCOPED_HEADERS, scoped);
        httpServer.setTokenAuthentication(header, value);
        auth = tokenAuth(header, "testtoken");
        newTransporter(httpServer.getHttpUrl());
        GetTask task = new GetTask(URI.create("redirect/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
    }

    @ParameterizedTest
    @CsvSource({"Authorization, true", "Authorization, false", "Private-Token, true", "Private-Token, false"})
    protected void testGet_Redirect_TokenRestoredOnReturnToOrigin(String header, boolean scoped) throws Exception {
        String value = "Authorization".equals(header) ? "Bearer testtoken" : "testtoken";
        session.setConfigProperty(ConfigurationProperties.HTTP_ORIGIN_SCOPED_HEADERS, scoped);
        httpServer.setTokenAuthentication(header, value);
        auth = tokenAuth(header, "testtoken");
        newTransporter(httpServer.getHttpUrl());
        // repository origin -> 127.0.0.1 (another origin) -> back to repository origin
        GetTask task = new GetTask(URI.create("redirect/file.txt?host=127.0.0.1&then=" + httpServer.getHost()));
        transporter.get(task);
        assertEquals("test", task.getDataString());
        HttpServer.LogEntry away = httpServer.getLogEntries().stream()
                .filter(e -> e.getPath().startsWith("/bounce/"))
                .findFirst()
                .orElseThrow(AssertionError::new);
        assertNull(away.getRequestHeaders().get(header));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    protected void testGet_Redirect_PreemptiveAuthenticationWithTokenNotSent(boolean scoped) throws Exception {
        // a token header makes some transports follow redirects themselves: preemptive Basic must not leak either
        session.setConfigProperty(ConfigurationProperties.HTTP_ORIGIN_SCOPED_HEADERS, scoped);
        session.setConfigProperty(ConfigurationProperties.HTTP_PREEMPTIVE_AUTH, true);
        httpServer.setAuthentication("testuser", "testpass");
        httpServer.setTokenAuthentication("Private-Token", "testtoken");
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .addTokenHeader("Private-Token", "testtoken")
                .build();
        newTransporter(httpServer.getHttpUrl());

        assertThrows(
                Exception.class, () -> transporter.get(new GetTask(URI.create("redirect/file.txt?host=127.0.0.1"))));

        HttpServer.LogEntry redirectTarget =
                httpServer.getLogEntries().get(httpServer.getLogEntries().size() - 1);
        assertTrue(redirectTarget.getPath().startsWith("/repo/file.txt"));
        assertNull(redirectTarget.getRequestHeaders().get("Authorization"));
        assertNull(redirectTarget.getRequestHeaders().get("Private-Token"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    protected void testGet_Redirect_MultipleTokenHeadersNotReplayed(boolean scoped) throws Exception {
        session.setConfigProperty(ConfigurationProperties.HTTP_ORIGIN_SCOPED_HEADERS, scoped);
        httpServer.setTokenAuthentication("CF-Access-Client-Id", "client-id");
        httpServer.setTokenAuthentication("CF-Access-Client-Secret", "client-secret");
        auth = cfAccessAuth("client-secret");
        newTransporter(httpServer.getHttpUrl());

        assertThrows(
                Exception.class, () -> transporter.get(new GetTask(URI.create("redirect/file.txt?host=127.0.0.1"))));

        Map<String, String> origin = httpServer.getLogEntries().get(0).getRequestHeaders();
        assertEquals("client-id", origin.get("CF-Access-Client-Id"));
        assertEquals("client-secret", origin.get("CF-Access-Client-Secret"));
        HttpServer.LogEntry redirectTarget =
                httpServer.getLogEntries().get(httpServer.getLogEntries().size() - 1);
        assertTrue(redirectTarget.getPath().startsWith("/repo/file.txt"));
        assertNull(redirectTarget.getRequestHeaders().get("CF-Access-Client-Id"));
        assertNull(redirectTarget.getRequestHeaders().get("CF-Access-Client-Secret"));
    }

    private void configureSigner() {
        session.setConfigProperty(
                ConfigurationProperties.HTTP_REQUEST_SIGNER, ConfigurationProperties.HTTP_REQUEST_SIGNER_AWS_SIGV4);
        session.setConfigProperty(ConfigurationProperties.HTTP_AWS_REGION, "us-east-1");
    }

    /**
     * The repository authentication of a signed repository: username and password are the access key and secret key,
     * plus the Private-Token token header.
     */
    private static Authentication signingKeysAndToken() {
        return new AuthenticationBuilder()
                .addUsername("AKIDEXAMPLE")
                .addPassword("secret-key-value")
                .addTokenHeader("Private-Token", "testtoken")
                .build();
    }

    private static boolean isSignature(String authorization) {
        return authorization != null && authorization.startsWith("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/");
    }

    private static void assertSigned(HttpServer.LogEntry entry) {
        Map<String, String> headers = entry.getRequestHeaders();
        assertTrue(isSignature(headers.get("Authorization")), "signed " + entry.getPath());
        assertNotNull(headers.get("x-amz-date"));
        assertEquals("UNSIGNED-PAYLOAD", headers.get("x-amz-content-sha256"));
    }

    private static void assertNoSignatureNorToken(HttpServer.LogEntry entry) {
        Map<String, String> headers = entry.getRequestHeaders();
        assertNull(headers.get("Authorization"), entry.getPath());
        assertNull(headers.get("x-amz-date"), entry.getPath());
        assertNull(headers.get("x-amz-content-sha256"), entry.getPath());
        assertNull(headers.get("x-amz-security-token"), entry.getPath());
        assertNull(headers.get("Private-Token"), entry.getPath());
    }

    @ParameterizedTest
    @CsvSource({
        "token, Authorization",
        "configured, Authorization",
        "configured, authorization",
        "configured, X-Amz-Date",
        "configured, x-amz-content-sha256"
    })
    protected void testSigner_RejectsHeadersTheSignerOwns(String how, String header) {
        assumeTrue(supportsRequestSigner());
        configureSigner();
        auth = new AuthenticationBuilder()
                .addUsername("AKIDEXAMPLE")
                .addPassword("secret-key-value")
                .build();
        if ("token".equals(how)) {
            auth = new AuthenticationBuilder()
                    .addUsername("AKIDEXAMPLE")
                    .addPassword("secret-key-value")
                    .addCustom(tokenAuth(header, "leaky-header-secret"))
                    .build();
        } else {
            session.setConfigProperty(ConfigurationProperties.HTTP_HEADERS, Map.of(header, "leaky-header-secret"));
        }
        IllegalArgumentException e =
                assertThrows(IllegalArgumentException.class, () -> newTransporter(httpServer.getHttpUrl()));
        assertTrue(e.getMessage().contains("test"), e.getMessage());
        assertTrue(e.getMessage().contains(header), e.getMessage());
        assertFalse(e.getMessage().contains("leaky-header-secret"), e.getMessage());
        assertFalse(e.getMessage().contains("secret-key-value"), e.getMessage());
    }

    @Test
    protected void testSigner_SignatureCoversTokenAndAmzHeadersOnly() throws Exception {
        assumeTrue(supportsRequestSigner());
        configureSigner();
        session.setConfigProperty(
                ConfigurationProperties.HTTP_HEADERS, Map.of("X-Amz-Meta-Team", "infra", "X-Unsigned", "not covered"));
        auth = signingKeysAndToken();
        newTransporter(httpServer.getHttpUrl());

        transporter.get(new GetTask(URI.create("repo/file.txt")));

        Map<String, String> headers = httpServer.getLogEntries().get(0).getRequestHeaders();
        assertEquals("testtoken", headers.get("Private-Token"));
        assertEquals("infra", headers.get("X-Amz-Meta-Team"));
        String authorization = headers.get("Authorization");
        assertTrue(isSignature(authorization), authorization);
        Matcher signedHeaders = Pattern.compile("SignedHeaders=([^,]+),").matcher(authorization);
        assertTrue(signedHeaders.find(), authorization);
        assertEquals(
                List.of("host", "private-token", "x-amz-content-sha256", "x-amz-date", "x-amz-meta-team"),
                List.of(signedHeaders.group(1).split(";")));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    protected void testSigner_CredentialsAreNeverSentAsBasic(boolean preemptive) throws Exception {
        assumeTrue(supportsRequestSigner());
        configureSigner();
        session.setConfigProperty(ConfigurationProperties.HTTP_PREEMPTIVE_AUTH, preemptive);
        session.setConfigProperty(ConfigurationProperties.HTTP_PREEMPTIVE_PUT_AUTH, preemptive);
        // the server asks for Basic credentials, which are the signing keys: they must not be offered, not even
        // as an answer to the challenge
        httpServer.setAuthentication("AKIDEXAMPLE", "secret-key-value");
        auth = signingKeysAndToken();
        newTransporter(httpServer.getHttpUrl());

        HttpTransporterException e = assertThrows(
                HttpTransporterException.class, () -> transporter.get(new GetTask(URI.create("repo/file.txt"))));

        assertEquals(401, e.getStatusCode());
        assertEquals(1, httpServer.getLogEntries().size());
        assertSigned(httpServer.getLogEntries().get(0));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    protected void testSigner_SameOriginRedirectIsSignedAgain(boolean scoped) throws Exception {
        assumeTrue(supportsRequestSigner());
        configureSigner();
        session.setConfigProperty(ConfigurationProperties.HTTP_ORIGIN_SCOPED_HEADERS, scoped);
        auth = signingKeysAndToken();
        newTransporter(httpServer.getHttpUrl());

        GetTask task = new GetTask(URI.create("redirect/file.txt"));
        transporter.get(task);

        assertEquals("test", task.getDataString());
        assertEquals(2, httpServer.getLogEntries().size());
        HttpServer.LogEntry first = httpServer.getLogEntries().get(0);
        HttpServer.LogEntry second = httpServer.getLogEntries().get(1);
        assertTrue(second.getPath().startsWith("/repo/file.txt"), second.getPath());
        assertSigned(first);
        assertSigned(second);
        assertEquals("testtoken", second.getRequestHeaders().get("Private-Token"));
        // the signature is for the path of the hop, not the one of the first request
        assertNotEquals(
                first.getRequestHeaders().get("Authorization"),
                second.getRequestHeaders().get("Authorization"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    protected void testSigner_CrossOriginRedirectCarriesNoSignatureNorToken(boolean scoped) throws Exception {
        assumeTrue(supportsRequestSigner());
        configureSigner();
        session.setConfigProperty(ConfigurationProperties.HTTP_ORIGIN_SCOPED_HEADERS, scoped);
        auth = signingKeysAndToken();
        newTransporter(httpServer.getHttpUrl());

        GetTask task = new GetTask(URI.create("redirect/file.txt?host=127.0.0.1"));
        transporter.get(task);

        assertEquals("test", task.getDataString());
        assertEquals(2, httpServer.getLogEntries().size());
        assertSigned(httpServer.getLogEntries().get(0));
        HttpServer.LogEntry foreign = httpServer.getLogEntries().get(1);
        assertTrue(foreign.getPath().startsWith("/repo/file.txt"), foreign.getPath());
        assertNoSignatureNorToken(foreign);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    protected void testSigner_ReturnToOriginIsSignedAndHasToken(boolean scoped) throws Exception {
        assumeTrue(supportsRequestSigner());
        configureSigner();
        session.setConfigProperty(ConfigurationProperties.HTTP_ORIGIN_SCOPED_HEADERS, scoped);
        auth = signingKeysAndToken();
        newTransporter(httpServer.getHttpUrl());

        // repository origin -> 127.0.0.1 (another origin) -> back to the repository origin
        GetTask task = new GetTask(URI.create("redirect/file.txt?host=127.0.0.1&then=" + httpServer.getHost()));
        transporter.get(task);

        assertEquals("test", task.getDataString());
        assertEquals(3, httpServer.getLogEntries().size());
        HttpServer.LogEntry first = httpServer.getLogEntries().get(0);
        HttpServer.LogEntry away = httpServer.getLogEntries().get(1);
        HttpServer.LogEntry back = httpServer.getLogEntries().get(2);
        assertTrue(away.getPath().startsWith("/bounce/"), away.getPath());
        assertTrue(back.getPath().startsWith("/repo/file.txt"), back.getPath());
        assertSigned(first);
        assertNoSignatureNorToken(away);
        assertSigned(back);
        assertEquals("testtoken", back.getRequestHeaders().get("Private-Token"));
        assertNotEquals(
                first.getRequestHeaders().get("Authorization"),
                back.getRequestHeaders().get("Authorization"));
    }

    @Test
    protected void testSigner_RetriedRequestIsSignedAgain() throws Exception {
        assumeTrue(supportsRequestSigner());
        configureSigner();
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_COUNT, 1);
        // x-amz-date has a resolution of one second: wait for longer than that between the attempts
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_INTERVAL, 1100);
        session.setConfigProperty(ConfigurationProperties.HTTP_RETRY_HANDLER_INTERVAL_MAX, 1100);
        auth = signingKeysAndToken();
        newTransporter(httpServer.getHttpUrl());
        httpServer.setServerErrorsBeforeWorks(1, 503);

        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);

        assertEquals("test", task.getDataString());
        assertEquals(2, httpServer.getLogEntries().size());
        HttpServer.LogEntry first = httpServer.getLogEntries().get(0);
        HttpServer.LogEntry retry = httpServer.getLogEntries().get(1);
        assertSigned(first);
        assertSigned(retry);
        assertNotEquals(
                first.getRequestHeaders().get("x-amz-date"),
                retry.getRequestHeaders().get("x-amz-date"),
                "a retry must not replay the date of the first attempt");
        assertNotEquals(
                first.getRequestHeaders().get("Authorization"),
                retry.getRequestHeaders().get("Authorization"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    protected void testSigner_ThroughProxyWithProxyAuthentication(boolean preemptive) throws Exception {
        assumeTrue(supportsRequestSigner());
        configureSigner();
        session.setConfigProperty(ConfigurationProperties.HTTP_PREEMPTIVE_AUTH, preemptive);
        httpServer.setProxyAuthentication("testuser", "testpass");
        Authentication proxyAuth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();
        proxy = new Proxy(Proxy.TYPE_HTTP, httpServer.getHost(), httpServer.getHttpPort(), proxyAuth);
        auth = signingKeysAndToken();
        newTransporter("http://bad.localhost:1/");

        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);

        assertEquals("test", task.getDataString());
        HttpServer.LogEntry entry =
                httpServer.getLogEntries().get(httpServer.getLogEntries().size() - 1);
        assertSigned(entry);
        assertNotNull(entry.getRequestHeaders().get("Proxy-Authorization"));
        assertTrue(entry.getRequestHeaders().get("Proxy-Authorization").startsWith("Basic "));
        // the Basic credentials of the proxy are not the repository's, and the signature is not Basic
        assertTrue(entry.getRequestHeaders().get("Authorization").contains("SignedHeaders=host;"));
    }

    @Test
    protected void testSigner_HttpsThroughAuthenticatedConnectProxy() throws Exception {
        assumeTrue(supportsRequestSigner());
        configureSigner();
        httpServer.addHttp2ConnectorWithMutualTLS();
        String expected =
                "Basic " + Base64.getEncoder().encodeToString("proxyuser:proxypass".getBytes(StandardCharsets.UTF_8));
        AtomicInteger authenticatedConnects = new AtomicInteger();
        Server proxyServer = new Server();
        ServerConnector connector = new ServerConnector(proxyServer);
        connector.setHost(httpServer.getHost());
        proxyServer.addConnector(connector);
        proxyServer.setHandler(new ConnectHandler() {
            @Override
            protected boolean handleAuthentication(Request request, Response response, String address) {
                if (expected.equals(request.getHeaders().get("Proxy-Authorization"))) {
                    authenticatedConnects.incrementAndGet();
                    return true;
                }
                response.getHeaders().put("Proxy-Authenticate", "Basic realm=\"proxy\"");
                return false;
            }
        });
        proxyServer.start();
        try {
            proxy = new Proxy(
                    Proxy.TYPE_HTTP,
                    httpServer.getHost(),
                    connector.getLocalPort(),
                    new AuthenticationBuilder()
                            .addUsername("proxyuser")
                            .addPassword("proxypass")
                            .build());
            auth = signingKeysAndToken();
            newTransporter(httpServer.getHttpsUrl());

            GetTask task = new GetTask(URI.create("repo/file.txt"));
            transporter.get(task);

            assertEquals("test", task.getDataString());
            assertTrue(authenticatedConnects.get() > 0, "the tunnel must be opened with the proxy credentials");
            HttpServer.LogEntry entry =
                    httpServer.getLogEntries().get(httpServer.getLogEntries().size() - 1);
            assertSigned(entry);
            assertNull(
                    entry.getRequestHeaders().get("Proxy-Authorization"), "proxy credentials must stay in the CONNECT");
        } finally {
            if (transporter != null) {
                transporter.close();
                transporter = null;
            }
            proxyServer.stop();
        }
    }

    @Test
    protected void testGet_AuthenticatedWithCredentialEncoding() throws Exception {
        testGetWithCredentialEncoding(false);
    }

    @Test
    protected void testGet_PreemptiveAuthenticatedWithCredentialEncoding() throws Exception {
        testGetWithCredentialEncoding(true);
    }

    private void testGetWithCredentialEncoding(boolean preemptive) throws Exception {
        assumeTrue(!preemptive || supportsPreemptiveAuth(), "preemptive authentication not supported");
        // the password is not representable in ISO-8859-1 (the default): only the configured UTF-8 authenticates
        String password = "p\u00e4ssw\u00f6rd\u20ac";
        session.setConfigProperty(ConfigurationProperties.HTTP_CREDENTIAL_ENCODING, "UTF-8");
        session.setConfigProperty(ConfigurationProperties.HTTP_PREEMPTIVE_AUTH, preemptive);
        httpServer.setAuthentication("testuser", password).setAuthenticationCharset(StandardCharsets.UTF_8);
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword(password)
                .build();
        newTransporter(httpServer.getHttpUrl());
        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
    }

    @Test
    protected void testGet_Redirect_InsecureRedirectRefusedByDefault() throws Exception {
        httpServer.addHttp2ConnectorWithMutualTLS();
        session.setConfigProperty(ConfigurationProperties.HTTP_VERSION, ConfigurationProperties.HttpVersion.HTTP_1_1);
        newTransporter(httpServer.getHttpsUrl());

        assertThrows(Exception.class, () -> transporter.get(new GetTask(URI.create("redirect/file.txt?scheme=http"))));

        assertEquals(1, httpServer.getLogEntries().size());
    }

    @Test
    protected void testGet_Redirect_InsecureRedirectAllowedWhenConfigured() throws Exception {
        httpServer.addHttp2ConnectorWithMutualTLS();
        session.setConfigProperty(ConfigurationProperties.HTTP_VERSION, ConfigurationProperties.HttpVersion.HTTP_1_1);
        session.setConfigProperty(ConfigurationProperties.HTTP_FOLLOW_INSECURE_REDIRECT, true);
        newTransporter(httpServer.getHttpsUrl());

        GetTask task = new GetTask(URI.create("redirect/file.txt?scheme=http"));
        transporter.get(task);

        assertEquals("test", task.getDataString());
        assertEquals(2, httpServer.getLogEntries().size());
    }

    @Test
    protected void testGet_Resume() throws Exception {
        File file = tempFile("re");
        RecordingTransportListener listener = new RecordingTransportListener();
        GetTask task = new GetTask(URI.create("repo/resume.txt"))
                .setDataPath(file.toPath(), true)
                .setListener(listener);
        transporter.get(task);
        assertEquals("resumable", TestFileUtils.readString(file));
        assertEquals(1L, listener.getStartedCount());
        assertEquals(2L, listener.getDataOffset());
        assertEquals(9, listener.getDataLength());
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals("sumable", listener.getBaos().toString(StandardCharsets.UTF_8));
    }

    @Test
    protected void testGet_ResumeLocalContentsOutdated() throws Exception {
        File file = tempFile("re");
        file.setLastModified(System.currentTimeMillis() - 5 * 60 * 1000);
        RecordingTransportListener listener = new RecordingTransportListener();
        GetTask task = new GetTask(URI.create("repo/resume.txt"))
                .setDataPath(file.toPath(), true)
                .setListener(listener);
        transporter.get(task);
        assertEquals("resumable", TestFileUtils.readString(file));
        assertEquals(1L, listener.getStartedCount());
        assertEquals(0L, listener.getDataOffset());
        assertEquals(9, listener.getDataLength());
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals("resumable", listener.getBaos().toString(StandardCharsets.UTF_8));
        // the 412 answer to the resume request was discarded; only the served response may report properties (url
        // transport reports none)
        assertTrue(listener.getTransportPropertiesCount() <= 1, "Count: " + listener.getTransportPropertiesCount());
    }

    @Test
    protected void testGet_ResumeRangesNotSupportedByServer() throws Exception {
        httpServer.setRangeSupport(false);
        File file = tempFile("re");
        RecordingTransportListener listener = new RecordingTransportListener();
        GetTask task = new GetTask(URI.create("repo/resume.txt"))
                .setDataPath(file.toPath(), true)
                .setListener(listener);
        transporter.get(task);
        assertEquals("resumable", TestFileUtils.readString(file));
        assertEquals(1L, listener.getStartedCount());
        assertEquals(0L, listener.getDataOffset());
        assertEquals(9, listener.getDataLength());
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals("resumable", listener.getBaos().toString(StandardCharsets.UTF_8));
    }

    @Test
    protected void testGet_Checksums_Nexus() throws Exception {
        httpServer.setChecksumHeader(HttpServer.ChecksumHeader.NEXUS);
        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(
                "a94a8fe5ccb19ba61c4c0873d391e987982fbbd3", task.getChecksums().get("SHA-1"));
    }

    @Test
    protected void testGet_Checksums_XChecksum() throws Exception {
        httpServer.setChecksumHeader(HttpServer.ChecksumHeader.XCHECKSUM);
        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(
                "a94a8fe5ccb19ba61c4c0873d391e987982fbbd3", task.getChecksums().get("SHA-1"));
    }

    @Test
    protected void testGet_Checksums_XChecksum_Google() throws Exception {
        httpServer.setChecksumHeader(HttpServer.ChecksumHeader.XCHECKSUM_GOOGLE);
        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(
                "a94a8fe5ccb19ba61c4c0873d391e987982fbbd3", task.getChecksums().get("SHA-1"));
    }

    @Test
    protected void testGet_Checksums_XChecksum_Amazon() throws Exception {
        httpServer.setChecksumHeader(HttpServer.ChecksumHeader.XCHECKSUM_AMAZON);
        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(
                "a94a8fe5ccb19ba61c4c0873d391e987982fbbd3", task.getChecksums().get("SHA-1"));
    }

    @Test
    protected void testGet_FileHandleLeak() throws Exception {
        for (int i = 0; i < 100; i++) {
            File file = tempFile("failure");
            transporter.get(new GetTask(URI.create("repo/file.txt")).setDataPath(file.toPath()));
            assertTrue(file.delete(), i + ", " + file.getAbsolutePath());
        }
    }

    @Test
    protected void testGet_NotFound() throws Exception {
        try {
            transporter.get(new GetTask(URI.create("repo/missing.txt")));
            fail("Expected error");
        } catch (HttpTransporterException e) {
            assertEquals(404, e.getStatusCode());
            assertEquals(Transporter.ERROR_NOT_FOUND, transporter.classify(e));
        }
    }

    @Test
    protected void testGet_Closed() throws Exception {
        transporter.close();
        try {
            transporter.get(new GetTask(URI.create("repo/file.txt")));
            fail("Expected error");
        } catch (IllegalStateException e) {
            assertEquals(Transporter.ERROR_OTHER, transporter.classify(e));
        }
    }

    @Test
    protected void testGet_StartCancelled() throws Exception {
        RecordingTransportListener listener = new RecordingTransportListener();
        listener.cancelStart();
        GetTask task = new GetTask(URI.create("repo/file.txt")).setListener(listener);
        try {
            transporter.get(task);
            fail("Expected error");
        } catch (TransferCancelledException e) {
            assertEquals(Transporter.ERROR_OTHER, transporter.classify(e));
        }
        assertEquals(0L, listener.getDataOffset());
        assertEquals(4L, listener.getDataLength());
        assertEquals(1, listener.getStartedCount());
        assertEquals(0, listener.getProgressedCount());
    }

    @Test
    protected void testGet_ProgressCancelled() throws Exception {
        RecordingTransportListener listener = new RecordingTransportListener();
        listener.cancelProgress();
        GetTask task = new GetTask(URI.create("repo/file.txt")).setListener(listener);
        try {
            transporter.get(task);
            fail("Expected error");
        } catch (TransferCancelledException e) {
            assertEquals(Transporter.ERROR_OTHER, transporter.classify(e));
        }
        assertEquals(0L, listener.getDataOffset());
        assertEquals(4L, listener.getDataLength());
        assertEquals(1, listener.getStartedCount());
        assertEquals(1, listener.getProgressedCount());
    }

    @Test
    protected void testPut_FromMemory() throws Exception {
        RecordingTransportListener listener = new RecordingTransportListener();
        String payload = "upload";
        PutTask task =
                new PutTask(URI.create("repo/file.txt")).setListener(listener).setDataString(payload);
        transporter.put(task);
        assertEquals(0L, listener.getDataOffset());
        assertEquals(6L, listener.getDataLength());
        assertEquals(1, listener.getStartedCount());
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals("upload", TestFileUtils.readString(new File(repoDir, "file.txt")));
        assertEquals(
                String.valueOf(payload.getBytes(StandardCharsets.UTF_8).length),
                httpServer.getLogEntries().get(0).getRequestHeaders().get("Content-Length"));
    }

    @Test
    protected void testPut_AcceptsRfc9457() throws Exception {
        String payload = "upload";
        PutTask task = new PutTask(URI.create("repo/file.txt")).setDataString(payload);
        transporter.put(task);
        String accept = httpServer.getLogEntries().get(0).getRequestHeaders().get("Accept");
        assertNotNull(accept, "Missing Accept header when retrieving artifact");
        assertTrue(
                accept.contains("application/problem+json"),
                "Expected Accept header to contain application/problem+json, but was: " + accept);
    }

    @Test
    protected void testPut_FromFile() throws Exception {
        File file = tempFile("upload");
        RecordingTransportListener listener = new RecordingTransportListener();
        PutTask task =
                new PutTask(URI.create("repo/file.txt")).setListener(listener).setDataPath(file.toPath());
        transporter.put(task);
        assertEquals(0L, listener.getDataOffset());
        assertEquals(6L, listener.getDataLength());
        assertEquals(1, listener.getStartedCount());
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals("upload", TestFileUtils.readString(new File(repoDir, "file.txt")));
        assertEquals(
                String.valueOf(file.length()),
                httpServer.getLogEntries().get(0).getRequestHeaders().get("Content-Length"));
    }

    @Test
    protected void testPut_EmptyResource() throws Exception {
        RecordingTransportListener listener = new RecordingTransportListener();
        PutTask task = new PutTask(URI.create("repo/file.txt")).setListener(listener);
        transporter.put(task);
        assertEquals(0L, listener.getDataOffset());
        assertEquals(0L, listener.getDataLength());
        // some transports may skip the upload for empty resources
        assertTrue(
                listener.getStartedCount() <= 1,
                "The transport should be started at most once but was started " + listener.getStartedCount()
                        + " times");
        assertEquals(0, listener.getProgressedCount());
        assertEquals("", TestFileUtils.readString(new File(repoDir, "file.txt")));
    }

    @Test
    protected void testPut_EncodedResourcePath() throws Exception {
        RecordingTransportListener listener = new RecordingTransportListener();
        PutTask task = new PutTask(URI.create("repo/some%20space.txt"))
                .setListener(listener)
                .setDataString("OK");
        transporter.put(task);
        assertEquals(0L, listener.getDataOffset());
        assertEquals(2L, listener.getDataLength());
        assertEquals(1, listener.getStartedCount());
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals("OK", TestFileUtils.readString(new File(repoDir, "some space.txt")));
    }

    @Test
    protected void testPut_Authenticated_ExpectContinue() throws Exception {
        httpServer.setAuthentication("testuser", "testpass");
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();
        newTransporter(httpServer.getHttpUrl());
        RecordingTransportListener listener = new RecordingTransportListener();
        PutTask task =
                new PutTask(URI.create("repo/file.txt")).setListener(listener).setDataString("upload");
        transporter.put(task);
        assertEquals(0L, listener.getDataOffset());
        assertEquals(6L, listener.getDataLength());
        assertEquals(supportsPreemptiveAuth() ? 1 : 2, listener.getStartedCount());
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals("upload", TestFileUtils.readString(new File(repoDir, "file.txt")));
    }

    @Test
    protected void testPut_Authenticated_ExpectContinueBroken() throws Exception {
        // this makes OPTIONS recover, and have only 1 PUT (startedCount=1 as OPTIONS is not counted)
        session.setConfigProperty(ConfigurationProperties.HTTP_SUPPORT_WEBDAV, true);
        httpServer.setAuthentication("testuser", "testpass");
        httpServer.setExpectSupport(HttpServer.ExpectContinue.BROKEN);
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();
        newTransporter(httpServer.getHttpUrl());
        RecordingTransportListener listener = new RecordingTransportListener();
        PutTask task =
                new PutTask(URI.create("repo/file.txt")).setListener(listener).setDataString("upload");
        transporter.put(task);
        assertEquals(0L, listener.getDataOffset());
        assertEquals(6L, listener.getDataLength());
        assertEquals(supportsPreemptiveAuth() ? 1 : 2, listener.getStartedCount());
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals("upload", TestFileUtils.readString(new File(repoDir, "file.txt")));
    }

    @Test
    protected void testPut_Authenticated_ExpectContinueRejected() throws Exception {
        httpServer.setAuthentication("testuser", "testpass");
        httpServer.setExpectSupport(HttpServer.ExpectContinue.FAIL);
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();
        newTransporter(httpServer.getHttpUrl());
        RecordingTransportListener listener = new RecordingTransportListener();
        PutTask task =
                new PutTask(URI.create("repo/file.txt")).setListener(listener).setDataString("upload");
        transporter.put(task);
        assertEquals(0L, listener.getDataOffset());
        assertEquals(6L, listener.getDataLength());
        assertEquals(supportsPreemptiveAuth() ? 1 : 2, listener.getStartedCount());
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals("upload", TestFileUtils.readString(new File(repoDir, "file.txt")));
    }

    @Test
    protected void testPut_Authenticated_ExpectContinueDisabled() throws Exception {
        session.setConfigProperty(ConfigurationProperties.HTTP_EXPECT_CONTINUE, false);
        httpServer.setAuthentication("testuser", "testpass");
        httpServer.setExpectSupport(HttpServer.ExpectContinue.FAIL); // if transport tries Expect/Continue explode
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();
        newTransporter(httpServer.getHttpUrl());
        RecordingTransportListener listener = new RecordingTransportListener();
        PutTask task =
                new PutTask(URI.create("repo/file.txt")).setListener(listener).setDataString("upload");
        transporter.put(task);
        assertEquals(0L, listener.getDataOffset());
        assertEquals(6L, listener.getDataLength());
        assertEquals(
                supportsPreemptiveAuth() ? 1 : 2,
                listener.getStartedCount()); // w/ expectContinue enabled would have here 2/3
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals("upload", TestFileUtils.readString(new File(repoDir, "file.txt")));
    }

    @Test
    protected void testPut_Authenticated_ExpectContinueRejected_ExplicitlyConfiguredHeader() throws Exception {
        Map<String, String> headers = new HashMap<>();
        headers.put("Expect", "100-continue");
        session.setConfigProperty(ConfigurationProperties.HTTP_HEADERS + ".test", headers);
        httpServer.setAuthentication("testuser", "testpass");
        httpServer.setExpectSupport(HttpServer.ExpectContinue.FAIL);
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();
        newTransporter(httpServer.getHttpUrl());
        RecordingTransportListener listener = new RecordingTransportListener();
        PutTask task =
                new PutTask(URI.create("repo/file.txt")).setListener(listener).setDataString("upload");
        transporter.put(task);
        assertEquals(0L, listener.getDataOffset());
        assertEquals(6L, listener.getDataLength());
        assertEquals(1, listener.getStartedCount());
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals("upload", TestFileUtils.readString(new File(repoDir, "file.txt")));
    }

    @Test
    protected void testPut_Unauthenticated() throws Exception {
        httpServer.setAuthentication("testuser", "testpass");
        RecordingTransportListener listener = new RecordingTransportListener();
        PutTask task =
                new PutTask(URI.create("repo/file.txt")).setListener(listener).setDataString("upload");
        try {
            transporter.put(task);
            fail("Expected error");
        } catch (HttpTransporterException e) {
            assertEquals(401, e.getStatusCode());
            assertEquals(Transporter.ERROR_OTHER, transporter.classify(e));
        }
        assertEquals(0, listener.getStartedCount());
        assertEquals(0, listener.getProgressedCount());
    }

    @Test
    protected void testPut_ProxyAuthenticated() throws Exception {
        httpServer.setProxyAuthentication("testuser", "testpass");
        Authentication auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();
        proxy = new Proxy(Proxy.TYPE_HTTP, httpServer.getHost(), httpServer.getHttpPort(), auth);
        newTransporter("http://bad.localhost:1/");
        RecordingTransportListener listener = new RecordingTransportListener();
        PutTask task =
                new PutTask(URI.create("repo/file.txt")).setListener(listener).setDataString("upload");
        transporter.put(task);
        assertEquals(0L, listener.getDataOffset());
        assertEquals(6L, listener.getDataLength());
        assertEquals(supportsPreemptiveAuth() ? 1 : 2, listener.getStartedCount());
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals("upload", TestFileUtils.readString(new File(repoDir, "file.txt")));
    }

    @Test
    protected void testPut_ProxyUnauthenticated() throws Exception {
        httpServer.setProxyAuthentication("testuser", "testpass");
        proxy = new Proxy(Proxy.TYPE_HTTP, httpServer.getHost(), httpServer.getHttpPort());
        newTransporter("http://bad.localhost:1/");
        RecordingTransportListener listener = new RecordingTransportListener();
        PutTask task =
                new PutTask(URI.create("repo/file.txt")).setListener(listener).setDataString("upload");
        try {
            transporter.put(task);
            fail("Expected error");
        } catch (HttpTransporterException e) {
            assertEquals(407, e.getStatusCode());
            assertEquals(Transporter.ERROR_OTHER, transporter.classify(e));
        }
        assertEquals(0, listener.getStartedCount());
        assertEquals(0, listener.getProgressedCount());
    }

    @Test
    protected void testPut_SSL() throws Exception {
        httpServer.addHttp2ConnectorWithMutualTLS();
        httpServer.setAuthentication("testuser", "testpass");
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();
        newTransporter(httpServer.getHttpsUrl());
        RecordingTransportListener listener = new RecordingTransportListener();
        PutTask task =
                new PutTask(URI.create("repo/file.txt")).setListener(listener).setDataString("upload");
        transporter.put(task);
        assertEquals(0L, listener.getDataOffset());
        assertEquals(6L, listener.getDataLength());
        assertEquals(supportsPreemptiveAuth() ? 1 : 2, listener.getStartedCount());
        assertTrue(listener.getProgressedCount() > 0, "Count: " + listener.getProgressedCount());
        assertEquals("upload", TestFileUtils.readString(new File(repoDir, "file.txt")));
        assertEquals(
                HttpTransportProperty.SslProtocol.TLS_1_3,
                listener.getTransportProperties().get(HttpTransportProperty.Key.SSL_PROTOCOL));
    }

    @Test
    protected void testPut_FileHandleLeak() throws Exception {
        for (int i = 0; i < 100; i++) {
            File src = tempFile("upload");
            File dst = new File(repoDir, "file.txt");
            transporter.put(new PutTask(URI.create("repo/file.txt")).setDataPath(src.toPath()));
            assertTrue(src.delete(), i + ", " + src.getAbsolutePath());
            assertTrue(dst.delete(), i + ", " + dst.getAbsolutePath());
        }
    }

    @Test
    protected void testPut_Closed() throws Exception {
        transporter.close();
        try {
            transporter.put(new PutTask(URI.create("repo/missing.txt")));
            fail("Expected error");
        } catch (IllegalStateException e) {
            assertEquals(Transporter.ERROR_OTHER, transporter.classify(e));
        }
    }

    @Test
    protected void testPut_StartCancelled() throws Exception {
        RecordingTransportListener listener = new RecordingTransportListener();
        listener.cancelStart();
        PutTask task =
                new PutTask(URI.create("repo/file.txt")).setListener(listener).setDataString("upload");
        try {
            transporter.put(task);
            fail("Expected error");
        } catch (TransferCancelledException e) {
            assertEquals(Transporter.ERROR_OTHER, transporter.classify(e));
        }
        assertEquals(0L, listener.getDataOffset());
        assertEquals(6L, listener.getDataLength());
        assertEquals(1, listener.getStartedCount());
        assertEquals(0, listener.getProgressedCount());
    }

    @Test
    protected void testPut_ProgressCancelled() throws Exception {
        RecordingTransportListener listener = new RecordingTransportListener();
        listener.cancelProgress();
        PutTask task =
                new PutTask(URI.create("repo/file.txt")).setListener(listener).setDataString("upload");
        try {
            transporter.put(task);
            fail("Expected error");
        } catch (TransferCancelledException e) {
            assertEquals(Transporter.ERROR_OTHER, transporter.classify(e));
        }
        assertEquals(0L, listener.getDataOffset());
        assertEquals(6L, listener.getDataLength());
        assertEquals(1, listener.getStartedCount());
        assertEquals(1, listener.getProgressedCount());
    }

    @Test
    protected void testGetPut_AuthCache() throws Exception {
        httpServer.setAuthentication("testuser", "testpass");
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();
        newTransporter(httpServer.getHttpUrl());
        GetTask get = new GetTask(URI.create("repo/file.txt"));
        transporter.get(get);
        RecordingTransportListener listener = new RecordingTransportListener();
        PutTask task =
                new PutTask(URI.create("repo/file.txt")).setListener(listener).setDataString("upload");
        transporter.put(task);
        assertEquals(1, listener.getStartedCount());
    }

    @Test
    protected void testPut_PreemptiveIsDefault() throws Exception {
        httpServer.setAuthentication("testuser", "testpass");
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();
        newTransporter(httpServer.getHttpUrl());
        PutTask task = new PutTask(URI.create("repo/file.txt")).setDataString("upload");
        transporter.put(task);
        assertEquals(
                supportsPreemptiveAuth() ? 1 : 2, httpServer.getLogEntries().size()); // put w/ auth
    }

    @Test
    protected void testPut_AuthCache() throws Exception {
        session.setConfigProperty(ConfigurationProperties.HTTP_PREEMPTIVE_PUT_AUTH, false);
        httpServer.setAuthentication("testuser", "testpass");
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();
        newTransporter(httpServer.getHttpUrl());
        PutTask task = new PutTask(URI.create("repo/file.txt")).setDataString("upload");
        transporter.put(task);
        assertEquals(2, httpServer.getLogEntries().size()); // put (challenged) + put w/ auth
        httpServer.getLogEntries().clear();
        task = new PutTask(URI.create("repo/file.txt")).setDataString("upload");
        transporter.put(task);
        assertEquals(1, httpServer.getLogEntries().size()); // put w/ auth
    }

    @Test
    protected void testPut_AuthCache_Preemptive() throws Exception {
        httpServer.setAuthentication("testuser", "testpass");
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();
        session.setConfigProperty(ConfigurationProperties.HTTP_PREEMPTIVE_AUTH, true);
        newTransporter(httpServer.getHttpUrl());
        PutTask task = new PutTask(URI.create("repo/file.txt")).setDataString("upload");
        transporter.put(task);
        assertEquals(
                supportsPreemptiveAuth() ? 1 : 2, httpServer.getLogEntries().size()); // put w/ auth
        httpServer.getLogEntries().clear();
        task = new PutTask(URI.create("repo/file.txt")).setDataString("upload");
        transporter.put(task);
        assertEquals(1, httpServer.getLogEntries().size()); // put w/ auth
    }

    @Test
    protected void testPut_WithResponseBody() throws Exception {
        httpServer.setAuthentication("testuser", "testpass");
        httpServer.setResponseBodyForPut("Some dummy response body");
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();
        newTransporter(httpServer.getHttpUrl());
        PutTask task = new PutTask(URI.create("repo/file.txt")).setDataString("upload");
        transporter.put(task);
        // this leads to stuck threads in some transporters if the response body is not consumed
    }

    @Test
    @Timeout(20)
    protected void testConcurrency() throws Exception {
        httpServer.setAuthentication("testuser", "testpass");
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();
        newTransporter(httpServer.getHttpUrl());
        final AtomicReference<Throwable> error = new AtomicReference<>();
        Thread[] threads = new Thread[20];
        for (int i = 0; i < threads.length; i++) {
            final String path = "repo/file.txt?i=" + i;
            threads[i] = new Thread(() -> {
                try {
                    for (int j = 0; j < 100; j++) {
                        GetTask task = new GetTask(URI.create(path));
                        transporter.get(task);
                        assertEquals("test", task.getDataString());
                    }
                } catch (Throwable t) {
                    error.compareAndSet(null, t);
                    System.err.println(path);
                    t.printStackTrace();
                }
            });
            threads[i].setName("Task-" + i);
        }
        for (Thread thread : threads) {
            thread.start();
        }
        for (Thread thread : threads) {
            thread.join();
        }
        assertNull(error.get(), String.valueOf(error.get()));
    }

    @Test
    @Timeout(10)
    protected void testConnectTimeout() throws Exception {
        session.setConfigProperty(ConfigurationProperties.CONNECT_TIMEOUT, 100);
        int port = 1;
        newTransporter("http://localhost:" + port);
        try {
            transporter.get(new GetTask(URI.create("repo/file.txt")));
            fail("Expected error");
        } catch (Exception e) {
            // impl specific "timeout" exception
            assertEquals(Transporter.ERROR_OTHER, transporter.classify(e));
        }
    }

    @Test
    @Timeout(10)
    protected void testRequestTimeout() throws Exception {
        session.setConfigProperty(ConfigurationProperties.REQUEST_TIMEOUT, 100);
        ServerSocket server = new ServerSocket(0);
        try (server) {
            newTransporter("http://localhost:" + server.getLocalPort());
            try {
                transporter.get(new GetTask(URI.create("repo/file.txt")));
                fail("Expected error");
            } catch (Exception e) {
                assertTrue(e.getClass().getSimpleName().contains("Timeout"));
                assertEquals(Transporter.ERROR_OTHER, transporter.classify(e));
            }
        }
    }

    @Test
    @Timeout(10)
    protected void testNoRequestTimeout() throws Exception {
        // non-positive values indicate no timeout
        session.setConfigProperty(ConfigurationProperties.REQUEST_TIMEOUT, 0);
        newTransporter(httpServer.getHttpUrl());
        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
    }

    @Test
    protected void testUserAgent() throws Exception {
        session.setConfigProperty(ConfigurationProperties.USER_AGENT, "SomeTest/1.0");
        newTransporter(httpServer.getHttpUrl());
        transporter.get(new GetTask(URI.create("repo/file.txt")));
        assertEquals(1, httpServer.getLogEntries().size());
        for (HttpServer.LogEntry log : httpServer.getLogEntries()) {
            assertEquals("SomeTest/1.0", log.getRequestHeaders().get("User-Agent"));
        }
    }

    @Test
    protected void testCustomHeaders() throws Exception {
        Map<String, String> headers = new HashMap<>();
        headers.put("User-Agent", "Custom/1.0");
        headers.put("X-CustomHeader", "Custom-Value");
        session.setConfigProperty(ConfigurationProperties.USER_AGENT, "SomeTest/1.0");
        session.setConfigProperty(ConfigurationProperties.HTTP_HEADERS + ".test", headers);
        newTransporter(httpServer.getHttpUrl());
        transporter.get(new GetTask(URI.create("repo/file.txt")));
        assertEquals(1, httpServer.getLogEntries().size());
        for (HttpServer.LogEntry log : httpServer.getLogEntries()) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                assertEquals(entry.getValue(), log.getRequestHeaders().get(entry.getKey()), entry.getKey());
            }
        }
    }

    @Test
    protected void testServerAuthScope_NotUsedForProxy() throws Exception {
        String username = "testuser", password = "testpass";
        httpServer.setProxyAuthentication(username, password);
        auth = new AuthenticationBuilder()
                .addUsername(username)
                .addPassword(password)
                .build();
        proxy = new Proxy(Proxy.TYPE_HTTP, httpServer.getHost(), httpServer.getHttpPort());
        newTransporter("http://" + httpServer.getHost() + ":12/");
        try {
            transporter.get(new GetTask(URI.create("repo/file.txt")));
            fail("Server auth must not be used as proxy auth");
        } catch (HttpTransporterException e) {
            assertEquals(407, e.getStatusCode());
        } catch (IOException e) {
            // accepted as well: point is to fail
        }
    }

    @Test
    protected void testProxyAuthScope_NotUsedForServer() throws Exception {
        String username = "testuser", password = "testpass";
        httpServer.setAuthentication(username, password);
        Authentication auth = new AuthenticationBuilder()
                .addUsername(username)
                .addPassword(password)
                .build();
        proxy = new Proxy(Proxy.TYPE_HTTP, httpServer.getHost(), httpServer.getHttpPort(), auth);
        newTransporter("http://" + httpServer.getHost() + ":12/");
        try {
            transporter.get(new GetTask(URI.create("repo/file.txt")));
            fail("Proxy auth must not be used as server auth");
        } catch (HttpTransporterException e) {
            assertEquals(401, e.getStatusCode());
        } catch (IOException e) {
            // accepted as well: point is to fail
        }
    }

    @Test
    protected void testAuthSchemeReuse() throws Exception {
        httpServer.setAuthentication("testuser", "testpass");
        httpServer.setProxyAuthentication("proxyuser", "proxypass");
        session.setCache(new DefaultRepositoryCache());
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();
        Authentication auth = new AuthenticationBuilder()
                .addUsername("proxyuser")
                .addPassword("proxypass")
                .build();
        proxy = new Proxy(Proxy.TYPE_HTTP, httpServer.getHost(), httpServer.getHttpPort(), auth);
        newTransporter("http://bad.localhost:1/");
        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(3, httpServer.getLogEntries().size());
        httpServer.getLogEntries().clear();
        newTransporter("http://bad.localhost:1/");
        task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
        assertEquals(1, httpServer.getLogEntries().size());
        assertNotNull(httpServer.getLogEntries().get(0).getRequestHeaders().get("Authorization"));
        assertNotNull(httpServer.getLogEntries().get(0).getRequestHeaders().get("Proxy-Authorization"));
    }

    @Test
    protected void testAuthSchemePreemptive() throws Exception {
        httpServer.setAuthentication("testuser", "testpass");
        session.setCache(new DefaultRepositoryCache());
        auth = new AuthenticationBuilder()
                .addUsername("testuser")
                .addPassword("testpass")
                .build();

        session.setConfigProperty(ConfigurationProperties.HTTP_PREEMPTIVE_AUTH, false);
        newTransporter(httpServer.getHttpUrl());
        GetTask task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
        // there ARE challenge round-trips
        assertEquals(2, httpServer.getLogEntries().size());
        httpServer.getLogEntries().clear();
        session.setConfigProperty(ConfigurationProperties.HTTP_PREEMPTIVE_AUTH, true);
        newTransporter(httpServer.getHttpUrl());
        task = new GetTask(URI.create("repo/file.txt"));
        transporter.get(task);
        assertEquals("test", task.getDataString());
        // there are (potentially) NO challenge round-trips, all goes through at first
        assertEquals(
                supportsPreemptiveAuth() ? 1 : 2, httpServer.getLogEntries().size());
    }

    @Test
    void testInit_BadProtocol() {
        assertThrows(NoTransporterException.class, () -> newTransporter("bad:/void"));
    }

    @Test
    void testInit_BadUrl() {
        assertThrows(NoTransporterException.class, () -> newTransporter("http://localhost:NaN"));
    }

    @Test
    void testInit_CaseInsensitiveProtocol() throws Exception {
        newTransporter("http://localhost");
        newTransporter("HTTP://localhost");
        newTransporter("Http://localhost");
        newTransporter("https://localhost");
        newTransporter("HTTPS://localhost");
        newTransporter("HttpS://localhost");
    }

    @Test
    @Timeout(10)
    void testGet_BodyReadTimeout() throws Exception {
        session.setConfigProperty(ConfigurationProperties.REQUEST_TIMEOUT, 300);
        try (ServerSocket server = new ServerSocket(0)) {
            newTransporter("http://localhost:" + server.getLocalPort());

            Thread responder = new Thread(() -> {
                try (Socket socket = server.accept()) {
                    BufferedReader reader = new BufferedReader(
                            new InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1));
                    String line;
                    while ((line = reader.readLine()) != null && !line.isEmpty()) {
                        // drain the request headers before responding
                    }
                    OutputStream out = socket.getOutputStream();
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\npartial"
                            .getBytes(StandardCharsets.ISO_8859_1));
                    out.flush();
                    Thread.sleep(5000);
                } catch (IOException e) {
                    // the client closed the connection after the timeout, as expected
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            responder.setDaemon(true);
            responder.start();

            long start = System.nanoTime();
            Exception error =
                    assertThrows(Exception.class, () -> transporter.get(new GetTask(URI.create("repo/file.txt"))));
            long elapsedMillis = Duration.ofNanos(System.nanoTime() - start).toMillis();

            boolean timeoutSignalled = false;
            for (Throwable t = error; t != null && !timeoutSignalled; t = t.getCause()) {
                // e.g. SocketTimeoutException, TimeoutException or Methanol's HttpReadTimeoutException
                timeoutSignalled = t.getClass().getSimpleName().contains("Timeout");
            }
            assertTrue(timeoutSignalled, () -> "Expected a timeout, got " + error);
            assertEquals(Transporter.ERROR_OTHER, transporter.classify(error));
            // well below the 5s stall of the responder, with headroom for slow machines
            assertTrue(elapsedMillis < 4000, "Body stall should fail at the timeout, took " + elapsedMillis + "ms");
        }
    }
}
