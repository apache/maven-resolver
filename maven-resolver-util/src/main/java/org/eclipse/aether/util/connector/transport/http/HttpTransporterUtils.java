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
package org.eclipse.aether.util.connector.transport.http;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

import org.eclipse.aether.ConfigurationProperties;
import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.repository.AuthenticationContext;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.util.ConfigUtils;

/**
 * A utility class to read HTTP transport related configuration. It implements all HTTP transport related configurations from
 * {@link ConfigurationProperties} and transport implementations are free to use those that are supported by themselves.
 *
 * @see ConfigurationProperties
 * @see RepositorySystemSession#getConfigProperties()
 * @since 2.0.15
 */
public final class HttpTransporterUtils {
    private HttpTransporterUtils() {}

    /**
     * Getter for {@link ConfigurationProperties#USER_AGENT}.
     */
    public static String getUserAgent(RepositorySystemSession session, RemoteRepository repository) {
        return ConfigUtils.getString(
                session,
                ConfigurationProperties.DEFAULT_USER_AGENT,
                ConfigurationProperties.USER_AGENT,
                "aether.connector.userAgent");
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTPS_SECURITY_MODE}.
     */
    public static String getHttpsSecurityMode(RepositorySystemSession session, RemoteRepository repository) {
        String result = ConfigUtils.getString(
                session,
                ConfigurationProperties.HTTPS_SECURITY_MODE_DEFAULT,
                ConfigurationProperties.HTTPS_SECURITY_MODE + "." + repository.getId(),
                ConfigurationProperties.HTTPS_SECURITY_MODE);
        if (!ConfigurationProperties.HTTPS_SECURITY_MODE_DEFAULT.equals(result)
                && !ConfigurationProperties.HTTPS_SECURITY_MODE_INSECURE.equals(result)) {
            throw new IllegalArgumentException("Unsupported '" + result + "' HTTPS security mode.");
        }
        return result;
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_CONNECTION_MAX_TTL}.
     */
    public static int getHttpConnectionMaxTtlSeconds(RepositorySystemSession session, RemoteRepository repository) {
        int result = ConfigUtils.getInteger(
                session,
                ConfigurationProperties.DEFAULT_HTTP_CONNECTION_MAX_TTL,
                ConfigurationProperties.HTTP_CONNECTION_MAX_TTL + "." + repository.getId(),
                ConfigurationProperties.HTTP_CONNECTION_MAX_TTL);
        if (result < 0) {
            throw new IllegalArgumentException(ConfigurationProperties.HTTP_CONNECTION_MAX_TTL + " value must be >= 0");
        }
        return result;
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_MAX_CONNECTIONS_PER_ROUTE}.
     */
    public static int getHttpMaxConnectionsPerRoute(RepositorySystemSession session, RemoteRepository repository) {
        int result = ConfigUtils.getInteger(
                session,
                ConfigurationProperties.DEFAULT_HTTP_MAX_CONNECTIONS_PER_ROUTE,
                ConfigurationProperties.HTTP_MAX_CONNECTIONS_PER_ROUTE + "." + repository.getId(),
                ConfigurationProperties.HTTP_MAX_CONNECTIONS_PER_ROUTE);
        if (result < 1) {
            throw new IllegalArgumentException(
                    ConfigurationProperties.HTTP_MAX_CONNECTIONS_PER_ROUTE + " value must be > 0");
        }
        return result;
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_HEADERS}.
     */
    @SuppressWarnings("unchecked")
    public static Map<String, String> getHttpHeaders(RepositorySystemSession session, RemoteRepository repository) {
        return (Map<String, String>) ConfigUtils.getMap(
                session,
                Collections.emptyMap(),
                ConfigurationProperties.HTTP_HEADERS + "." + repository.getId(),
                ConfigurationProperties.HTTP_HEADERS);
    }

    /**
     * RFC 9110 field name ("token" characters).
     */
    private static final Pattern TOKEN_HEADER_NAME = Pattern.compile("[!#$%&'*+.^_`|~0-9A-Za-z-]+");

    /**
     * Headers managed by the HTTP clients or connection level, refused as token header. Besides the headers refused by
     * the Java HttpClient (JDK transport), this includes the ones {@code HttpURLConnection} (URL transport) silently
     * drops, so a token header behaves the same with every transport.
     */
    private static final Set<String> RESTRICTED_TOKEN_HEADERS = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);

    static {
        RESTRICTED_TOKEN_HEADERS.addAll(Arrays.asList(
                "Access-Control-Request-Headers",
                "Access-Control-Request-Method",
                "Connection",
                "Content-Length",
                "Content-Transfer-Encoding",
                "Expect",
                "Host",
                "Keep-Alive",
                "Origin",
                "Proxy-Authorization",
                "TE",
                "Trailer",
                "Transfer-Encoding",
                "Upgrade",
                "Via"));
    }

    /**
     * Tells whether given name is allowed as HTTP token header name ({@link AuthenticationContext#HTTP_TOKEN_HEADERS}):
     * it must be a valid RFC 9110 field name, and not a header managed by the HTTP clients or the connection, nor
     * start with {@code Sec-} (silently dropped by {@code HttpURLConnection}, used by the URL transport) or
     * {@code Proxy-} (silently dropped by the Java HttpClient on requests to the server, used by the JDK transport).
     * Usable for early validation, for example of user settings; {@link #putTokenHeaders(AuthenticationContext, Map)}
     * applies the same rule.
     *
     * @param name the header name, may be {@code null}
     * @return {@code true} if the name is allowed
     * @since 2.0.27
     */
    public static boolean isValidTokenHeaderName(String name) {
        return name != null
                && TOKEN_HEADER_NAME.matcher(name).matches()
                && !RESTRICTED_TOKEN_HEADERS.contains(name)
                && !name.regionMatches(true, 0, "Sec-", 0, 4)
                && !name.regionMatches(true, 0, "Proxy-", 0, 6);
    }

    /**
     * Tells whether given value is allowed as HTTP token ({@link AuthenticationContext#HTTP_TOKEN_VALUE_PREFIX}): it
     * must not be blank, and may contain only visible ASCII characters, spaces and tabs, so every transport sends it
     * the same way. Usable for early validation, for example of user settings;
     * {@link #putTokenHeaders(AuthenticationContext, Map)} applies the same rule.
     *
     * @param value the token, may be {@code null}
     * @return {@code true} if the value is allowed
     * @since 2.0.27
     */
    public static boolean isValidTokenValue(String value) {
        if (value == null || value.trim().isEmpty()) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if ((c < 0x20 && c != '\t') || c > 0x7E) {
                return false;
            }
        }
        return true;
    }

    /**
     * Puts the token headers (listed in {@link AuthenticationContext#HTTP_TOKEN_HEADERS}, each with value stored under
     * {@link AuthenticationContext#HTTP_TOKEN_VALUE_PREFIX} followed by the header name) into given headers, replacing
     * any header with the same name (case insensitive). Token headers are authentication: transports must never send
     * them outside the repository origin, regardless of {@link ConfigurationProperties#HTTP_ORIGIN_SCOPED_HEADERS}.
     *
     * @param authContext the repository authentication context, may be {@code null}
     * @param headers the headers to put the token headers into, must not be {@code null}
     * @return the names of the token headers, case insensitive, never {@code null}, empty if authentication carries
     *         no token
     * @throws IllegalArgumentException if a listed header name is not allowed or listed twice, or its token is missing
     *                                  or not a valid header value
     * @since 2.0.27
     */
    public static Set<String> putTokenHeaders(
            AuthenticationContext authContext, Map<? super String, ? super String> headers) {
        String names = authContext != null ? authContext.get(AuthenticationContext.HTTP_TOKEN_HEADERS) : null;
        if (names == null) {
            return Collections.emptySet();
        }
        // validate all first, so nothing is put if any is invalid
        Map<String, String> tokens = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (String name : names.split(",", -1)) {
            String trimmed = name.trim();
            if (!isValidTokenHeaderName(trimmed)) {
                throw new IllegalArgumentException("Invalid HTTP token header name: " + trimmed);
            }
            if (tokens.containsKey(trimmed)) {
                throw new IllegalArgumentException("Duplicate HTTP token header name: " + trimmed);
            }
            String value = authContext.get(AuthenticationContext.HTTP_TOKEN_VALUE_PREFIX + trimmed);
            if (!isValidTokenValue(value)) {
                // never include the value itself: it is a secret
                throw new IllegalArgumentException("Missing or invalid HTTP token value for header " + trimmed
                        + ": must not be blank, and must contain only visible ASCII characters, spaces and tabs");
            }
            tokens.put(trimmed, value);
        }
        headers.keySet().removeIf(k -> tokens.containsKey(String.valueOf(k)));
        headers.putAll(tokens);
        return Collections.unmodifiableSet(tokens.keySet());
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_REDIRECT_MODE}.
     *
     * @since 2.0.25
     */
    public static ConfigurationProperties.RedirectMode getRedirectMode(
            RepositorySystemSession session, RemoteRepository repository) {
        return getRedirectMode(session, repository, null);
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_REDIRECT_MODE}, with an optional deprecated
     * transport-specific property as a fallback.
     *
     * @since 2.0.25
     */
    public static ConfigurationProperties.RedirectMode getRedirectMode(
            RepositorySystemSession session, RemoteRepository repository, String deprecatedTransportProperty) {
        String[] configurationProperties = deprecatedTransportProperty == null
                ? new String[] {
                    ConfigurationProperties.HTTP_REDIRECT_MODE + "." + repository.getId(),
                    ConfigurationProperties.HTTP_REDIRECT_MODE
                }
                : new String[] {
                    ConfigurationProperties.HTTP_REDIRECT_MODE + "." + repository.getId(),
                    ConfigurationProperties.HTTP_REDIRECT_MODE,
                    deprecatedTransportProperty + "." + repository.getId(),
                    deprecatedTransportProperty
                };
        return ConfigUtils.getEnum(
                session,
                ConfigurationProperties.RedirectMode.class,
                ConfigurationProperties.DEFAULT_REDIRECT_MODE,
                configurationProperties);
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_REDIRECT_MODE}, with an optional deprecated
     * transport-specific boolean property as a fallback. A {@code true} legacy value maps to {@code ANY}, and a
     * {@code false} value maps to {@code NONE}.
     *
     * @since 2.0.25
     */
    public static ConfigurationProperties.RedirectMode getRedirectMode(
            RepositorySystemSession session,
            RemoteRepository repository,
            boolean defaultFollowRedirects,
            String deprecatedTransportProperty) {
        ConfigurationProperties.RedirectMode mode = ConfigUtils.getEnum(
                session,
                ConfigurationProperties.RedirectMode.class,
                null,
                ConfigurationProperties.HTTP_REDIRECT_MODE + "." + repository.getId(),
                ConfigurationProperties.HTTP_REDIRECT_MODE);
        if (mode != null) {
            return mode;
        }
        boolean followRedirects = ConfigUtils.getBoolean(
                session,
                defaultFollowRedirects,
                deprecatedTransportProperty + "." + repository.getId(),
                deprecatedTransportProperty);
        return followRedirects ? ConfigurationProperties.RedirectMode.ANY : ConfigurationProperties.RedirectMode.NONE;
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_ORIGIN_SCOPED_HEADERS}.
     *
     * @since 2.0.25
     */
    public static boolean isOriginScopedHeaders(RepositorySystemSession session, RemoteRepository repository) {
        return isOriginScopedHeaders(session, repository, null);
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_ORIGIN_SCOPED_HEADERS}, with an optional deprecated
     * transport-specific property as a fallback.
     *
     * @since 2.0.25
     */
    public static boolean isOriginScopedHeaders(
            RepositorySystemSession session, RemoteRepository repository, String deprecatedTransportProperty) {
        return getHttpBoolean(
                session,
                ConfigurationProperties.DEFAULT_HTTP_ORIGIN_SCOPED_HEADERS,
                ConfigurationProperties.HTTP_ORIGIN_SCOPED_HEADERS,
                repository,
                deprecatedTransportProperty);
    }

    private static boolean getHttpBoolean(
            RepositorySystemSession session,
            boolean defaultValue,
            String configurationProperty,
            RemoteRepository repository,
            String deprecatedTransportProperty) {
        if (deprecatedTransportProperty == null) {
            return ConfigUtils.getBoolean(
                    session, defaultValue, configurationProperty + "." + repository.getId(), configurationProperty);
        }
        return ConfigUtils.getBoolean(
                session,
                defaultValue,
                configurationProperty + "." + repository.getId(),
                configurationProperty,
                deprecatedTransportProperty + "." + repository.getId(),
                deprecatedTransportProperty);
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_FOLLOW_INSECURE_REDIRECT}.
     *
     * @since 2.0.25
     */
    public static boolean isFollowInsecureRedirect(RepositorySystemSession session, RemoteRepository repository) {
        return isFollowInsecureRedirect(session, repository, null);
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_FOLLOW_INSECURE_REDIRECT}, with an optional deprecated
     * transport-specific property as a fallback.
     *
     * @since 2.0.25
     */
    public static boolean isFollowInsecureRedirect(
            RepositorySystemSession session, RemoteRepository repository, String deprecatedTransportProperty) {
        return getHttpBoolean(
                session,
                ConfigurationProperties.DEFAULT_HTTP_FOLLOW_INSECURE_REDIRECT,
                ConfigurationProperties.HTTP_FOLLOW_INSECURE_REDIRECT,
                repository,
                deprecatedTransportProperty);
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_REQUEST_SIGNER}: the signer configured for the repository, or
     * {@code null} when requests are not signed. For {@link ConfigurationProperties#HTTP_REQUEST_SIGNER_AWS_SIGV4}
     * the repository's username and password are the access key and secret key; without repository authentication
     * the {@code AWS_ACCESS_KEY_ID}, {@code AWS_SECRET_ACCESS_KEY} and {@code AWS_SESSION_TOKEN} environment
     * variables are used. A repository authentication with only one of the two is an error. The region comes from
     * {@link ConfigurationProperties#HTTP_AWS_REGION}, then the {@code AWS_REGION} and {@code AWS_DEFAULT_REGION}
     * environment variables, then the default.
     *
     * @throws IllegalStateException if signing is configured but no credentials can be found, or the repository
     *     authentication has only one of username and password
     * @throws IllegalArgumentException if an unknown signer is configured
     * @since 2.0.28
     */
    public static HttpRequestSigner getHttpRequestSigner(RepositorySystemSession session, RemoteRepository repository) {
        try (AuthenticationContext authContext = AuthenticationContext.forRepository(session, repository)) {
            return getHttpRequestSigner(session, repository, authContext);
        }
    }

    /**
     * Same as {@link #getHttpRequestSigner(RepositorySystemSession, RemoteRepository)}, with the repository
     * authentication context the transport already holds: the signer reads the credentials from it instead of
     * opening another one, and the caller still owns and closes the context.
     *
     * @param authContext the repository authentication context, may be {@code null} when the repository has no
     *     authentication
     * @since 2.0.28
     */
    public static HttpRequestSigner getHttpRequestSigner(
            RepositorySystemSession session, RemoteRepository repository, AuthenticationContext authContext) {
        String signer = ConfigUtils.getString(
                session,
                ConfigurationProperties.DEFAULT_HTTP_REQUEST_SIGNER,
                ConfigurationProperties.HTTP_REQUEST_SIGNER + "." + repository.getId(),
                ConfigurationProperties.HTTP_REQUEST_SIGNER);
        if (ConfigurationProperties.HTTP_REQUEST_SIGNER_NONE.equals(signer)) {
            return null;
        }
        if (ConfigurationProperties.HTTP_REQUEST_SIGNER_AWS_SIGV4.equals(signer)) {
            String region = ConfigUtils.getString(
                    session,
                    null,
                    ConfigurationProperties.HTTP_AWS_REGION + "." + repository.getId(),
                    ConfigurationProperties.HTTP_AWS_REGION);
            if (region == null) {
                region = emptyToNull(System.getenv("AWS_REGION"));
            }
            if (region == null) {
                region = emptyToNull(System.getenv("AWS_DEFAULT_REGION"));
            }
            if (region == null) {
                region = ConfigurationProperties.DEFAULT_HTTP_AWS_REGION;
            }
            String service = ConfigUtils.getString(
                    session,
                    ConfigurationProperties.DEFAULT_HTTP_AWS_SERVICE,
                    ConfigurationProperties.HTTP_AWS_SERVICE + "." + repository.getId(),
                    ConfigurationProperties.HTTP_AWS_SERVICE);
            if (authContext != null) {
                String accessKey = authContext.get(AuthenticationContext.USERNAME);
                // the context wipes its char[] values when it closes; the signer keeps its own copy
                char[] secretKey = authContext.get(AuthenticationContext.PASSWORD, char[].class);
                if (accessKey != null && secretKey != null) {
                    return new AwsSigV4RequestSigner(accessKey, secretKey, null, region, service);
                }
                if (accessKey != null || secretKey != null) {
                    throw new IllegalStateException("Repository " + repository.getId()
                            + " is configured for AWS Signature V4 but its authentication has only a "
                            + (accessKey != null ? "username (access key)" : "password (secret key)")
                            + ": set both, or neither to use the AWS_ACCESS_KEY_ID and AWS_SECRET_ACCESS_KEY"
                            + " environment variables");
                }
            }
            String accessKey = System.getenv("AWS_ACCESS_KEY_ID");
            String secretKey = System.getenv("AWS_SECRET_ACCESS_KEY");
            if (accessKey == null || secretKey == null) {
                throw new IllegalStateException("Repository " + repository.getId()
                        + " is configured for AWS Signature V4 but has no credentials: set the repository"
                        + " username (access key) and password (secret key), or the AWS_ACCESS_KEY_ID and"
                        + " AWS_SECRET_ACCESS_KEY environment variables");
            }
            char[] secretKeyChars = secretKey.toCharArray();
            try {
                return new AwsSigV4RequestSigner(
                        accessKey, secretKeyChars, emptyToNull(System.getenv("AWS_SESSION_TOKEN")), region, service);
            } finally {
                Arrays.fill(secretKeyChars, '\0');
            }
        }
        throw new IllegalArgumentException(
                "Unknown HTTP request signer '" + signer + "' configured for repository " + repository.getId());
    }

    /**
     * Collects the headers a request signer has to cover, and refuses headers the signer owns. Call it once the
     * token headers are in the configured headers (see {@link #putTokenHeaders(AuthenticationContext, Map)}):
     * the result holds the token headers, the configured {@code x-amz-*} headers and a configured {@code Content-MD5},
     * which are sent and signed; other configured headers are sent unsigned.
     *
     * @param signer the signer of the repository, may be {@code null}, then the result is empty
     * @param tokenHeaders the names of the token headers, as returned by
     *     {@link #putTokenHeaders(AuthenticationContext, Map)}
     * @param headers the configured headers including the token headers
     * @param repository the repository, used in the error message
     * @return the headers to pass to {@link HttpRequestSigner#sign(String, java.net.URI, Map)}: immutable and
     *     with case-insensitive names
     * @throws IllegalArgumentException if a token header or a configured header has a name in
     *     {@link HttpRequestSigner#signedHeaderNames()}: the signer sets those headers itself. The message names the
     *     repository, the header and the signer, never a header value.
     * @since 2.0.28
     */
    public static Map<String, String> getSignedHeaders(
            HttpRequestSigner signer, Set<String> tokenHeaders, Map<?, ?> headers, RemoteRepository repository) {
        if (signer == null) {
            return Collections.emptyMap();
        }
        Map<String, String> signed = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Map.Entry<?, ?> header : headers.entrySet()) {
            String name = String.valueOf(header.getKey());
            if (signer.signedHeaderNames().contains(name)) {
                throw new IllegalArgumentException("Repository " + repository.getId() + " sets header " + name
                        + (tokenHeaders.contains(name) ? " as a token header" : " in its HTTP headers")
                        + ", but the request signer " + signer.getClass().getSimpleName()
                        + " sets that header itself");
            }
            if (tokenHeaders.contains(name)
                    || name.regionMatches(true, 0, "x-amz-", 0, 6)
                    || "Content-MD5".equalsIgnoreCase(name)) {
                signed.put(name, String.valueOf(header.getValue()));
            }
        }
        return Collections.unmodifiableMap(signed);
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_PREEMPTIVE_AUTH}.
     */
    public static boolean isHttpPreemptiveAuth(RepositorySystemSession session, RemoteRepository repository) {
        return ConfigUtils.getBoolean(
                session,
                ConfigurationProperties.DEFAULT_HTTP_PREEMPTIVE_AUTH,
                ConfigurationProperties.HTTP_PREEMPTIVE_AUTH + "." + repository.getId(),
                ConfigurationProperties.HTTP_PREEMPTIVE_AUTH);
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_PREEMPTIVE_PUT_AUTH}.
     */
    public static boolean isHttpPreemptivePutAuth(RepositorySystemSession session, RemoteRepository repository) {
        return ConfigUtils.getBoolean(
                session,
                ConfigurationProperties.DEFAULT_HTTP_PREEMPTIVE_PUT_AUTH,
                ConfigurationProperties.HTTP_PREEMPTIVE_PUT_AUTH + "." + repository.getId(),
                ConfigurationProperties.HTTP_PREEMPTIVE_PUT_AUTH);
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_SUPPORT_WEBDAV}.
     */
    public static boolean isHttpSupportWebDav(RepositorySystemSession session, RemoteRepository repository) {
        return ConfigUtils.getBoolean(
                session,
                ConfigurationProperties.DEFAULT_HTTP_SUPPORT_WEBDAV,
                ConfigurationProperties.HTTP_SUPPORT_WEBDAV + "." + repository.getId(),
                ConfigurationProperties.HTTP_SUPPORT_WEBDAV);
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_SEND_RFC9457_ACCEPT}.
     *
     * @since 2.0.19
     */
    public static boolean isHttpSendRfc9457Accept(RepositorySystemSession session, RemoteRepository repository) {
        return ConfigUtils.getBoolean(
                session,
                ConfigurationProperties.DEFAULT_HTTP_SEND_RFC9457_ACCEPT,
                ConfigurationProperties.HTTP_SEND_RFC9457_ACCEPT + "." + repository.getId(),
                ConfigurationProperties.HTTP_SEND_RFC9457_ACCEPT);
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_CREDENTIAL_ENCODING}.
     */
    public static Charset getHttpCredentialsEncoding(RepositorySystemSession session, RemoteRepository repository) {
        return Charset.forName(ConfigUtils.getString(
                session,
                ConfigurationProperties.DEFAULT_HTTP_CREDENTIAL_ENCODING,
                ConfigurationProperties.HTTP_CREDENTIAL_ENCODING + "." + repository.getId(),
                ConfigurationProperties.HTTP_CREDENTIAL_ENCODING));
    }

    /**
     * Getter for {@link ConfigurationProperties#CONNECT_TIMEOUT}.
     */
    public static int getHttpConnectTimeout(RepositorySystemSession session, RemoteRepository repository) {
        return ConfigUtils.getInteger(
                session,
                ConfigurationProperties.DEFAULT_CONNECT_TIMEOUT,
                ConfigurationProperties.CONNECT_TIMEOUT + "." + repository.getId(),
                ConfigurationProperties.CONNECT_TIMEOUT);
    }

    /**
     * Getter for {@link ConfigurationProperties#REQUEST_TIMEOUT}.
     */
    public static int getHttpRequestTimeout(RepositorySystemSession session, RemoteRepository repository) {
        return ConfigUtils.getInteger(
                session,
                ConfigurationProperties.DEFAULT_REQUEST_TIMEOUT,
                ConfigurationProperties.REQUEST_TIMEOUT + "." + repository.getId(),
                ConfigurationProperties.REQUEST_TIMEOUT);
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_RETRY_HANDLER_COUNT}.
     */
    public static int getHttpRetryHandlerCount(RepositorySystemSession session, RemoteRepository repository) {
        int result = ConfigUtils.getInteger(
                session,
                ConfigurationProperties.DEFAULT_HTTP_RETRY_HANDLER_COUNT,
                ConfigurationProperties.HTTP_RETRY_HANDLER_COUNT + "." + repository.getId(),
                ConfigurationProperties.HTTP_RETRY_HANDLER_COUNT);
        if (result < 0) {
            throw new IllegalArgumentException(
                    ConfigurationProperties.HTTP_RETRY_HANDLER_COUNT + " value must be >= 0");
        }
        return result;
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_RETRY_HANDLER_INTERVAL}.
     */
    public static long getHttpRetryHandlerInterval(RepositorySystemSession session, RemoteRepository repository) {
        long result = ConfigUtils.getLong(
                session,
                ConfigurationProperties.DEFAULT_HTTP_RETRY_HANDLER_INTERVAL,
                ConfigurationProperties.HTTP_RETRY_HANDLER_INTERVAL + "." + repository.getId(),
                ConfigurationProperties.HTTP_RETRY_HANDLER_INTERVAL);
        if (result < 0) {
            throw new IllegalArgumentException(
                    ConfigurationProperties.HTTP_RETRY_HANDLER_INTERVAL + " value must be >= 0");
        }
        return result;
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_RETRY_HANDLER_INTERVAL_MAX}.
     */
    public static long getHttpRetryHandlerIntervalMax(RepositorySystemSession session, RemoteRepository repository) {
        long result = ConfigUtils.getLong(
                session,
                ConfigurationProperties.DEFAULT_HTTP_RETRY_HANDLER_INTERVAL_MAX,
                ConfigurationProperties.HTTP_RETRY_HANDLER_INTERVAL_MAX + "." + repository.getId(),
                ConfigurationProperties.HTTP_RETRY_HANDLER_INTERVAL_MAX);
        if (result < 0) {
            throw new IllegalArgumentException(
                    ConfigurationProperties.HTTP_RETRY_HANDLER_INTERVAL_MAX + " value must be >= 0");
        }
        return result;
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_EXPECT_CONTINUE}.
     */
    public static Optional<Boolean> getHttpExpectContinue(
            RepositorySystemSession session, RemoteRepository repository) {
        String expectContinue = ConfigUtils.getString(
                session,
                null,
                ConfigurationProperties.HTTP_EXPECT_CONTINUE + "." + repository.getId(),
                ConfigurationProperties.HTTP_EXPECT_CONTINUE);
        if (expectContinue != null) {
            return Optional.of(Boolean.parseBoolean(expectContinue));
        }
        return Optional.empty();
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_REUSE_CONNECTIONS}.
     */
    public static boolean isHttpReuseConnections(RepositorySystemSession session, RemoteRepository repository) {
        return ConfigUtils.getBoolean(
                session,
                ConfigurationProperties.DEFAULT_HTTP_REUSE_CONNECTIONS,
                ConfigurationProperties.HTTP_REUSE_CONNECTIONS + "." + repository.getId(),
                ConfigurationProperties.HTTP_REUSE_CONNECTIONS);
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_RETRY_HANDLER_SERVICE_UNAVAILABLE}.
     */
    public static Set<Integer> getHttpServiceUnavailableCodes(
            RepositorySystemSession session, RemoteRepository repository) {
        String stringValue = ConfigUtils.getString(
                session,
                ConfigurationProperties.DEFAULT_HTTP_RETRY_HANDLER_SERVICE_UNAVAILABLE,
                ConfigurationProperties.HTTP_RETRY_HANDLER_SERVICE_UNAVAILABLE + "." + repository.getId(),
                ConfigurationProperties.HTTP_RETRY_HANDLER_SERVICE_UNAVAILABLE);
        Set<Integer> result = new HashSet<>();
        try {
            for (String code : ConfigUtils.parseCommaSeparatedUniqueNames(stringValue)) {
                result.add(Integer.parseInt(code));
            }
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    "Illegal HTTP codes for " + ConfigurationProperties.HTTP_RETRY_HANDLER_SERVICE_UNAVAILABLE
                            + " (list of integers): " + stringValue);
        }
        return result;
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_LOCAL_ADDRESS}.
     */
    public static Optional<InetAddress> getHttpLocalAddress(
            RepositorySystemSession session, RemoteRepository repository) {
        String bindAddress = ConfigUtils.getString(
                session,
                null,
                ConfigurationProperties.HTTP_LOCAL_ADDRESS + "." + repository.getId(),
                ConfigurationProperties.HTTP_LOCAL_ADDRESS);
        if (bindAddress != null) {
            try {
                return Optional.of(InetAddress.getByName(bindAddress));
            } catch (UnknownHostException uhe) {
                throw new IllegalArgumentException(
                        "Given bind address (" + bindAddress + ") cannot be resolved for remote repository "
                                + repository,
                        uhe);
            }
        }
        return Optional.empty();
    }

    /**
     * Getter for {@link ConfigurationProperties#HTTP_VERSION}.
     */
    public static ConfigurationProperties.HttpVersion getHttpVersion(
            RepositorySystemSession session, RemoteRepository repository) {
        return ConfigUtils.getEnum(
                session,
                ConfigurationProperties.HttpVersion.class,
                ConfigurationProperties.DEFAULT_HTTP_VERSION,
                ConfigurationProperties.HTTP_VERSION + "." + repository.getId(),
                ConfigurationProperties.HTTP_VERSION);
    }

    /**
     * Clamps a remote-supplied {@code Last-Modified} timestamp to the local clock: returns the given value as-is,
     * or the current time when the value lies in the future.
     * <p>
     * HTTP transports stamp the downloaded file's modification time from the server-provided {@code Last-Modified}
     * header, and the update check manager subsequently uses that file modification time as the {@code lastUpdated}
     * instant for update-policy cutoffs. A repository serving a far-future {@code Last-Modified} date would otherwise
     * permanently suppress interval-based update checks for that path. Update-interval decisions must rest on
     * locally-observed time, so future-dated values are clamped to {@code System.currentTimeMillis()}.
     *
     * @param lastModifiedMillis the last modified timestamp in milliseconds since the epoch, as supplied by the
     *                           remote server
     * @return the supplied value, clamped to the local wall clock
     * @since 2.0.23
     */
    public static long clampRemoteLastModified(long lastModifiedMillis) {
        return Math.min(lastModifiedMillis, System.currentTimeMillis());
    }

    /**
     * Shared code to create "base {@link URI}" for most common HTTP remote repositories and all HTTP transports.
     * Note: this method just applies common validation and adjustments to URI, but it does not enforce protocol
     * to be HTTP/HTTPS!
     * <p>
     * Validations and adjustments applied:
     * <ul>
     *     <li>URI string is parsed from {@link RemoteRepository#getUrl()} returned string</li>
     *     <li>URI must have parsable {@link URI#parseServerAuthority()}</li>
     *     <li>URI must not be opaque</li>
     *     <li>URI must not have fragment or query</li>
     *     <li>URI path is adjusted to end with {@code /} (slash).</li>
     * </ul>
     *
     * @since 2.0.18
     */
    public static URI getBaseUri(RemoteRepository repository) throws URISyntaxException {
        URI uri = new URI(repository.getUrl()).parseServerAuthority();
        if (uri.isOpaque()) {
            throw new URISyntaxException(repository.getUrl(), "URL must not be opaque");
        }
        if (uri.getRawFragment() != null || uri.getRawQuery() != null) {
            throw new URISyntaxException(repository.getUrl(), "URL must not have fragment or query");
        }
        String path = uri.getRawPath();
        if (path == null) {
            path = "/";
        }
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        if (!path.endsWith("/")) {
            path = path + "/";
        }
        return new URI(uri.getScheme() + "://" + uri.getRawAuthority() + path);
    }
}
