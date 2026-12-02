# java-moeralib-jvm

JVM-specific bindings for [java-moeralib][1].

The library provides OkHttp implementations for the HTTP and JSON-RPC transport
interfaces in `moeralib`:

- `org.moera.lib.http.OkHttpTransport`
- `org.moera.lib.jsonrpc.OkHttpJsonRpcFetcher`

## Maven

The core library and the JVM bindings are versioned independently. Add both
dependencies explicitly and select compatible versions:

```xml
<dependency>
    <groupId>org.moera</groupId>
    <artifactId>moeralib</artifactId>
    <version>0.19.5-SNAPSHOT</version>
</dependency>

<dependency>
    <groupId>org.moera</groupId>
    <artifactId>moeralib-jvm</artifactId>
    <version>0.19.2-SNAPSHOT</version>
</dependency>
```

## Usage

```java
var node = new MoeraNode(new OkHttpTransport(), nodeUrl);
var naming = new MoeraNaming(new OkHttpJsonRpcFetcher(namingUrl));
```

`OkHttpTransport()` connects directly to public node addresses. For a development
node on a local address, use `new OkHttpTransport(true)`. Both modes support the
same HTTP methods and follow up to ten redirects per request.

Read the [java-moeralib documentation][2] on the Moera website.

[1]: https://github.com/MoeraOrg/java-moeralib
[2]: https://moera.org/development/java-moeralib/
