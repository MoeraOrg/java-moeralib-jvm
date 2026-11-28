package org.moera.lib.http;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.Proxy;
import java.net.UnknownHostException;
import java.util.Collection;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import okhttp3.Dns;
import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;

/**
 * HTTP transport implementation backed by the OkHttp client.
 * <p>
 * The returned response keeps the underlying OkHttp response open until
 * {@link Response#close()} is called.
 */
public class OkHttpTransport implements HttpTransport {

    private static final int MAX_REDIRECTS = 10;
    private static final Pattern NUMERIC_HOST = Pattern.compile("[0-9.]+");

    private final OkHttpClient client;

    /** Creates a transport that connects only to public addresses. */
    public OkHttpTransport() {
        this(false);
    }

    /**
     * Creates a transport for Moera node requests.
     * @param debug allow local network addresses for development nodes
     */
    public OkHttpTransport(boolean debug) {
        var builder = new OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .socketFactory(new DirectSocketFactory(debug))
            .addNetworkInterceptor(OkHttpTransport::checkRedirect);
        if (!debug) {
            builder.dns(new PublicAddressDns(Dns.SYSTEM));
        }
        client = builder.build();
    }

    private static HttpUrl checkUrl(HttpUrl url) throws RejectedHttpTargetException {
        if (url == null || !url.username().isEmpty() || !url.password().isEmpty()) {
            throw new RejectedHttpTargetException("Expected an HTTP(S) URL without credentials");
        }
        if (NUMERIC_HOST.matcher(url.host()).matches() && !validIpv4Literal(url.host())) {
            throw new RejectedHttpTargetException("Invalid IPv4 literal");
        }
        return url;
    }

    // Java 17 accepts one to four decimal components. The last occupies all remaining octets.
    private static boolean validIpv4Literal(String host) {
        String[] parts = host.split("\\.", -1);
        if (host.length() > 15 || parts.length > 4) {
            return false;
        }
        for (int i = 0; i < parts.length; i++) {
            long max = i == parts.length - 1 ? 0xffffffffL >>> (Byte.SIZE * i) : 255;
            if (parts[i].isEmpty() || Long.parseLong(parts[i]) > max) {
                return false;
            }
        }
        return true;
    }

    private static okhttp3.Response checkRedirect(Interceptor.Chain chain) throws IOException {
        Request original = chain.call().request();
        Request request = chain.request();
        HttpUrl url = request.url();
        if (!url.scheme().equals(original.url().scheme()) || !url.host().equals(original.url().host())
            || url.port() != original.url().port()) {
            request = request.newBuilder().removeHeader("Authorization").removeHeader("Cookie")
                .removeHeader("Proxy-Authorization").build();
        }
        var response = chain.proceed(request);
        String location = response.isRedirect() ? response.header("Location") : null;
        HttpUrl target = location != null ? url.resolve(location) : null;
        if (target != null) {
            try {
                if (original.tag(AtomicInteger.class).incrementAndGet() > MAX_REDIRECTS) {
                    throw new RejectedHttpTargetException("Too many HTTP redirects");
                }
                checkUrl(target);
            } catch (RejectedHttpTargetException e) {
                response.close();
                throw e;
            }
        }
        return response;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Response call(
        String location,
        String method,
        Collection<Header> headers,
        String body,
        File file,
        String contentType
    ) throws IOException {
        var requestBuilder = new Request.Builder();
        var mediaType = contentType != null ? MediaType.parse(contentType) : null;
        RequestBody requestBody = null;
        if (file != null) {
            requestBody = RequestBody.create(file, mediaType);
        } else if (body != null) {
            requestBody = RequestBody.create(body, mediaType);
        }
        requestBuilder.method(method, requestBody);
        requestBuilder.url(checkUrl(HttpUrl.parse(location)));
        requestBuilder.tag(AtomicInteger.class, new AtomicInteger());
        if (headers != null) {
            headers.forEach(header -> requestBuilder.addHeader(header.name(), header.value()));
        }
        okhttp3.Response response;
        try {
            response = client.newCall(requestBuilder.build()).execute();
        } catch (UnknownHostException e) {
            if (e.getCause() instanceof RejectedHttpTargetException rejection) {
                throw rejection;
            }
            throw e;
        }

        return new Response() {

            @Override
            public void close() {
                response.close();
            }

            @Override
            public int code() {
                return response.code();
            }

            @Override
            public String body() throws IOException {
                return response.body() != null ? response.body().string() : null;
            }

            @Override
            public InputStream bodyStream() {
                return response.body() != null ? response.body().byteStream() : null;
            }

            @Override
            public String contentType() {
                return response.body() != null ? Objects.toString(response.body().contentType(), null) : null;
            }

            @Override
            public long contentLength() {
                return response.body() != null ? response.body().contentLength() : -1;
            }
        };

    }

}
