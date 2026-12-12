# Transporter Known Issues
<!--
Licensed to the Apache Software Foundation (ASF) under one
or more contributor license agreements.  See the NOTICE file
distributed with this work for additional information
regarding copyright ownership.  The ASF licenses this file
to you under the Apache License, Version 2.0 (the
"License"); you may not use this file except in compliance
with the License.  You may obtain a copy of the License at

    https://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing,
software distributed under the License is distributed on an
"AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
KIND, either express or implied.  See the License for the
specific language governing permissions and limitations
under the License.
-->

This page lists known issues related to various transporters.

## The `jdk` (Java HttpClient) Transporter

Given this transporter uses the Java HttpClient (available since Java 11), it is in the user's best interest
to use latest patch version of Java, as HttpClient is getting bugfixes regularly.

### Known issues:

* `aether.transport.http.requestTimeout` also bounds the time from sending a request until its response headers
  arrive. For uploads this includes sending the request body, so an upload taking longer than the timeout (30 minutes
  by default) fails, even if it is progressing.
* No TLS Proxy support, see [here](https://dev.to/kdrakon/httpclient-can-t-connect-to-a-tls-proxy-118a)
* No SOCKS proxy support, see [JDK-8214516](https://bugs.openjdk.org/browse/JDK-8214516)
* In case of Proxy TLS tunneling, to enable Proxy Basic authentication, one must use `jdk.http.auth.tunneling.disabledSchemes` 
  Java System Property, see [here](https://docs.oracle.com/en/java/javase/21/core/java-networking.html#GUID-801380C1-4300-4ED8-A390-3C39135267CD). Java versions since 8u111 have this property set to value "Basic" making HTTP 
  Basic authentication disabled, see [here](https://www.oracle.com/java/technologies/javase/8u111-relnotes.html). To 
  enable HTTP Basic authentication for Proxy TLS tunneling, one must set `jdk.http.auth.tunneling.disabledSchemes` to 
  empty string, e.g. by adding `-Djdk.http.auth.tunneling.disabledSchemes=""` JVM argument.
* Preemptive basic authentication is only supported on Java 16 and below and on Java 24 and above, see [JDK-8326949](https://bugs.openjdk.org/browse/JDK-8326949).
* `aether.transport.http.credentialEncoding` is only applied to preemptive basic authentication. When the server asks
  for credentials, the Java HttpClient encodes them itself: in UTF-8 if the server challenge asks for it (`charset="UTF-8"`),
  in ISO-8859-1 otherwise.
* HTTP/2 GOAWAY frames incorrectly handled in Java < 17.0.17, Java 18 till Java < 21.0.8 and Java 22 till Java < 24, see [JDK-8335181](https://bugs.openjdk.org/browse/JDK-8335181).
* HTTP/2 GOAWAY does not lead to proper connection shutdown, see [JDK-8385131](https://bugs.openjdk.org/browse/JDK-8385131).
* HTTP/3 is only supported with [Java 26 and above](https://inside.java/2025/10/22/http3-support/).

Maven 4 uses this transport by default for HTTP(S) protocol.

## The `apache` (Apache HttpClient) Transporter

Transporter based on Apache HttpClient 4.

To use this transporter in Maven 4, you need to specify `-Dmaven.resolver.transport=apache` user property.

### Known issues:

* Does neither support HTTP/2 nor HTTP/3

## The `jetty` (Jetty HttpClient) Transporter

Transporter based on Jetty HttpClient. It requires Java 17 or above.

In Maven 4 this transport is not available by default (is not bundled). To use it, 
you need to add `org.apache.maven.resolver.transport:transport-http-jetty` artifact with its runtime dependencies to
`/lib` directory of Maven. Once added to core classpath, it will take over the role of default transport.

### Known issues:

* Leveraging HTTP/3 with Jetty suffers from [poor performance due to usage of the native Quiche Rust library](https://github.com/jetty/jetty.project/discussions/13469#discussioncomment-14125855).
  This situation is probably improving with Jetty 13 (which is supposed to be shipping with a native Java QUIC implementation).
* When HTTP/3 is configured there is [no fallback to lower versions](https://github.com/jetty/jetty.project/issues/15423).
  The request will just time out.

## The `url` (Consumer Only) Transporter

Special Transport with limited HTTP capabilities. The main use case of this transport is outside of
Maven, in apps that are Java 8+ and integrate Resolver only for **consumption purposes**.
Before this transport, the only option was to either bump Java level to 11 and use JDK transport, or to use
the heavyweight Apache HttpClient transport, which is not always desirable.

Supported features:
* Implemented using `java.net.HttpURLConnection` class
* HTTP 1.1 support, only for GET and HEAD methods
* HTTP redirects (max 5)
* HTTP gzip and deflate compression support
* HTTP Basic authentication (w/ preemptive support)
* HTTP proxy support (w/ Basic proxy authentication)
* HTTP auth caching (lowers "known to be needed" HTTP round-trips)
* Smart checksums (extracts checksums from response headers, potentially halves the HTTP round-trips)
* Timeout for connection and request

This transport is not a fully functional transport, and should be handled as such. It is quite usable in
artifact consumption scenarios, but it is not suitable for artifact deployment.

### Known issues:

* Does neither support HTTP/2 nor HTTP/3
* Supports only GET/HEAD, usable only for artifact consumption
* Is and will never be present in Maven; is meant for applications integrating Resolver
* Does not support configurable retries.
