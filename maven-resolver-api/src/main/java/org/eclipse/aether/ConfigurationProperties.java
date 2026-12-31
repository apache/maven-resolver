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
package org.eclipse.aether;

/**
 * The keys and defaults for common configuration properties.
 *
 * @see RepositorySystemSession#getConfigProperties()
 */
public final class ConfigurationProperties {

    /**
     * Prefix for all configurations. <em>For internal use only.</em>
     *
     * @since 2.0.0
     */
    public static final String PREFIX_AETHER = "aether.";

    /**
     * Prefix for repository system related configurations. <em>For internal use only.</em>
     *
     * @since 2.0.0
     */
    public static final String PREFIX_SYSTEM = PREFIX_AETHER + "system.";

    /**
     * Prefix for sync context related configurations. <em>For internal use only.</em>
     *
     * @since 2.0.0
     */
    public static final String PREFIX_SYNC_CONTEXT = PREFIX_AETHER + "syncContext.";

    /**
     * Prefix for connector related configurations. <em>For internal use only.</em>
     *
     * @since 2.0.0
     */
    public static final String PREFIX_CONNECTOR = PREFIX_AETHER + "connector.";

    /**
     * Prefix for layout related configurations. <em>For internal use only.</em>
     *
     * @since 2.0.0
     */
    public static final String PREFIX_LAYOUT = PREFIX_AETHER + "layout.";

    /**
     * Prefix for checksum related configurations. <em>For internal use only.</em>
     *
     * @since 2.0.0
     */
    public static final String PREFIX_CHECKSUMS = PREFIX_AETHER + "checksums.";

    /**
     * Prefix for local repository manager related configurations. <em>For internal use only.</em>
     *
     * @since 2.0.0
     */
    public static final String PREFIX_LRM = PREFIX_AETHER + "lrm.";

    /**
     * Prefix for generator related configurations. <em>For internal use only.</em>
     *
     * @since 2.0.0
     */
    public static final String PREFIX_GENERATOR = PREFIX_AETHER + "generator.";

    /**
     * Prefix for util related configurations. <em>For internal use only.</em>
     *
     * @since 2.0.10
     */
    public static final String PREFIX_UTIL = PREFIX_AETHER + "util.";

    /**
     * Prefix for installer related configurations. <em>For internal use only.</em>
     *
     * @since 2.0.25
     */
    public static final String PREFIX_INSTALLER = PREFIX_AETHER + "installer.";

    /**
     * Prefix for transport related configurations. <em>For internal use only.</em>
     *
     * @since 2.0.0
     */
    public static final String PREFIX_TRANSPORT = PREFIX_AETHER + "transport.";

    /**
     * Prefix for HTTP protocol related configurations. <em>For internal use only.</em>
     *
     * @since 2.0.0
     */
    public static final String PREFIX_TRANSPORT_HTTP = PREFIX_TRANSPORT + "http.";

    /**
     * Prefix for HTTPS protocol related configurations. <em>For internal use only.</em>
     *
     * @since 2.0.0
     */
    public static final String PREFIX_TRANSPORT_HTTPS = PREFIX_TRANSPORT + "https.";

    /**
     * The prefix for properties that control the priority of pluggable extensions like transporters. For example, for
     * an extension with the fully qualified class name "org.eclipse.MyExtensionFactory", the configuration properties
     * "aether.priority.org.eclipse.MyExtensionFactory", "aether.priority.MyExtensionFactory" and
     * "aether.priority.MyExtension" will be consulted for the priority, in that order (obviously, the last key is only
     * tried if the class name ends with "Factory"). The corresponding value is a float and the special value
     * {@link Float#NaN} or "NaN" (case-sensitive) can be used to disable the extension.
     */
    public static final String PREFIX_PRIORITY = PREFIX_AETHER + "priority.";

    /**
     * A flag indicating whether the priorities of pluggable extensions are implicitly given by their iteration order
     * such that the first extension has the highest priority. If set, an extension's built-in priority as well as any
     * corresponding {@code aether.priority.*} configuration properties are ignored when searching for a suitable
     * implementation among the available extensions. This priority mode is meant for cases where the application will
     * present/inject extensions in the desired search order.
     *
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.Boolean}
     * @configurationDefaultValue {@link #DEFAULT_IMPLICIT_PRIORITIES}
     * @configurationRepoIdSuffix No
     */
    public static final String IMPLICIT_PRIORITIES = PREFIX_PRIORITY + "implicit";

    /**
     * The default extension priority mode if {@link #IMPLICIT_PRIORITIES} isn't set.
     */
    public static final boolean DEFAULT_IMPLICIT_PRIORITIES = false;

    /**
     * A flag indicating whether the created ordered components should be cached in session.
     *
     * @since 2.0.0
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.Boolean}
     * @configurationDefaultValue {@link #DEFAULT_CACHED_PRIORITIES}
     * @configurationRepoIdSuffix No
     */
    public static final String CACHED_PRIORITIES = PREFIX_PRIORITY + "cached";

    /**
     * The default caching of priority components if {@link #CACHED_PRIORITIES} isn't set. Default value is {@code true}.
     *
     * @since 2.0.0
     */
    public static final boolean DEFAULT_CACHED_PRIORITIES = true;

    /**
     * The priority to use for a certain extension class. {@code &lt;class&gt;} can either be the fully qualified
     * name or the simple name of a class. If the class name ends with Factory that suffix could optionally be left out.
     * This configuration is used by {@code org.eclipse.aether.internal.impl.PrioritizedComponents} internal utility
     * to sort classes by priority. This is reusable utility (so an extension can make use of it), but by default
     * in "vanilla" Resolver following classes are sorted:
     * <ul>
     *     <li>{@code org.eclipse.aether.spi.localrepo.LocalRepositoryManagerFactory}</li>
     *     <li>{@code org.eclipse.aether.spi.connector.RepositoryConnectorFactory}</li>
     *     <li>{@code org.eclipse.aether.spi.connector.layout.RepositoryLayoutFactory}</li>
     *     <li>{@code org.eclipse.aether.spi.connector.transport.TransporterFactory}</li>
     *     <li>{@code org.eclipse.aether.spi.artifact.decorator.ArtifactDecoratorFactory}</li>
     *     <li>{@code org.eclipse.aether.spi.artifact.generator.ArtifactGeneratorFactory}</li>
     *     <li>{@code org.eclipse.aether.impl.MetadataGeneratorFactory}</li>
     * </ul>
     *
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.Float}
     * @configurationRepoIdSuffix No
     */
    public static final String CLASS_PRIORITIES = PREFIX_PRIORITY + "<class>";

    /**
     * A flag indicating whether interaction with the user is allowed.
     *
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.Boolean}
     * @configurationDefaultValue {@link #DEFAULT_INTERACTIVE}
     * @configurationRepoIdSuffix No
     */
    public static final String INTERACTIVE = PREFIX_AETHER + "interactive";

    /**
     * The default interactive mode if {@link #INTERACTIVE} isn't set.
     */
    public static final boolean DEFAULT_INTERACTIVE = false;

    /**
     * The user agent that repository connectors should report to servers.
     *
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.String}
     * @configurationDefaultValue {@link #DEFAULT_USER_AGENT}
     * @configurationRepoIdSuffix No
     */
    public static final String USER_AGENT = PREFIX_TRANSPORT_HTTP + "userAgent";

    /**
     * The default user agent to use if {@link #USER_AGENT} isn't set.
     */
    public static final String DEFAULT_USER_AGENT = "Aether";

    /**
     * The maximum amount of time (in milliseconds) to wait for a successful connection to a remote server. Non-positive
     * values indicate no timeout.
     *
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.Integer}
     * @configurationDefaultValue {@link #DEFAULT_CONNECT_TIMEOUT}
     * @configurationRepoIdSuffix Yes
     */
    public static final String CONNECT_TIMEOUT = PREFIX_TRANSPORT_HTTP + "connectTimeout";

    /**
     * The default connect timeout to use if {@link #CONNECT_TIMEOUT} isn't set.
     */
    public static final int DEFAULT_CONNECT_TIMEOUT = 30 * 1000;

    /**
     * The maximum amount of time (in milliseconds) to wait for remaining data to arrive from a remote server. Note that
     * this timeout does not restrict the overall duration of a request, it only restricts the duration of inactivity
     * between consecutive data packets. Non-positive values indicate no timeout.
     *
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.Integer}
     * @configurationDefaultValue {@link #DEFAULT_REQUEST_TIMEOUT}
     * @configurationRepoIdSuffix Yes
     */
    public static final String REQUEST_TIMEOUT = PREFIX_TRANSPORT_HTTP + "requestTimeout";

    /**
     * The default request timeout to use if {@link #REQUEST_TIMEOUT} isn't set.
     */
    public static final int DEFAULT_REQUEST_TIMEOUT = 1800 * 1000;

    /**
     * The request headers to use for HTTP-based repository connectors. The headers are specified using a
     * {@code Map<String, String>}, mapping a header name to its value. Besides this general key, clients may also
     * specify headers for a specific remote repository by appending the suffix {@code .&lt;repoId&gt;} to this key when
     * storing the headers map. The repository-specific headers map is supposed to be complete, i.e. is not merged with
     * the general headers map.
     * <p>
     * <strong>Security note:</strong> configured headers are attached to every request the transport sends for the
     * repository and, depending on the transport implementation, may be re-sent when the repository responds with
     * a redirect - including redirects that leave the repository origin. Avoid placing credentials (for example
     * {@code Authorization}, cookies or private token headers) in this map where repository authentication can be
     * used instead: repository authentication is negotiated per host. All shipped HTTP transports scope configured
     * headers to the repository origin by default, controlled by {@link #HTTP_ORIGIN_SCOPED_HEADERS}.
     *
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.util.Map}
     * @configurationRepoIdSuffix Yes
     */
    public static final String HTTP_HEADERS = PREFIX_TRANSPORT_HTTP + "headers";

    /**
     * The mode that controls how HTTP redirects are handled. By default, any redirect is followed, but this can be
     * restricted to only redirects within the same authority or no redirects at all.
     *
     * @since 2.0.25
     */
    public enum RedirectMode {
        /**
         * No redirects allowed.
         */
        NONE,
        /**
         * Redirects only within same authority.
         */
        SAME_AUTHORITY,
        /**
         * Any redirect is followed.
         */
        ANY
    }

    /**
     * Optionally restricts following HTTP redirects to either the same authority or not allowing any redirects at all.
     * By default any redirect is followed.
     * Blocked redirects lead to exceptions being thrown by the transport.
     *
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link ConfigurationProperties.RedirectMode}
     * @configurationDefaultValue {@link #DEFAULT_REDIRECT_MODE}
     * @configurationRepoIdSuffix Yes
     * @since 2.0.25
     * @see #HTTP_ORIGIN_SCOPED_HEADERS
     * @see #HTTP_FOLLOW_INSECURE_REDIRECT
     */
    public static final String HTTP_REDIRECT_MODE = PREFIX_TRANSPORT_HTTP + "redirectMode";

    /**
     * Default value if {@link #HTTP_REDIRECT_MODE} is not set.
     *
     * @since 2.0.25
     */
    public static final RedirectMode DEFAULT_REDIRECT_MODE = RedirectMode.ANY;

    /**
     * If enabled (default), HTTP transports only send configured request headers and preemptively applied
     * {@code Authorization} on requests targeting the repository origin.
     *
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.Boolean}
     * @configurationDefaultValue {@link #DEFAULT_HTTP_ORIGIN_SCOPED_HEADERS}
     * @configurationRepoIdSuffix Yes
     * @since 2.0.25
     * @see #HTTP_REDIRECT_MODE
     */
    public static final String HTTP_ORIGIN_SCOPED_HEADERS = PREFIX_TRANSPORT_HTTP + "originScopedHeaders";

    /**
     * The default value for {@link #HTTP_ORIGIN_SCOPED_HEADERS}: {@code true}.
     *
     * @since 2.0.25
     */
    public static final boolean DEFAULT_HTTP_ORIGIN_SCOPED_HEADERS = true;

    /**
     * If enabled, HTTP transports follow redirects that downgrade the protocol from HTTPS to HTTP. Disabled by
     * default because such a downgrade removes transport encryption from artifact and checksum bytes.
     *
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.Boolean}
     * @configurationDefaultValue {@link #DEFAULT_HTTP_FOLLOW_INSECURE_REDIRECT}
     * @configurationRepoIdSuffix Yes
     * @since 2.0.25
     */
    public static final String HTTP_FOLLOW_INSECURE_REDIRECT = PREFIX_TRANSPORT_HTTP + "followInsecureRedirect";

    /**
     * The default value for {@link #HTTP_FOLLOW_INSECURE_REDIRECT}: {@code false}.
     *
     * @since 2.0.25
     */
    public static final boolean DEFAULT_HTTP_FOLLOW_INSECURE_REDIRECT = false;

    /**
     * The encoding/charset to use when exchanging credentials with HTTP servers. Besides this general key, clients may
     * also specify the encoding for a specific remote repository by appending the suffix {@code .&lt;repoId&gt;} to this key
     * when storing the charset name.
     *
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.String}
     * @configurationDefaultValue {@link #DEFAULT_HTTP_CREDENTIAL_ENCODING}
     * @configurationRepoIdSuffix Yes
     */
    public static final String HTTP_CREDENTIAL_ENCODING = PREFIX_TRANSPORT_HTTP + "credentialEncoding";

    /**
     * The default encoding/charset to use if {@link #HTTP_CREDENTIAL_ENCODING} isn't set.
     */
    public static final String DEFAULT_HTTP_CREDENTIAL_ENCODING = "ISO-8859-1";

    /**
     * The maximum number of times a request to a remote server should be retried in case of an error.
     *
     * @since 1.9.6
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.Integer}
     * @configurationDefaultValue {@link #DEFAULT_HTTP_RETRY_HANDLER_COUNT}
     * @configurationRepoIdSuffix Yes
     */
    public static final String HTTP_RETRY_HANDLER_COUNT = PREFIX_TRANSPORT_HTTP + "retryHandler.count";

    /**
     * The default number of retries to use if {@link #HTTP_RETRY_HANDLER_COUNT} isn't set.
     *
     * @since 1.9.6
     */
    public static final int DEFAULT_HTTP_RETRY_HANDLER_COUNT = 3;

    /**
     * The initial delay in milliseconds for retried requests after receiving a server response with status
     * "service unavailable" or "too many requests" (HTTP codes 429, 502, 503, and 504). Accepts long as milliseconds.
     * This value is used if the remote server does not use {@code Retry-After} header, in which case the server value
     * is obeyed. This delay is increased for every retry, up to {@link #HTTP_RETRY_HANDLER_INTERVAL_MAX}.
     *
     * @since 1.9.16
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.Long}
     * @configurationDefaultValue {@link #DEFAULT_HTTP_RETRY_HANDLER_INTERVAL}
     * @configurationRepoIdSuffix Yes
     */
    public static final String HTTP_RETRY_HANDLER_INTERVAL = PREFIX_TRANSPORT_HTTP + "retryHandler.interval";

    /**
     * The default initial retry delay to use if {@link #HTTP_RETRY_HANDLER_INTERVAL} isn't set.
     * Default value 5000ms.
     *
     * @since 1.9.16
     */
    public static final long DEFAULT_HTTP_RETRY_HANDLER_INTERVAL = 5000L;

    /**
     * The maximum delay in milliseconds for retried requests. Every delay is capped to this value.
     * This is a security measure to avoid malicious servers from stalling the build for too long.
     *
     * @since 1.9.16
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.Long}
     * @configurationDefaultValue {@link #DEFAULT_HTTP_RETRY_HANDLER_INTERVAL_MAX}
     * @configurationRepoIdSuffix Yes
     */
    public static final String HTTP_RETRY_HANDLER_INTERVAL_MAX = PREFIX_TRANSPORT_HTTP + "retryHandler.intervalMax";

    /**
     * The default retry delay maximum to use if {@link #HTTP_RETRY_HANDLER_INTERVAL_MAX} isn't set.
     * Default value 5 minutes.
     *
     * @since 1.9.16
     */
    public static final long DEFAULT_HTTP_RETRY_HANDLER_INTERVAL_MAX = 300_000L;

    /**
     * The HTTP codes of remote server responses that should be handled as "service unavailable" or "too many requests"
     * (examples: HTTP codes 429, 502, 503, and 504). Accepts comma separated list of HTTP response codes.
     *
     * @since 1.9.16
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.String}
     * @configurationDefaultValue {@link #DEFAULT_HTTP_RETRY_HANDLER_SERVICE_UNAVAILABLE}
     * @configurationRepoIdSuffix Yes
     */
    public static final String HTTP_RETRY_HANDLER_SERVICE_UNAVAILABLE =
            PREFIX_TRANSPORT_HTTP + "retryHandler.serviceUnavailable";

    /**
     * The default HTTP codes of remote server responses that should be handled as "service unavailable" or "too many requests".
     * Default value: "429,502,503,504".
     *
     * @since 1.9.16
     */
    public static final String DEFAULT_HTTP_RETRY_HANDLER_SERVICE_UNAVAILABLE = "429,502,503,504";

    /**
     * The request signer the HTTP transports apply to every request of a repository. Supported values are
     * {@link #HTTP_REQUEST_SIGNER_NONE} (the default) and {@link #HTTP_REQUEST_SIGNER_AWS_SIGV4}, which signs each
     * request with AWS Signature Version 4, so that a plain {@code https://host/bucket/prefix/} repository URL can
     * address S3 and S3-compatible object stores through the regular HTTP transports. With a signer active the
     * repository's username and password are not sent as HTTP authentication: for AWS SigV4 they are the access
     * key and the secret key, and when the repository has no authentication the {@code AWS_ACCESS_KEY_ID},
     * {@code AWS_SECRET_ACCESS_KEY} and {@code AWS_SESSION_TOKEN} environment variables are used instead.
     * <p>
     * The signature is computed last and covers the {@code Host} header, the headers the signer sets
     * ({@code x-amz-date}, {@code x-amz-content-sha256}, {@code x-amz-security-token}), the token headers
     * and the configured headers whose name starts with {@code x-amz-} or is {@code Content-MD5}; other configured
     * headers are sent but not signed. A token header or a configured header the signer sets itself, such as {@code Authorization},
     * {@code x-amz-date} or {@code x-amz-content-sha256}, is refused when the transport is created. The signature
     * and the token headers are sent only to the repository origin, never to the target of a redirect to another
     * host, and each hop to the repository origin is signed again.
     *
     * @since 2.0.28
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.String}
     * @configurationDefaultValue {@link #DEFAULT_HTTP_REQUEST_SIGNER}
     * @configurationRepoIdSuffix Yes
     */
    public static final String HTTP_REQUEST_SIGNER = PREFIX_TRANSPORT_HTTP + "requestSigner";

    /**
     * The {@link #HTTP_REQUEST_SIGNER} value that signs nothing.
     *
     * @since 2.0.28
     */
    public static final String HTTP_REQUEST_SIGNER_NONE = "none";

    /**
     * The {@link #HTTP_REQUEST_SIGNER} value for AWS Signature Version 4.
     *
     * @since 2.0.28
     */
    public static final String HTTP_REQUEST_SIGNER_AWS_SIGV4 = "aws-sigv4";

    /**
     * The default value to use if {@link #HTTP_REQUEST_SIGNER} isn't set ({@value #HTTP_REQUEST_SIGNER_NONE}).
     *
     * @since 2.0.28
     */
    public static final String DEFAULT_HTTP_REQUEST_SIGNER = HTTP_REQUEST_SIGNER_NONE;

    /**
     * The AWS region requests are signed for when {@link #HTTP_REQUEST_SIGNER} is
     * {@link #HTTP_REQUEST_SIGNER_AWS_SIGV4}. S3-compatible stores accept any value, but the signature needs one.
     * When unset, the {@code AWS_REGION} and {@code AWS_DEFAULT_REGION} environment variables are consulted in that
     * order, and {@link #DEFAULT_HTTP_AWS_REGION} is used if both are unset.
     *
     * @since 2.0.28
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.String}
     * @configurationDefaultValue {@link #DEFAULT_HTTP_AWS_REGION}
     * @configurationRepoIdSuffix Yes
     */
    public static final String HTTP_AWS_REGION = PREFIX_TRANSPORT_HTTP + "aws.region";

    /**
     * The default value to use if {@link #HTTP_AWS_REGION} isn't set and the environment names no region.
     *
     * @since 2.0.28
     */
    public static final String DEFAULT_HTTP_AWS_REGION = "us-east-1";

    /**
     * The AWS service name requests are signed for when {@link #HTTP_REQUEST_SIGNER} is
     * {@link #HTTP_REQUEST_SIGNER_AWS_SIGV4}.
     *
     * @since 2.0.28
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.String}
     * @configurationDefaultValue {@link #DEFAULT_HTTP_AWS_SERVICE}
     * @configurationRepoIdSuffix Yes
     */
    public static final String HTTP_AWS_SERVICE = PREFIX_TRANSPORT_HTTP + "aws.service";

    /**
     * The default value to use if {@link #HTTP_AWS_SERVICE} isn't set.
     *
     * @since 2.0.28
     */
    public static final String DEFAULT_HTTP_AWS_SERVICE = "s3";

    /**
     * Should HTTP client use preemptive-authentication for all HTTP verbs (works only w/ BASIC). By default, is
     * disabled, as it is considered less secure.
     *
     * @since 1.9.6
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.Boolean}
     * @configurationDefaultValue {@link #DEFAULT_HTTP_PREEMPTIVE_AUTH}
     * @configurationRepoIdSuffix Yes
     */
    public static final String HTTP_PREEMPTIVE_AUTH = PREFIX_TRANSPORT_HTTP + "preemptiveAuth";

    /**
     * The default value to use if {@link #HTTP_PREEMPTIVE_AUTH} isn't set (false).
     *
     * @since 1.9.6
     */
    public static final boolean DEFAULT_HTTP_PREEMPTIVE_AUTH = false;

    /**
     * Should HTTP client reuse connections (in other words, pool connections) or not?
     *
     * @since 1.9.8
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.Boolean}
     * @configurationDefaultValue {@link #DEFAULT_HTTP_REUSE_CONNECTIONS}
     * @configurationRepoIdSuffix Yes
     */
    public static final String HTTP_REUSE_CONNECTIONS = PREFIX_TRANSPORT_HTTP + "reuseConnections";

    /**
     * The default value to use if {@link #HTTP_REUSE_CONNECTIONS} isn't set (true).
     *
     * @since 1.9.8
     */
    public static final boolean DEFAULT_HTTP_REUSE_CONNECTIONS = true;

    /**
     * Total time to live in seconds for an HTTP connection, after that time, the connection will be dropped
     * (no matter for how long it was idle).
     *
     * @since 1.9.8
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.Integer}
     * @configurationDefaultValue {@link #DEFAULT_HTTP_CONNECTION_MAX_TTL}
     * @configurationRepoIdSuffix Yes
     */
    public static final String HTTP_CONNECTION_MAX_TTL = PREFIX_TRANSPORT_HTTP + "connectionMaxTtl";

    /**
     * The default value to use if {@link #HTTP_CONNECTION_MAX_TTL} isn't set (300 seconds).
     *
     * @since 1.9.8
     */
    public static final int DEFAULT_HTTP_CONNECTION_MAX_TTL = 300;

    /**
     * The maximum concurrent connections per route HTTP client is allowed to use.
     *
     * @since 1.9.8
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.Integer}
     * @configurationDefaultValue {@link #DEFAULT_HTTP_MAX_CONNECTIONS_PER_ROUTE}
     * @configurationRepoIdSuffix Yes
     */
    public static final String HTTP_MAX_CONNECTIONS_PER_ROUTE = PREFIX_TRANSPORT_HTTP + "maxConnectionsPerRoute";

    /**
     * The default value to use if {@link #HTTP_MAX_CONNECTIONS_PER_ROUTE} isn't set (50 connections).
     *
     * @since 1.9.8
     */
    public static final int DEFAULT_HTTP_MAX_CONNECTIONS_PER_ROUTE = 50;

    /**
     * The local address (interface) to use with HTTP transport. Not all transport supports this option.
     *
     * @since 2.0.0
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.String}
     * @configurationRepoIdSuffix Yes
     */
    public static final String HTTP_LOCAL_ADDRESS = PREFIX_TRANSPORT_HTTP + "localAddress";

    /**
     * Boolean flag should the HTTP transport support WebDAV remote. Not all transport support this option.
     *
     * @since 2.0.0 (moved out from maven-resolver-transport-http).
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.Boolean}
     * @configurationDefaultValue {@link #DEFAULT_HTTP_SUPPORT_WEBDAV}
     * @configurationRepoIdSuffix Yes
     */
    public static final String HTTP_SUPPORT_WEBDAV = PREFIX_TRANSPORT_HTTP + "supportWebDav";

    /**
     * Default value to use if {@link #HTTP_SUPPORT_WEBDAV} is not set: {@code false}.
     *
     * @since 2.0.0
     */
    public static final boolean DEFAULT_HTTP_SUPPORT_WEBDAV = false;

    /**
     * Boolean flag should the HTTP transport use preemptive-auth for PUT requests. Not all transport support this
     * option.
     *
     * @since 2.0.0 (moved out from maven-resolver-transport-http).
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.Boolean}
     * @configurationDefaultValue {@link #DEFAULT_HTTP_PREEMPTIVE_PUT_AUTH}
     * @configurationRepoIdSuffix Yes
     */
    public static final String HTTP_PREEMPTIVE_PUT_AUTH = PREFIX_TRANSPORT_HTTP + "preemptivePutAuth";

    /**
     * Default value if {@link #HTTP_PREEMPTIVE_PUT_AUTH} is not set: {@code true}.
     *
     * @since 2.0.0
     */
    public static final boolean DEFAULT_HTTP_PREEMPTIVE_PUT_AUTH = true;

    /**
     * Boolean flag should the HTTP transport use expect-continue handshake for PUT requests. Not all transport support
     * this option. This option may be needed for some broken HTTP servers. Default value corresponds to given
     * transport default one (resolver does not override those), but if configuration IS given, it will replace
     * given transport own default value.
     *
     * @since 1.9.17
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.Boolean}
     * @configurationRepoIdSuffix Yes
     */
    public static final String HTTP_EXPECT_CONTINUE = PREFIX_TRANSPORT_HTTP + "expectContinue";

    /**
     * The mode that sets HTTPS transport "security mode": to ignore any SSL errors (certificate validity checks,
     * hostname verification). The default value is {@link #HTTPS_SECURITY_MODE_DEFAULT}.
     *
     * @see #HTTPS_SECURITY_MODE_DEFAULT
     * @see #HTTPS_SECURITY_MODE_INSECURE
     * @since 1.9.6
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.String}
     * @configurationDefaultValue {@link #HTTPS_SECURITY_MODE_DEFAULT}
     * @configurationRepoIdSuffix Yes
     */
    public static final String HTTPS_SECURITY_MODE = PREFIX_TRANSPORT_HTTPS + "securityMode";

    /**
     * The default HTTPS security mode.
     *
     * @since 1.9.6
     */
    public static final String HTTPS_SECURITY_MODE_DEFAULT = "default";

    /**
     * The insecure HTTPS security mode (certificate validation, hostname verification are all ignored).
     *
     * @since 1.9.6
     */
    public static final String HTTPS_SECURITY_MODE_INSECURE = "insecure";

    /**
     * HTTP protocol version to use for the HTTP transport.
     *
     * @since 2.0.21
     */
    public enum HttpVersion {
        /**
         * The default HTTP version supported by the respective transporter (the most recent stable one, usually HTTP/2)
         */
        DEFAULT,
        /** HTTP/1.1. */
        HTTP_1_1,
        /** HTTP/2. */
        HTTP_2,
        /** HTTP/3. */
        HTTP_3,
        /**
         * The maximum HTTP version supported by the respective transporter (may be unstable).
         */
        MAXIMUM;
    }

    /**
     * The maximum and preferred HTTP version. Some transporters transparently fall back to lower versions if remote server does not
     * support the requested version, while other may just simply fail the request.
     * Value must be a {@link HttpVersion} enum value or its String representation.
     *
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link ConfigurationProperties.HttpVersion}
     * @configurationDefaultValue {@link #DEFAULT_HTTP_VERSION}
     * @configurationRepoIdSuffix Yes
     * @since 2.0.21
     */
    public static final String HTTP_VERSION = PREFIX_TRANSPORT_HTTP + "version";

    /**
     * Default value if {@link #HTTP_VERSION} is not set.
     *
     * @since 2.0.21
     */
    public static final HttpVersion DEFAULT_HTTP_VERSION = HttpVersion.DEFAULT;

    /**
     * A flag indicating which visitor should be used to "flatten" the dependency graph into list. In Maven 4
     * the default is new "levelOrder", while Maven 3 used "preOrder". This property accepts values
     * "preOrder", "postOrder" and "levelOrder".
     *
     * @see #REPOSITORY_SYSTEM_DEPENDENCY_VISITOR_PREORDER
     * @see #REPOSITORY_SYSTEM_DEPENDENCY_VISITOR_POSTORDER
     * @see #REPOSITORY_SYSTEM_DEPENDENCY_VISITOR_LEVELORDER
     * @since 2.0.0
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.String}
     * @configurationDefaultValue {@link #DEFAULT_REPOSITORY_SYSTEM_DEPENDENCY_VISITOR}
     * @configurationRepoIdSuffix No
     */
    public static final String REPOSITORY_SYSTEM_DEPENDENCY_VISITOR = PREFIX_SYSTEM + "dependencyVisitor";

    /**
     * The visitor strategy "preOrder".
     *
     * @since 2.0.0
     */
    public static final String REPOSITORY_SYSTEM_DEPENDENCY_VISITOR_PREORDER = "preOrder";

    /**
     * The visitor strategy "postOrder". This was the only one supported in Resolver 1.x and is hence the
     * default as well.
     *
     * @since 2.0.0
     */
    public static final String REPOSITORY_SYSTEM_DEPENDENCY_VISITOR_POSTORDER = "postOrder";

    /**
     * The visitor strategy "levelOrder".
     *
     * @since 2.0.0
     */
    public static final String REPOSITORY_SYSTEM_DEPENDENCY_VISITOR_LEVELORDER = "levelOrder";

    /**
     * The default visitor strategy.
     *
     * @since 2.0.12
     */
    public static final String DEFAULT_REPOSITORY_SYSTEM_DEPENDENCY_VISITOR =
            REPOSITORY_SYSTEM_DEPENDENCY_VISITOR_LEVELORDER;

    /**
     * <b>Experimental:</b> Configuration for system-wide "repository key" function.
     * Accepted and recommended values: "nid" (default), "nid_hurl" and "ngurk", while "simple" is Maven 3 legacy,
     * technically equivalent to "nid". For complete description see enum
     * {@code org.eclipse.aether.util.repository.RepositoryIdHelper.RepositoryKeyType} in utils. <em>Warning:</em>
     * repository key function affects Resolver fundamentally and may have unexpected results! Only change this
     * if you know what you are doing!
     *
     * @since 2.0.14
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.String}
     * @configurationDefaultValue {@link #DEFAULT_REPOSITORY_SYSTEM_REPOSITORY_KEY_FUNCTION}
     */
    public static final String REPOSITORY_SYSTEM_REPOSITORY_KEY_FUNCTION = PREFIX_SYSTEM + "repositoryKeyFunction";

    /**
     * Default value if {@link #REPOSITORY_SYSTEM_REPOSITORY_KEY_FUNCTION} is not set.
     *
     * @since 2.0.14
     */
    public static final String DEFAULT_REPOSITORY_SYSTEM_REPOSITORY_KEY_FUNCTION = "nid";

    /**
     * Repository key function used for the provenance tracking entries that this local repository manager
     * writes and reads. With an ID-only key, a repository declared in an untrusted (for example, transitively
     * resolved) POM under the same ID as a trusted repository would be tracked as the same origin, potentially
     * poisoning a shared local repository. The default is therefore the URL-qualified {@code "nid_hurl"}
     * function.
     * <p>
     * This function is scoped to tracking entries, path composition, and split local repository prefixes.
     * Repository identity used for aggregation and mirror merging continues to follow the system-wide key
     * function ({@link #REPOSITORY_SYSTEM_REPOSITORY_KEY_FUNCTION}), whose default is unchanged.
     * If the system-wide function is explicitly configured, tracking follows it (setting it to {@code "nid"}
     * restores the legacy ID-only behaviour); this property, when set, overrides both.
     * <p>
     * Tracking entries written under a different function than the active one never match a lookup and never
     * enable the untracked-file fallback: affected artifacts are treated as locally unavailable and
     * re-fetched (with checksum validation) once.
     *
     * @since 2.0.23
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.String}
     * @configurationDefaultValue {@link #DEFAULT_REPOSITORY_TRACKING_REPOSITORY_KEY_FUNCTION}
     */
    public static final String REPOSITORY_TRACKING_REPOSITORY_KEY_FUNCTION =
            PREFIX_SYSTEM + "trackingRepositoryKeyFunction";

    /**
     * Default value if {@link #REPOSITORY_TRACKING_REPOSITORY_KEY_FUNCTION} is not set.
     *
     * @since 2.0.23
     */
    public static final String DEFAULT_REPOSITORY_TRACKING_REPOSITORY_KEY_FUNCTION = "nid_hurl";

    /**
     * A flag indicating whether version scheme cache statistics should be printed on JVM shutdown.
     * This is useful for analyzing cache performance and effectiveness in development and testing scenarios.
     *
     * @since 2.0.10
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.Boolean}
     * @configurationDefaultValue {@link #DEFAULT_VERSION_SCHEME_CACHE_DEBUG}
     * @configurationRepoIdSuffix No
     */
    public static final String VERSION_SCHEME_CACHE_DEBUG = PREFIX_UTIL + "versionScheme.cacheDebug";

    /**
     * The default value for version scheme cache debug if {@link #VERSION_SCHEME_CACHE_DEBUG} isn't set.
     *
     * @since 2.0.10
     */
    public static final boolean DEFAULT_VERSION_SCHEME_CACHE_DEBUG = false;

    /**
     * Boolean flag should the HTTP transport send HTTP <pre>Accept</pre> header to signal that it supports RFC 9457
     * error messages. Some servers have issues with handling the HTTP Accept headers. Known servers not supporting it
     * is for example Staging REST endpoint of Sonatype Nexus 2.
     * This configuration is only about sending (or not sending) HTTP header with content of
     * <pre>Accept: application/problem+json</pre> that may be required by some servers to trigger error reporting
     * using RFC 9457.
     *
     * @since 2.0.19
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.Boolean}
     * @configurationDefaultValue {@link #DEFAULT_HTTP_SEND_RFC9457_ACCEPT}
     * @configurationRepoIdSuffix Yes
     */
    public static final String HTTP_SEND_RFC9457_ACCEPT = PREFIX_TRANSPORT_HTTP + "sendRfc9457Accept";

    /**
     * Default value to use if {@link #HTTP_SEND_RFC9457_ACCEPT} is not set: {@code true}.
     *
     * @since 2.0.19
     */
    public static final boolean DEFAULT_HTTP_SEND_RFC9457_ACCEPT = true;

    /**
     * A flag indicating whether artifact installation should use hard links instead of copying files. When enabled,
     * the installer creates a hard link from the source artifact (build output) to its destination in the local
     * repository, avoiding a full file copy and saving disk I/O and space for large JARs.
     * <p>
     * Hard links require that the source and target paths reside on the <strong>same filesystem volume</strong>.
     * When they do not (e.g. {@code ~/.m2} is on a separate mount, or a custom in-memory filesystem such as
     * Jimfs is used for testing), the JVM throws {@link java.lang.UnsupportedOperationException},
     * {@link IllegalArgumentException} (provider mismatch), or {@link java.io.IOException} (cross-device),
     * and the installer automatically falls back to a regular file copy, so the build is never broken.
     * <p>
     * <strong>Note:</strong> hard links share an inode. Any tool that overwrites the build output file
     * <em>in-place</em> (rather than via an atomic rename) would silently corrupt the cached artifact.
     * Standard Maven build tooling always replaces output via rename, so this is generally safe. Set this
     * property to {@code false} if your environment performs in-place writes to build output files.
     *
     * @since 2.0.25
     * @configurationSource {@link RepositorySystemSession#getConfigProperties()}
     * @configurationType {@link java.lang.Boolean}
     * @configurationDefaultValue {@link #DEFAULT_INSTALLER_HARD_LINK}
     * @configurationRepoIdSuffix No
     */
    public static final String INSTALLER_HARD_LINK = PREFIX_INSTALLER + "hardLink";

    /**
     * The default value for {@link #INSTALLER_HARD_LINK}: {@code true}.
     *
     * @since 2.0.25
     */
    public static final boolean DEFAULT_INSTALLER_HARD_LINK = true;

    private ConfigurationProperties() {
        // hide constructor
    }
}
