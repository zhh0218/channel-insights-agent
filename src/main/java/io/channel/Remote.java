package io.channel;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.TimeUnit;

final class Remote {
    private Remote() {}
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    static String endpoint(String root, String suffix) {
        URI uri = URI.create(root);
        if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !("https".equals(uri.getScheme()) || ("http".equals(uri.getScheme())
                && Set.of("127.0.0.1", "localhost", "[::1]", "host.docker.internal").contains(uri.getHost())))) {
            throw new IllegalArgumentException("Use HTTPS or a local endpoint");
        }
        return root.replaceAll("/+$", "") + suffix;
    }

    static String body(HttpRequest request) throws IOException, InterruptedException {
        var response = CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200 || response.body().length() > 2_000_000) {
            throw new IOException("Provider returned an unusable response");
        }
        return response.body();
    }

    static long elapsed(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }
}
