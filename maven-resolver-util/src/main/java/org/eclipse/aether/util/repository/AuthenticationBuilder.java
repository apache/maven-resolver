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
package org.eclipse.aether.util.repository;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.SSLContext;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.eclipse.aether.repository.Authentication;
import org.eclipse.aether.repository.AuthenticationContext;

import static java.util.Objects.requireNonNull;

/**
 * A utility class to build authentication info for repositories and proxies.
 */
public final class AuthenticationBuilder {

    private static final String AUTHORIZATION = "Authorization";

    private static final String BEARER = "Bearer ";

    private final List<Authentication> authentications;

    private final List<String> tokenHeaders;

    /**
     * Creates a new authentication builder.
     */
    public AuthenticationBuilder() {
        authentications = new ArrayList<>();
        tokenHeaders = new ArrayList<>();
    }

    /**
     * Builds a new authentication object from the current data of this builder. The state of the builder itself remains
     * unchanged.
     *
     * @return the authentication or {@code null} if no authentication data was supplied to the builder
     */
    public Authentication build() {
        List<Authentication> authentications = this.authentications;
        if (!tokenHeaders.isEmpty()) {
            authentications = new ArrayList<>(authentications);
            authentications.add(new TokenHeadersAuthentication(tokenHeaders));
        }
        if (authentications.isEmpty()) {
            return null;
        }
        if (authentications.size() == 1) {
            return authentications.get(0);
        }
        return new ChainedAuthentication(authentications);
    }

    /**
     * Adds username data to the authentication.
     *
     * @param username the username, may be {@code null}
     * @return this builder for chaining, never {@code null}
     */
    public AuthenticationBuilder addUsername(String username) {
        return addString(AuthenticationContext.USERNAME, username);
    }

    /**
     * Adds password data to the authentication.
     *
     * @param password the password, may be {@code null}
     * @return this builder for chaining, never {@code null}
     */
    public AuthenticationBuilder addPassword(String password) {
        return addSecret(AuthenticationContext.PASSWORD, password);
    }

    /**
     * Adds password data to the authentication. The resulting authentication object uses an encrypted copy of the
     * supplied character data and callers are advised to clear the input array soon after this method returns.
     *
     * @param password the password, may be {@code null}
     * @return this builder for chaining, never {@code null}
     */
    public AuthenticationBuilder addPassword(char[] password) {
        return addSecret(AuthenticationContext.PASSWORD, password);
    }

    /**
     * Adds an HTTP token header to the authentication: the HTTP transports send header {@code header} with value
     * {@code value} on every request to the repository origin. May be invoked multiple times, with different headers,
     * to send multiple token headers. Token headers of authentications built separately and combined (for example via
     * {@link #addCustom(Authentication)}) are all sent; for the same header name, the token added last wins, as with
     * any other authentication data, while the same header in another letter case is rejected by the transports.
     *
     * @param header the name of the HTTP header, for example {@code Private-Token}, must not be {@code null} if value
     *               is given
     * @param value the full header value (the token), may be {@code null}
     * @return this builder for chaining, never {@code null}
     * @throws IllegalArgumentException if a token was already added for this header (case insensitive)
     * @see AuthenticationContext#HTTP_TOKEN_HEADERS
     * @see AuthenticationContext#HTTP_TOKEN_VALUE_PREFIX
     * @since 2.0.27
     */
    public AuthenticationBuilder addTokenHeader(String header, String value) {
        if (value != null) {
            addSecret(tokenValueKey(header), value);
        }
        return this;
    }

    /**
     * Adds an HTTP token header to the authentication. The resulting authentication object uses an encrypted copy of
     * the supplied character data and callers are advised to clear the input array soon after this method returns.
     *
     * @param header the name of the HTTP header, for example {@code Private-Token}, must not be {@code null} if value
     *               is given
     * @param value the full header value (the token), may be {@code null}
     * @return this builder for chaining, never {@code null}
     * @throws IllegalArgumentException if a token was already added for this header (case insensitive)
     * @see #addTokenHeader(String, String)
     * @since 2.0.27
     */
    public AuthenticationBuilder addTokenHeader(String header, char[] value) {
        if (value != null) {
            addSecret(tokenValueKey(header), value);
        }
        return this;
    }

    private String tokenValueKey(String header) {
        requireNonNull(header, "header cannot be null");
        if (tokenHeaders.stream().anyMatch(header::equalsIgnoreCase)) {
            throw new IllegalArgumentException("Token for HTTP header " + header + " already added");
        }
        tokenHeaders.add(header);
        return AuthenticationContext.HTTP_TOKEN_VALUE_PREFIX + header;
    }

    /**
     * Adds bearer token to the authentication, sent as {@code Authorization: Bearer <token>} header. When present,
     * HTTP transports use it instead of username and password.
     *
     * @param token the bearer token, may be {@code null}
     * @return this builder for chaining, never {@code null}
     * @throws IllegalArgumentException if a token was already added for the {@code Authorization} header
     * @see #addTokenHeader(String, String)
     * @since 2.0.27
     */
    public AuthenticationBuilder addBearerToken(String token) {
        return addTokenHeader(AUTHORIZATION, token != null ? BEARER + token : null);
    }

    /**
     * Adds bearer token to the authentication, sent as {@code Authorization: Bearer <token>} header. The resulting
     * authentication object uses an encrypted copy of the supplied character data and callers are advised to clear
     * the input array soon after this method returns.
     *
     * @param token the bearer token, may be {@code null}
     * @return this builder for chaining, never {@code null}
     * @throws IllegalArgumentException if a token was already added for the {@code Authorization} header
     * @see #addBearerToken(String)
     * @since 2.0.27
     */
    public AuthenticationBuilder addBearerToken(char[] token) {
        if (token != null) {
            char[] value = new char[BEARER.length() + token.length];
            BEARER.getChars(0, BEARER.length(), value, 0);
            System.arraycopy(token, 0, value, BEARER.length(), token.length);
            try {
                addTokenHeader(AUTHORIZATION, value);
            } finally {
                Arrays.fill(value, '\0');
            }
        }
        return this;
    }

    /**
     * Adds NTLM data to the authentication.
     *
     * @param workstation the NTLM workstation name, may be {@code null}
     * @param domain the NTLM domain name, may be {@code null}
     * @return this builder for chaining, never {@code null}
     */
    public AuthenticationBuilder addNtlm(String workstation, String domain) {
        addString(AuthenticationContext.NTLM_WORKSTATION, workstation);
        return addString(AuthenticationContext.NTLM_DOMAIN, domain);
    }

    /**
     * Adds private key data to the authentication.
     *
     * @param pathname the (absolute) path to the private key file, may be {@code null}
     * @param passphrase the passphrase protecting the private key, may be {@code null}
     * @return this builder for chaining, never {@code null}
     */
    public AuthenticationBuilder addPrivateKey(String pathname, String passphrase) {
        if (pathname != null) {
            addString(AuthenticationContext.PRIVATE_KEY_PATH, pathname);
            addSecret(AuthenticationContext.PRIVATE_KEY_PASSPHRASE, passphrase);
        }
        return this;
    }

    /**
     * Adds private key data to the authentication. The resulting authentication object uses an encrypted copy of the
     * supplied character data and callers are advised to clear the input array soon after this method returns.
     *
     * @param pathname the (absolute) path to the private key file, may be {@code null}
     * @param passphrase the passphrase protecting the private key, may be {@code null}
     * @return this builder for chaining, never {@code null}
     */
    public AuthenticationBuilder addPrivateKey(String pathname, char[] passphrase) {
        if (pathname != null) {
            addString(AuthenticationContext.PRIVATE_KEY_PATH, pathname);
            addSecret(AuthenticationContext.PRIVATE_KEY_PASSPHRASE, passphrase);
        }
        return this;
    }

    /**
     * Adds a hostname verifier for SSL. <strong>Note:</strong> This method assumes that all possible instances of the
     * verifier's runtime type exhibit the exact same behavior, i.e. the behavior of the verifier depends solely on the
     * runtime type and not on any configuration. For verifiers that do not fit this assumption, use
     * {@link #addCustom(Authentication)} with a suitable implementation instead.
     *
     * @param verifier the hostname verifier, may be {@code null}
     * @return this builder for chaining, never {@code null}
     */
    public AuthenticationBuilder addHostnameVerifier(HostnameVerifier verifier) {
        if (verifier != null) {
            authentications.add(new ComponentAuthentication(AuthenticationContext.SSL_HOSTNAME_VERIFIER, verifier));
        }
        return this;
    }

    /**
     * Adds an SSL context for SSL/TLS connections. <strong>Note:</strong> This method assumes that all possible
     * instances of the SSL context's runtime type exhibit the exact same behavior, i.e. the behavior of the SSL
     * context depends solely on the runtime type and not on any configuration. For SSL contexts that do not fit
     * this assumption, use {@link #addCustom(Authentication)} with a suitable implementation instead.
     *
     * @param sslContext the SSL context, may be {@code null}
     * @return this builder for chaining, never {@code null}
     * @see AuthenticationContext#SSL_CONTEXT
     * @since 2.0.19
     */
    public AuthenticationBuilder addSslContext(SSLContext sslContext) {
        if (sslContext != null) {
            authentications.add(new ComponentAuthentication(AuthenticationContext.SSL_CONTEXT, sslContext));
        }
        return this;
    }

    /**
     * Adds custom string data to the authentication. <em>Note:</em> If the string data is confidential, use
     * {@link #addSecret(String, char[])} instead.
     *
     * @param key the key for the authentication data, must not be {@code null}
     * @param value the value for the authentication data, may be {@code null}
     * @return this builder for chaining, never {@code null}
     */
    public AuthenticationBuilder addString(String key, String value) {
        if (value != null) {
            authentications.add(new StringAuthentication(key, value));
        }
        return this;
    }

    /**
     * Adds sensitive custom string data to the authentication.
     *
     * @param key the key for the authentication data, must not be {@code null}
     * @param value the value for the authentication data, may be {@code null}
     * @return this builder for chaining, never {@code null}
     */
    public AuthenticationBuilder addSecret(String key, String value) {
        if (value != null) {
            authentications.add(new SecretAuthentication(key, value));
        }
        return this;
    }

    /**
     * Adds sensitive custom string data to the authentication. The resulting authentication object uses an encrypted
     * copy of the supplied character data and callers are advised to clear the input array soon after this method
     * returns.
     *
     * @param key the key for the authentication data, must not be {@code null}
     * @param value the value for the authentication data, may be {@code null}
     * @return this builder for chaining, never {@code null}
     */
    public AuthenticationBuilder addSecret(String key, char[] value) {
        if (value != null) {
            authentications.add(new SecretAuthentication(key, value));
        }
        return this;
    }

    /**
     * Adds custom authentication data to the authentication.
     *
     * @param authentication the authentication to add, may be {@code null}
     * @return this builder for chaining, never {@code null}
     */
    public AuthenticationBuilder addCustom(Authentication authentication) {
        if (authentication != null) {
            authentications.add(authentication);
        }
        return this;
    }
}
