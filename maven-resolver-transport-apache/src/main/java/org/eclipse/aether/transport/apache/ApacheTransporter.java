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
package org.eclipse.aether.transport.apache;

import javax.net.ssl.SSLSession;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.IntPredicate;
import java.util.regex.Matcher;

import org.apache.http.Header;
import org.apache.http.HttpClientConnection;
import org.apache.http.HttpEntity;
import org.apache.http.HttpEntityEnclosingRequest;
import org.apache.http.HttpException;
import org.apache.http.HttpHeaders;
import org.apache.http.HttpHost;
import org.apache.http.HttpRequest;
import org.apache.http.HttpResponse;
import org.apache.http.HttpStatus;
import org.apache.http.ProtocolVersion;
import org.apache.http.auth.AuthScheme;
import org.apache.http.auth.AuthSchemeProvider;
import org.apache.http.auth.AuthScope;
import org.apache.http.client.AuthCache;
import org.apache.http.client.CredentialsProvider;
import org.apache.http.client.HttpRequestRetryHandler;
import org.apache.http.client.HttpResponseException;
import org.apache.http.client.ServiceUnavailableRetryStrategy;
import org.apache.http.client.config.AuthSchemes;
import org.apache.http.client.config.CookieSpecs;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.client.methods.HttpHead;
import org.apache.http.client.methods.HttpOptions;
import org.apache.http.client.methods.HttpPut;
import org.apache.http.client.methods.HttpUriRequest;
import org.apache.http.client.utils.DateUtils;
import org.apache.http.client.utils.URIUtils;
import org.apache.http.config.Registry;
import org.apache.http.config.RegistryBuilder;
import org.apache.http.config.SocketConfig;
import org.apache.http.conn.ManagedHttpClientConnection;
import org.apache.http.entity.AbstractHttpEntity;
import org.apache.http.entity.ByteArrayEntity;
import org.apache.http.impl.NoConnectionReuseStrategy;
import org.apache.http.impl.auth.BasicScheme;
import org.apache.http.impl.auth.BasicSchemeFactory;
import org.apache.http.impl.auth.DigestSchemeFactory;
import org.apache.http.impl.auth.KerberosSchemeFactory;
import org.apache.http.impl.auth.NTLMSchemeFactory;
import org.apache.http.impl.auth.SPNegoSchemeFactory;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.DefaultHttpRequestRetryHandler;
import org.apache.http.impl.client.HttpClientBuilder;
import org.apache.http.impl.client.StandardHttpRequestRetryHandler;
import org.apache.http.protocol.HttpContext;
import org.apache.http.protocol.HttpCoreContext;
import org.apache.http.protocol.HttpRequestExecutor;
import org.apache.http.util.EntityUtils;
import org.eclipse.aether.ConfigurationProperties.RedirectMode;
import org.eclipse.aether.Keys;
import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.repository.AuthenticationContext;
import org.eclipse.aether.repository.Proxy;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.spi.connector.transport.AbstractTransporter;
import org.eclipse.aether.spi.connector.transport.GetTask;
import org.eclipse.aether.spi.connector.transport.PeekTask;
import org.eclipse.aether.spi.connector.transport.PutTask;
import org.eclipse.aether.spi.connector.transport.TransportListener;
import org.eclipse.aether.spi.connector.transport.TransportTask;
import org.eclipse.aether.spi.connector.transport.http.ChecksumExtractor;
import org.eclipse.aether.spi.connector.transport.http.HttpTransportPropertiesBuilder;
import org.eclipse.aether.spi.connector.transport.http.HttpTransporter;
import org.eclipse.aether.spi.connector.transport.http.HttpTransporterException;
import org.eclipse.aether.spi.io.PathProcessor;
import org.eclipse.aether.transfer.HttpTransportProperty.HttpVersion;
import org.eclipse.aether.transfer.NoTransporterException;
import org.eclipse.aether.transfer.TransferCancelledException;
import org.eclipse.aether.transfer.TransferEvent;
import org.eclipse.aether.util.ConfigUtils;
import org.eclipse.aether.util.StringDigestUtil;
import org.eclipse.aether.util.connector.transport.http.HttpRequestSigner;
import org.eclipse.aether.util.connector.transport.http.HttpTransporterUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static java.util.Objects.requireNonNull;
import static org.eclipse.aether.spi.connector.transport.http.HttpConstants.CONTENT_RANGE_PATTERN;
import static org.eclipse.aether.transport.apache.ApacheTransporterConfigurationKeys.CONFIG_PROP_FOLLOW_REDIRECTS;
import static org.eclipse.aether.transport.apache.ApacheTransporterConfigurationKeys.CONFIG_PROP_HTTP_RETRY_HANDLER_NAME;
import static org.eclipse.aether.transport.apache.ApacheTransporterConfigurationKeys.CONFIG_PROP_HTTP_RETRY_HANDLER_REQUEST_SENT_ENABLED;
import static org.eclipse.aether.transport.apache.ApacheTransporterConfigurationKeys.CONFIG_PROP_MAX_REDIRECTS;
import static org.eclipse.aether.transport.apache.ApacheTransporterConfigurationKeys.CONFIG_PROP_USE_SYSTEM_PROPERTIES;
import static org.eclipse.aether.transport.apache.ApacheTransporterConfigurationKeys.DEFAULT_FOLLOW_REDIRECTS;
import static org.eclipse.aether.transport.apache.ApacheTransporterConfigurationKeys.DEFAULT_HTTP_RETRY_HANDLER_REQUEST_SENT_ENABLED;
import static org.eclipse.aether.transport.apache.ApacheTransporterConfigurationKeys.DEFAULT_MAX_REDIRECTS;
import static org.eclipse.aether.transport.apache.ApacheTransporterConfigurationKeys.DEFAULT_USE_SYSTEM_PROPERTIES;
import static org.eclipse.aether.transport.apache.ApacheTransporterConfigurationKeys.HTTP_RETRY_HANDLER_NAME_DEFAULT;
import static org.eclipse.aether.transport.apache.ApacheTransporterConfigurationKeys.HTTP_RETRY_HANDLER_NAME_STANDARD;

/**
 * A transporter for HTTP/HTTPS.
 */
final class ApacheTransporter extends AbstractTransporter implements HttpTransporter {
    /**
     * Custom context attribute name to store the SSL session in the HTTP context. This is populated by a custom request executor.
     */
    private static final String CONTEXT_ATTRIBUTE_NAME_SSL_SESSION = "ssl.session";

    private static final Logger LOGGER = LoggerFactory.getLogger(ApacheTransporter.class);

    private final ChecksumExtractor checksumExtractor;

    private final PathProcessor pathProcessor;

    private final AuthenticationContext repoAuthContext;

    private final AuthenticationContext proxyAuthContext;

    private final URI baseUri;

    private final HttpHost server;

    private final HttpHost proxy;

    private final CloseableHttpClient client;

    private final Map<?, ?> headers;

    private final LocalState state;

    private final boolean preemptiveAuth;

    private final boolean preemptivePutAuth;

    private final Charset credentialsCharset;
    private final HttpRequestSigner requestSigner;

    /**
     * The headers the signer covers besides its own: token headers, configured {@code x-amz-*} headers and a configured {@code Content-MD5}.
     */
    private final Map<String, String> signedHeaders;

    private final boolean supportWebDav;

    private final boolean sendRfc9457Accept;

    private final AuthCache authCache;

    static ApacheTransporter create(
            RemoteRepository repository,
            RepositorySystemSession session,
            ChecksumExtractor checksumExtractor,
            PathProcessor pathProcessor)
            throws NoTransporterException {
        return create(
                repository,
                session,
                checksumExtractor,
                pathProcessor,
                authContext -> HttpTransporterUtils.getHttpRequestSigner(session, repository, authContext));
    }

    /**
     * Creates the transporter with the request signer made by the given function from the repository authentication
     * context; a seam for tests.
     */
    static ApacheTransporter create(
            RemoteRepository repository,
            RepositorySystemSession session,
            ChecksumExtractor checksumExtractor,
            PathProcessor pathProcessor,
            Function<AuthenticationContext, HttpRequestSigner> signerFactory)
            throws NoTransporterException {
        AuthenticationContext repoAuthContext = null;
        AuthenticationContext proxyAuthContext = null;
        HttpRequestSigner requestSigner = null;
        LocalState state = null;
        boolean created = false;
        try {
            repoAuthContext = AuthenticationContext.forRepository(session, repository);
            proxyAuthContext = AuthenticationContext.forProxy(session, repository);
            // with a request signer the repository credentials are signing keys, not HTTP authentication
            requestSigner = signerFactory.apply(repoAuthContext);
            state = new LocalState(
                    session,
                    repository,
                    new ConnMgrConfig(
                            session,
                            repoAuthContext,
                            HttpTransporterUtils.getHttpsSecurityMode(session, repository),
                            HttpTransporterUtils.getHttpConnectionMaxTtlSeconds(session, repository),
                            HttpTransporterUtils.getHttpMaxConnectionsPerRoute(session, repository)));
            ApacheTransporter transporter = new ApacheTransporter(
                    repository,
                    session,
                    checksumExtractor,
                    pathProcessor,
                    repoAuthContext,
                    proxyAuthContext,
                    requestSigner,
                    state);
            created = true;
            return transporter;
        } finally {
            if (!created) {
                // a transporter that failed to construct is never closed: clear the (possibly decrypted) secrets
                // and release the connection manager now, whatever the failure was
                AuthenticationContext.close(repoAuthContext);
                AuthenticationContext.close(proxyAuthContext);
                if (requestSigner != null) {
                    requestSigner.close();
                }
                if (state != null) {
                    state.close();
                }
            }
        }
    }

    @SuppressWarnings({"checkstyle:methodlength", "checkstyle:parameternumber", "deprecation"})
    private ApacheTransporter(
            RemoteRepository repository,
            RepositorySystemSession session,
            ChecksumExtractor checksumExtractor,
            PathProcessor pathProcessor,
            AuthenticationContext repoAuthContext,
            AuthenticationContext proxyAuthContext,
            HttpRequestSigner requestSigner,
            LocalState state)
            throws NoTransporterException {
        this.checksumExtractor = checksumExtractor;
        this.pathProcessor = pathProcessor;
        try {
            this.baseUri = HttpTransporterUtils.getBaseUri(repository);
            this.server = URIUtils.extractHost(baseUri);
            if (server == null) {
                throw new URISyntaxException(repository.getUrl(), "URL lacks host name");
            }
        } catch (URISyntaxException e) {
            throw new NoTransporterException(repository, e.getMessage(), e);
        }
        this.proxy = toHost(repository.getProxy());

        this.repoAuthContext = repoAuthContext;
        this.proxyAuthContext = proxyAuthContext;
        this.requestSigner = requestSigner;
        if (requestSigner != null && "http".equalsIgnoreCase(repository.getProtocol())) {
            LOGGER.warn(
                    "Signing requests to repository {} over plain HTTP: the signature cannot leak the secret key, but"
                            + " the request and any session token can be read and replayed in transit",
                    repository.getId());
        }

        this.state = state;

        HashMap<Object, Object> headers = new HashMap<>(HttpTransporterUtils.getHttpHeaders(session, repository));
        // as configured headers they are also covered by OriginScopedHeadersInterceptor; an invalid token header
        // fails construction, and create() then clears the auth contexts and closes the state
        Set<String> tokenHeaders = HttpTransporterUtils.putTokenHeaders(repoAuthContext, headers);
        this.headers = headers;
        this.signedHeaders = HttpTransporterUtils.getSignedHeaders(requestSigner, tokenHeaders, headers, repository);

        this.preemptiveAuth = HttpTransporterUtils.isHttpPreemptiveAuth(session, repository);
        this.preemptivePutAuth = HttpTransporterUtils.isHttpPreemptivePutAuth(session, repository);
        this.supportWebDav = HttpTransporterUtils.isHttpSupportWebDav(session, repository);
        this.sendRfc9457Accept = HttpTransporterUtils.isHttpSendRfc9457Accept(session, repository);
        int connectTimeout = HttpTransporterUtils.getHttpConnectTimeout(session, repository);
        int requestTimeout = HttpTransporterUtils.getHttpRequestTimeout(session, repository);
        int retryCount = HttpTransporterUtils.getHttpRetryHandlerCount(session, repository);
        long retryInterval = HttpTransporterUtils.getHttpRetryHandlerInterval(session, repository);
        long retryIntervalMax = HttpTransporterUtils.getHttpRetryHandlerIntervalMax(session, repository);
        String retryHandlerName = ConfigUtils.getString(
                session,
                HTTP_RETRY_HANDLER_NAME_STANDARD,
                CONFIG_PROP_HTTP_RETRY_HANDLER_NAME + "." + repository.getId(),
                CONFIG_PROP_HTTP_RETRY_HANDLER_NAME);
        boolean retryHandlerRequestSentEnabled = ConfigUtils.getBoolean(
                session,
                DEFAULT_HTTP_RETRY_HANDLER_REQUEST_SENT_ENABLED,
                CONFIG_PROP_HTTP_RETRY_HANDLER_REQUEST_SENT_ENABLED + "." + repository.getId(),
                CONFIG_PROP_HTTP_RETRY_HANDLER_REQUEST_SENT_ENABLED);
        int maxRedirects = ConfigUtils.getInteger(
                session,
                DEFAULT_MAX_REDIRECTS,
                CONFIG_PROP_MAX_REDIRECTS + "." + repository.getId(),
                CONFIG_PROP_MAX_REDIRECTS);
        RedirectMode redirectMode = HttpTransporterUtils.getRedirectMode(
                session, repository, DEFAULT_FOLLOW_REDIRECTS, CONFIG_PROP_FOLLOW_REDIRECTS);
        boolean followInsecureRedirects = HttpTransporterUtils.isFollowInsecureRedirect(
                session, repository, ApacheTransporterConfigurationKeys.CONFIG_PROP_FOLLOW_INSECURE_REDIRECTS);
        String userAgent = HttpTransporterUtils.getUserAgent(session, repository);

        this.credentialsCharset = HttpTransporterUtils.getHttpCredentialsEncoding(session, repository);
        Registry<AuthSchemeProvider> authSchemeRegistry = RegistryBuilder.<AuthSchemeProvider>create()
                .register(AuthSchemes.BASIC, new BasicSchemeFactory(credentialsCharset))
                .register(AuthSchemes.DIGEST, new DigestSchemeFactory(credentialsCharset))
                .register(AuthSchemes.NTLM, new NTLMSchemeFactory())
                .register(AuthSchemes.SPNEGO, new SPNegoSchemeFactory())
                .register(AuthSchemes.KERBEROS, new KerberosSchemeFactory())
                .build();
        SocketConfig socketConfig =
                // the time to establish connection (low level)
                SocketConfig.custom().setSoTimeout(requestTimeout).build();
        RequestConfig requestConfig = RequestConfig.custom()
                .setMaxRedirects(maxRedirects)
                .setRedirectsEnabled(redirectMode != RedirectMode.NONE)
                .setRelativeRedirectsAllowed(redirectMode != RedirectMode.NONE)
                // the time waiting for data; max time between two data packets
                .setSocketTimeout(requestTimeout)
                // the time to establish the connection (high level)
                .setConnectTimeout(connectTimeout)
                // the time to wait for a connection from the connection manager/pool
                .setConnectionRequestTimeout(connectTimeout)
                .setLocalAddress(HttpTransporterUtils.getHttpLocalAddress(session, repository)
                        .orElse(null))
                .setCookieSpec(CookieSpecs.STANDARD)
                .build();

        HttpRequestRetryHandler retryHandler;
        if (HTTP_RETRY_HANDLER_NAME_STANDARD.equals(retryHandlerName)) {
            retryHandler = new StandardHttpRequestRetryHandler(retryCount, retryHandlerRequestSentEnabled);
        } else if (HTTP_RETRY_HANDLER_NAME_DEFAULT.equals(retryHandlerName)) {
            retryHandler = new DefaultHttpRequestRetryHandler(retryCount, retryHandlerRequestSentEnabled);
        } else {
            throw new IllegalArgumentException(
                    "Unsupported parameter " + CONFIG_PROP_HTTP_RETRY_HANDLER_NAME + " value: " + retryHandlerName);
        }
        ServiceUnavailableRetryStrategy serviceUnavailableRetryStrategy = new ResolverServiceUnavailableRetryStrategy(
                retryCount,
                retryInterval,
                retryIntervalMax,
                HttpTransporterUtils.getHttpServiceUnavailableCodes(session, repository));

        HttpClientBuilder builder = HttpClientBuilder.create()
                .setUserAgent(userAgent)
                .setRedirectStrategy(new ResolverRedirectStrategy(redirectMode, baseUri, followInsecureRedirects))
                .setDefaultSocketConfig(socketConfig)
                .setDefaultRequestConfig(requestConfig)
                .setServiceUnavailableRetryStrategy(serviceUnavailableRetryStrategy)
                .setRetryHandler((exception, executionCount, context) -> {
                    if (retryHandler.retryRequest(exception, executionCount, context)) {
                        logImmediateRetry(context, executionCount, retryCount, exception);
                        return true;
                    }
                    return false;
                })
                .setDefaultAuthSchemeRegistry(authSchemeRegistry)
                .setConnectionManager(state.getConnectionManager())
                .setConnectionManagerShared(true)
                .setDefaultCredentialsProvider(toCredentialsProvider(
                        server,
                        // Authorization token takes precedence over username and password
                        requestSigner != null || tokenHeaders.contains(HttpHeaders.AUTHORIZATION)
                                ? null
                                : repoAuthContext,
                        proxy,
                        proxyAuthContext))
                .setProxy(proxy);
        boolean originScopedHeaders = HttpTransporterUtils.isOriginScopedHeaders(
                session, repository, ApacheTransporterConfigurationKeys.CONFIG_PROP_ORIGIN_SCOPED_HEADERS);
        // a signer's headers are credentials too: they never leave the repository origin, and the signer needs
        // to know whether a request goes there
        final OriginScopedHeadersInterceptor originScope;
        if (originScopedHeaders || !tokenHeaders.isEmpty() || requestSigner != null) {
            // Configured headers are per-repository data and frequently carry credentials; scope them to the
            // repository origin so a cross-origin redirect hop does not replay them to the redirect target.
            // Challenge-based credentials are host-scoped by the credentials provider already.
            // Token headers are authentication, so they are scoped to the origin even if configured headers are not.
            Set<Object> scopedHeaderNames = new HashSet<>(originScopedHeaders ? this.headers.keySet() : tokenHeaders);
            if (requestSigner != null) {
                scopedHeaderNames.addAll(requestSigner.signedHeaderNames());
            }
            originScope = new OriginScopedHeadersInterceptor(server, scopedHeaderNames);
            builder.addInterceptorLast(originScope);
        } else {
            originScope = null;
        }
        final boolean useSystemProperties = ConfigUtils.getBoolean(
                session,
                DEFAULT_USE_SYSTEM_PROPERTIES,
                CONFIG_PROP_USE_SYSTEM_PROPERTIES + "." + repository.getId(),
                CONFIG_PROP_USE_SYSTEM_PROPERTIES);
        if (useSystemProperties) {
            LOGGER.warn(
                    "Transport used Apache HttpClient is instructed to use system properties: this may yield in unwanted side-effects!");
            LOGGER.warn("Please use documented means to configure resolver transport.");
            builder.useSystemProperties();
            SystemProxyAuthenticationStrategy systemProxyAuth = new SystemProxyAuthenticationStrategy();
            builder.setProxyAuthenticationStrategy(systemProxyAuth);
            builder.addInterceptorFirst(systemProxyAuth);
        }

        // capture SSL session for logging purposes (https://issues.apache.org/jira/browse/HTTPCLIENT-2164)
        builder.setRequestExecutor(new HttpRequestExecutor() {

            @Override
            public HttpResponse execute(HttpRequest request, HttpClientConnection conn, HttpContext context)
                    throws IOException, HttpException {
                if (conn instanceof ManagedHttpClientConnection) {
                    context.setAttribute(
                            CONTEXT_ATTRIBUTE_NAME_SSL_SESSION, ((ManagedHttpClientConnection) conn).getSSLSession());
                }
                if (requestSigner != null
                        && !"CONNECT".equalsIgnoreCase(request.getRequestLine().getMethod())
                        && originScope.isOrigin(context)) {
                    signRequest(request, context);
                }
                return super.execute(request, conn, context);
            }
        });

        HttpTransporterUtils.getHttpExpectContinue(session, repository).ifPresent(state::setExpectContinue);
        if (!HttpTransporterUtils.isHttpReuseConnections(session, repository)) {
            builder.setConnectionReuseStrategy(NoConnectionReuseStrategy.INSTANCE);
        }

        if (session.getCache() != null) {
            this.authCache = (AuthCache) session.getCache()
                    .computeIfAbsent(
                            session,
                            Keys.of(
                                    getClass(),
                                    repository.getId() + "-" + StringDigestUtil.sha1(repository.toString())),
                            ConcurrentAuthCache::new);
        } else {
            this.authCache = new ConcurrentAuthCache();
        }
        this.client = builder.build();
    }

    private static HttpHost toHost(Proxy proxy) {
        HttpHost host = null;
        if (proxy != null) {
            // in Maven, the proxy.protocol is used for proxy matching against remote repository protocol; no TLS proxy
            // support
            // https://github.com/apache/maven/issues/2519
            // https://github.com/apache/maven-resolver/issues/745
            host = new HttpHost(proxy.getHost(), proxy.getPort());
        }
        return host;
    }

    private static CredentialsProvider toCredentialsProvider(
            HttpHost server, AuthenticationContext serverAuthCtx, HttpHost proxy, AuthenticationContext proxyAuthCtx) {
        CredentialsProvider provider =
                toCredentialsProvider(server.getHostName(), effectivePort(server), serverAuthCtx);
        if (proxy != null) {
            CredentialsProvider p = toCredentialsProvider(proxy.getHostName(), proxy.getPort(), proxyAuthCtx);
            provider = new DemuxCredentialsProvider(provider, p, proxy);
        }
        return provider;
    }

    /**
     * Determines the effective port of the given host: the explicit port if present, otherwise the default port
     * implied by the scheme. Used to bind repository credentials to the repository's own origin (host and port)
     * instead of {@link AuthScope#ANY_PORT}: with any-port scoping, a request landing on the same host but a
     * different port - for example after an https-to-http downgrade redirect - would still be eligible to
     * receive the credentials.
     */
    static int effectivePort(HttpHost host) {
        if (host.getPort() >= 0) {
            return host.getPort();
        }
        return "https".equalsIgnoreCase(host.getSchemeName()) ? 443 : 80;
    }

    private static CredentialsProvider toCredentialsProvider(String host, int port, AuthenticationContext ctx) {
        DeferredCredentialsProvider provider = new DeferredCredentialsProvider();
        if (ctx != null) {
            AuthScope basicScope = new AuthScope(host, port);
            provider.setCredentials(basicScope, new DeferredCredentialsProvider.BasicFactory(ctx));

            AuthScope ntlmScope = new AuthScope(host, port, AuthScope.ANY_REALM, "ntlm");
            provider.setCredentials(ntlmScope, new DeferredCredentialsProvider.NtlmFactory(ctx));
        }
        return provider;
    }

    LocalState getState() {
        return state;
    }

    private URI resolve(TransportTask task) {
        return UriUtils.resolve(baseUri, task.getLocation());
    }

    @Override
    protected void implPeek(PeekTask task) throws Exception {
        HttpHead request = commonHeaders(new HttpHead(resolve(task)));
        try {
            execute(request, null, task.getListener());
        } catch (HttpResponseException e) {
            throw new HttpTransporterException(e.getStatusCode());
        }
    }

    @Override
    protected void implGet(GetTask task) throws Exception {
        boolean resume = true;

        EntityGetter getter = new EntityGetter(task);
        HttpGet request = commonHeaders(new HttpGet(resolve(task)));
        if (sendRfc9457Accept) {
            ApacheRFC9457Reporter.INSTANCE.prepareRequest(request);
        }
        while (true) {
            final boolean resumeRequested = resume;
            try {
                if (resumeRequested) {
                    resume(request, task);
                }
                // a 412 to a resume request is retried below as a plain GET, so that response is not reported
                execute(
                        request,
                        getter,
                        task.getListener(),
                        status -> resumeRequested && status == HttpStatus.SC_PRECONDITION_FAILED);
                break;
            } catch (HttpResponseException e) {
                if (resume
                        && e.getStatusCode() == HttpStatus.SC_PRECONDITION_FAILED
                        && request.containsHeader(HttpHeaders.RANGE)) {
                    request = commonHeaders(new HttpGet(resolve(task)));
                    resume = false;
                    continue;
                }
                throw new HttpTransporterException(e.getStatusCode());
            }
        }
    }

    @Override
    protected void implPut(PutTask task) throws Exception {
        PutTaskEntity entity = new PutTaskEntity(task);
        HttpPut request = commonHeaders(entity(new HttpPut(resolve(task)), entity));
        if (sendRfc9457Accept) {
            ApacheRFC9457Reporter.INSTANCE.prepareRequest(request);
        }
        try {
            execute(request, null, task.getListener());
        } catch (HttpResponseException e) {
            if (e.getStatusCode() == HttpStatus.SC_EXPECTATION_FAILED && request.containsHeader(HttpHeaders.EXPECT)) {
                state.setExpectContinue(false);
                request = commonHeaders(entity(new HttpPut(request.getURI()), entity));
                execute(request, null, task.getListener());
                return;
            }
            throw new HttpTransporterException(e.getStatusCode());
        }
    }

    private void execute(HttpUriRequest request, EntityGetter getter, TransportListener listener) throws Exception {
        execute(request, getter, listener, status -> false);
    }

    /**
     * @param discardedStatus the response statuses the caller retries with another request; such a response does
     *                        not serve the transfer, so its transport properties are not reported
     */
    private void execute(
            HttpUriRequest request, EntityGetter getter, TransportListener listener, IntPredicate discardedStatus)
            throws Exception {
        try {
            SharingHttpContext context = new SharingHttpContext(state);
            context.setAuthCache(authCache);
            prepare(request, context);
            try (CloseableHttpResponse response = client.execute(server, request, context)) {
                try {
                    if (!discardedStatus.test(response.getStatusLine().getStatusCode())) {
                        Map<TransferEvent.TransportPropertyKey, Object> transportProperties =
                                createTransportProperties(response, context);
                        listener.transportPropertiesAvailable(transportProperties);
                    }
                    handleStatus(response);
                    if (getter != null) {
                        getter.handle(response);
                    }
                } finally {
                    EntityUtils.consumeQuietly(response.getEntity());
                }
            }
        } catch (IOException e) {
            if (e.getCause() instanceof TransferCancelledException) {
                throw (Exception) e.getCause();
            }
            throw e;
        }
    }

    private void prepare(HttpUriRequest request, SharingHttpContext context) throws Exception {
        final boolean put = HttpPut.METHOD_NAME.equalsIgnoreCase(request.getMethod());
        if (requestSigner == null && (preemptiveAuth || (preemptivePutAuth && put))) {
            context.getAuthCache().put(server, new BasicScheme(credentialsCharset));
        }
        if (supportWebDav) {
            if (state.getWebDav() == null && (put || isPayloadPresent(request))) {
                HttpOptions req = commonHeaders(new HttpOptions(request.getURI()));
                try (CloseableHttpResponse response = client.execute(server, req, context)) {
                    state.setWebDav(response.containsHeader(HttpHeaders.DAV));
                    EntityUtils.consumeQuietly(response.getEntity());
                } catch (IOException e) {
                    LOGGER.debug("Failed to prepare HTTP context", e);
                }
            }
            if (put && Boolean.TRUE.equals(state.getWebDav())) {
                mkdirs(request.getURI(), context);
            }
        }
    }

    private void mkdirs(URI uri, SharingHttpContext context) throws Exception {
        List<URI> dirs = UriUtils.getDirectories(baseUri, uri);
        int index = 0;
        for (; index < dirs.size(); index++) {
            try (CloseableHttpResponse response =
                    client.execute(server, commonHeaders(new HttpMkCol(dirs.get(index))), context)) {
                try {
                    int status = response.getStatusLine().getStatusCode();
                    if (status < 300 || status == HttpStatus.SC_METHOD_NOT_ALLOWED) {
                        break;
                    } else if (status == HttpStatus.SC_CONFLICT) {
                        continue;
                    }
                    handleStatus(response);
                } finally {
                    EntityUtils.consumeQuietly(response.getEntity());
                }
            } catch (IOException e) {
                LOGGER.debug("Failed to create parent directory {}", dirs.get(index), e);
                return;
            }
        }
        for (index--; index >= 0; index--) {
            try (CloseableHttpResponse response =
                    client.execute(server, commonHeaders(new HttpMkCol(dirs.get(index))), context)) {
                try {
                    handleStatus(response);
                } finally {
                    EntityUtils.consumeQuietly(response.getEntity());
                }
            } catch (IOException e) {
                LOGGER.debug("Failed to create parent directory {}", dirs.get(index), e);
                return;
            }
        }
    }

    private <T extends HttpEntityEnclosingRequest> T entity(T request, HttpEntity entity) {
        request.setEntity(entity);
        return request;
    }

    /**
     * Signs the request as it is about to go on the wire, and only when it goes to the repository origin: after the
     * protocol interceptors set the {@code Host} header and removed the origin-scoped headers, and after any
     * redirect was resolved, so the signature covers the request actually sent. A hop to another origin is sent
     * without the signature headers, as it is sent without the repository's other credentials.
     */
    private void signRequest(HttpRequest request, HttpContext context) {
        HttpHost target = (HttpHost) context.getAttribute(HttpCoreContext.HTTP_TARGET_HOST);
        URI uri = signingUri(request, target);
        requestSigner
                .sign(request.getRequestLine().getMethod(), uri, signedHeaders)
                .forEach(request::setHeader);
    }

    /**
     * The URI to sign for the request, with the {@code Host} header the request is sent with: HttpClient 4 keeps an
     * explicit default port ({@code :443}, {@code :80}) in it, which signers leave out as the other clients do, so
     * the header is set to the form without it and the signed host is the one the server receives.
     */
    static URI signingUri(HttpRequest request, HttpHost target) {
        Header host = request.getFirstHeader(HttpHeaders.HOST);
        String authority = host != null ? host.getValue() : target.toHostString();
        String defaultPort = ":" + ("https".equalsIgnoreCase(target.getSchemeName()) ? 443 : 80);
        if (authority.endsWith(defaultPort)) {
            authority = authority.substring(0, authority.length() - defaultPort.length());
            request.setHeader(HttpHeaders.HOST, authority);
        }
        String requestUri = request.getRequestLine().getUri();
        return requestUri.startsWith("/")
                ? URI.create(target.getSchemeName() + "://" + authority + requestUri)
                : URI.create(requestUri);
    }

    private boolean isPayloadPresent(HttpUriRequest request) {
        if (request instanceof HttpEntityEnclosingRequest) {
            HttpEntity entity = ((HttpEntityEnclosingRequest) request).getEntity();
            return entity != null && entity.getContentLength() != 0;
        }
        return false;
    }

    private <T extends HttpUriRequest> T commonHeaders(T request) {
        request.setHeader(HttpHeaders.CACHE_CONTROL, "no-cache, no-store");
        request.setHeader(HttpHeaders.PRAGMA, "no-cache");

        if (state.isExpectContinue() && isPayloadPresent(request)) {
            request.setHeader(HttpHeaders.EXPECT, "100-continue");
        }

        for (Map.Entry<?, ?> entry : headers.entrySet()) {
            if (!(entry.getKey() instanceof String)) {
                continue;
            }
            if (entry.getValue() instanceof String) {
                request.setHeader(entry.getKey().toString(), entry.getValue().toString());
            } else {
                request.removeHeaders(entry.getKey().toString());
            }
        }

        if (!state.isExpectContinue()) {
            request.removeHeaders(HttpHeaders.EXPECT);
        }
        return request;
    }

    private <T extends HttpUriRequest> void resume(T request, GetTask task) throws IOException {
        long resumeOffset = task.getResumeOffset();
        if (resumeOffset > 0L && task.getDataPath() != null) {
            long lastModified = Files.getLastModifiedTime(task.getDataPath()).toMillis();
            request.setHeader(HttpHeaders.RANGE, "bytes=" + resumeOffset + '-');
            request.setHeader(
                    HttpHeaders.IF_UNMODIFIED_SINCE, DateUtils.formatDate(new Date(lastModified - 60L * 1000L)));
            request.setHeader(HttpHeaders.ACCEPT_ENCODING, "identity");
        }
    }

    private void handleStatus(CloseableHttpResponse response) throws Exception {
        int status = response.getStatusLine().getStatusCode();
        if (status >= 300) {
            ApacheRFC9457Reporter.INSTANCE.generateException(response, (statusCode, reasonPhrase) -> {
                throw new HttpResponseException(statusCode, reasonPhrase + " (" + statusCode + ")");
            });
        }
    }

    @Override
    protected void implClose() {
        try {
            client.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            // clear the (possibly decrypted) secrets and release the connection manager even if the client failed
            try {
                AuthenticationContext.close(repoAuthContext);
                AuthenticationContext.close(proxyAuthContext);
                state.close();
            } finally {
                if (requestSigner != null) {
                    requestSigner.close();
                }
            }
        }
    }

    private class EntityGetter {

        private final GetTask task;

        EntityGetter(GetTask task) {
            this.task = task;
        }

        public void handle(CloseableHttpResponse response) throws IOException, TransferCancelledException {
            HttpEntity entity = response.getEntity();
            if (entity == null) {
                entity = new ByteArrayEntity(new byte[0]);
            }

            long offset = 0L, length = entity.getContentLength();
            Header rangeHeader = response.getFirstHeader(HttpHeaders.CONTENT_RANGE);
            String range = rangeHeader != null ? rangeHeader.getValue() : null;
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

            final boolean resume = offset > 0L;
            final Path dataFile = task.getDataPath();
            if (dataFile == null) {
                try (InputStream is = entity.getContent()) {
                    utilGet(task, is, true, length, resume);
                    extractChecksums(response);
                }
            } else {
                try (PathProcessor.CollocatedTempFile tempFile = pathProcessor.newTempFile(dataFile)) {
                    task.setDataPath(tempFile.getPath(), resume);
                    if (resume && Files.isRegularFile(dataFile)) {
                        try (InputStream inputStream = Files.newInputStream(dataFile)) {
                            Files.copy(inputStream, tempFile.getPath(), StandardCopyOption.REPLACE_EXISTING);
                        }
                    }
                    try (InputStream is = entity.getContent()) {
                        utilGet(task, is, true, length, resume);
                    }
                    tempFile.move();
                } finally {
                    task.setDataPath(dataFile);
                }
            }
            if (task.getDataPath() != null) {
                Header lastModifiedHeader =
                        response.getFirstHeader(HttpHeaders.LAST_MODIFIED); // note: Wagon also does first not last
                if (lastModifiedHeader != null) {
                    Date lastModified = DateUtils.parseDate(lastModifiedHeader.getValue());
                    if (lastModified != null) {
                        pathProcessor.setLastModified(
                                task.getDataPath(),
                                HttpTransporterUtils.clampRemoteLastModified(lastModified.getTime()));
                    }
                }
            }
            extractChecksums(response);
        }

        private void extractChecksums(CloseableHttpResponse response) {
            Map<String, String> checksums = checksumExtractor.extractChecksums(headerGetter(response));
            if (checksums != null && !checksums.isEmpty()) {
                checksums.forEach(task::setChecksum);
            }
        }
    }

    private static Map<TransferEvent.TransportPropertyKey, Object> createTransportProperties(
            CloseableHttpResponse response, HttpCoreContext context) {
        HttpTransportPropertiesBuilder builder =
                new HttpTransportPropertiesBuilder(toHttpVersion(response.getProtocolVersion()));
        SSLSession sslSession = context.getAttribute(CONTEXT_ATTRIBUTE_NAME_SSL_SESSION, SSLSession.class);
        if (sslSession != null) {
            builder.withSslProtocol(sslSession.getProtocol());
            builder.withSslCipherSuite(sslSession.getCipherSuite());
        }
        // content encoding is not available (see https://issues.apache.org/jira/browse/HTTPCORE-792)
        return builder.build();
    }

    static HttpVersion toHttpVersion(ProtocolVersion version) {
        switch (version.getMajor()) {
            case 1:
                if (version.getMinor() == 0) {
                    return HttpVersion.HTTP_1_0;
                } else {
                    return HttpVersion.HTTP_1_1;
                }
            case 2:
                return HttpVersion.HTTP_2;
            case 3:
                return HttpVersion.HTTP_3;
            default:
                throw new IllegalArgumentException("Unknown version " + version.toString());
        }
    }

    private static Function<String, String> headerGetter(CloseableHttpResponse closeableHttpResponse) {
        return s -> {
            Header header = closeableHttpResponse.getFirstHeader(s);
            return header != null ? header.getValue() : null;
        };
    }

    private class PutTaskEntity extends AbstractHttpEntity {

        private final PutTask task;

        PutTaskEntity(PutTask task) {
            this.task = task;
        }

        @Override
        public boolean isRepeatable() {
            return true;
        }

        @Override
        public boolean isStreaming() {
            return false;
        }

        @Override
        public long getContentLength() {
            return task.getDataLength();
        }

        @Override
        public InputStream getContent() throws IOException {
            return task.newInputStream();
        }

        @Override
        public void writeTo(OutputStream os) throws IOException {
            try {
                utilPut(task, os, false);
            } catch (TransferCancelledException e) {
                throw (IOException) new InterruptedIOException().initCause(e);
            }
        }
    }

    private static void logImmediateRetry(
            HttpContext context, int executionCount, int retryCount, Throwable exception) {
        HttpCoreContext coreContext = HttpCoreContext.adapt(context);
        HttpRequest request = coreContext.getRequest();
        String method = request.getRequestLine().getMethod();
        URI uri = URIUtils.resolve(
                URI.create(coreContext.getTargetHost().toURI()),
                request.getRequestLine().getUri());
        HttpTransporter.logImmediateRetry(LOGGER, method, uri, executionCount - 1, retryCount + 1, exception);
    }

    private static void logRetry(
            HttpContext context,
            int executionCount,
            int retryCount,
            String reason,
            long retryInterval,
            String intervalReason) {
        HttpCoreContext coreContext = HttpCoreContext.adapt(context);
        HttpRequest request = coreContext.getRequest();
        String method = request.getRequestLine().getMethod();
        URI uri = URIUtils.resolve(
                URI.create(coreContext.getTargetHost().toURI()),
                request.getRequestLine().getUri());
        HttpTransporter.logRetry(
                LOGGER, method, uri, executionCount - 1, retryCount + 1, reason, retryInterval, intervalReason);
    }

    private static class ResolverServiceUnavailableRetryStrategy implements ServiceUnavailableRetryStrategy {
        private final int retryCount;

        private final long retryInterval;

        private final long retryIntervalMax;

        private final Set<Integer> serviceUnavailableHttpCodes;

        /**
         * Ugly, but forced by HttpClient API {@link ServiceUnavailableRetryStrategy}: the calls for
         * {@link #retryRequest(HttpResponse, int, HttpContext)} and {@link #getRetryInterval()} are done by same
         * thread and are actually done from spot that are very close to each other (almost subsequent calls).
         */
        private static final ThreadLocal<Long> RETRY_INTERVAL_HOLDER = new ThreadLocal<>();

        private ResolverServiceUnavailableRetryStrategy(
                int retryCount, long retryInterval, long retryIntervalMax, Set<Integer> serviceUnavailableHttpCodes) {
            if (retryCount < 0) {
                throw new IllegalArgumentException("retryCount must be >= 0");
            }
            if (retryInterval < 0L) {
                throw new IllegalArgumentException("retryInterval must be >= 0");
            }
            if (retryIntervalMax < 0L) {
                throw new IllegalArgumentException("retryIntervalMax must be >= 0");
            }
            this.retryCount = retryCount;
            this.retryInterval = retryInterval;
            this.retryIntervalMax = retryIntervalMax;
            this.serviceUnavailableHttpCodes = requireNonNull(serviceUnavailableHttpCodes);
        }

        @Override
        public boolean retryRequest(HttpResponse response, int executionCount, HttpContext context) {
            final boolean retry = executionCount <= retryCount
                    && (serviceUnavailableHttpCodes.contains(
                            response.getStatusLine().getStatusCode()));
            if (retry) {
                RETRY_INTERVAL_HOLDER.set(retryInterval(response, executionCount, context));
                return true;
            }
            RETRY_INTERVAL_HOLDER.remove();
            return false;
        }

        /**
         * Calculates retry interval in milliseconds. If {@link HttpHeaders#RETRY_AFTER} header present, it obeys it.
         * Otherwise, it returns {@link this#retryInterval} long value multiplied with {@code executionCount} (starts
         * from 1 and goes 2, 3,...).
         *
         * @return long representing the retry interval as milliseconds, capped at {@link #retryIntervalMax}.
         */
        private long retryInterval(HttpResponse httpResponse, int executionCount, HttpContext httpContext) {
            Long result = null;
            String intervalReason = "";
            Header header = httpResponse.getFirstHeader(HttpHeaders.RETRY_AFTER);
            if (header != null && header.getValue() != null) {
                String headerValue = header.getValue();
                if (headerValue.contains(":")) { // is date when to retry
                    Date when = DateUtils.parseDate(headerValue); // presumably future
                    if (when != null) {
                        result = Math.max(when.getTime() - System.currentTimeMillis(), 0L);
                        intervalReason = "Retry-After header with date value " + headerValue;
                    } else {
                        LOGGER.warn(
                                "Invalid Retry-After header value {} for request to {}",
                                headerValue,
                                httpContext.getAttribute(HttpCoreContext.HTTP_TARGET_HOST));
                    }
                } else {
                    try {
                        result = Long.parseLong(headerValue) * 1000L; // is in seconds
                        intervalReason = "Retry-After header with seconds value " + headerValue;
                    } catch (NumberFormatException e) {
                        // fall through
                        LOGGER.warn(
                                "Invalid Retry-After header value {} for request to {}",
                                headerValue,
                                httpContext.getAttribute(HttpCoreContext.HTTP_TARGET_HOST));
                    }
                }
            }
            if (result == null) {
                result = executionCount * this.retryInterval;
                intervalReason =
                        "retryInterval " + this.retryInterval + " ms multiplied by execution count " + executionCount;
            }
            if (result > retryIntervalMax) {
                intervalReason += ", capped at max value";
                result = retryIntervalMax;
            }
            logRetry(
                    httpContext,
                    executionCount,
                    retryCount,
                    "status " + httpResponse.getStatusLine().getStatusCode(),
                    result,
                    intervalReason);
            return result;
        }

        @Override
        public long getRetryInterval() {
            Long ri = RETRY_INTERVAL_HOLDER.get();
            if (ri == null) {
                return 0L;
            }
            RETRY_INTERVAL_HOLDER.remove();
            return ri;
        }
    }

    static class ConcurrentAuthCache implements AuthCache {
        private final ConcurrentHashMap<HttpHost, AuthScheme> map = new ConcurrentHashMap<>();

        private static HttpHost normalize(HttpHost host) {
            if (host.getPort() >= 0) {
                return host;
            }
            return new HttpHost(host.getHostName(), effectivePort(host), host.getSchemeName());
        }

        @Override
        public void put(HttpHost host, AuthScheme authScheme) {
            if (host != null && authScheme != null) {
                map.put(normalize(host), authScheme);
            }
        }

        @Override
        public AuthScheme get(HttpHost host) {
            if (host == null) {
                return null;
            }
            return map.get(normalize(host));
        }

        @Override
        public void remove(HttpHost host) {
            if (host != null) {
                map.remove(normalize(host));
            }
        }

        @Override
        public void clear() {
            map.clear();
        }
    }
}
