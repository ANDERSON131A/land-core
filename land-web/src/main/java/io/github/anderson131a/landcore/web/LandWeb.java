package io.github.anderson131a.landcore.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;

/** Loopback-only, in-memory demonstration. Static assets come from the built webapp. */
public final class LandWeb {
    private static final Map<String, String> TYPES = Map.ofEntries(
            Map.entry(".html", "text/html"), Map.entry(".js", "text/javascript"),
            Map.entry(".mjs", "text/javascript"), Map.entry(".css", "text/css"),
            Map.entry(".json", "application/json"), Map.entry(".map", "application/json"),
            Map.entry(".svg", "image/svg+xml"), Map.entry(".png", "image/png"),
            Map.entry(".ico", "image/x-icon"), Map.entry(".woff", "font/woff"),
            Map.entry(".woff2", "font/woff2"), Map.entry(".txt", "text/plain"));
    private final Api api = new Api();

    public static void main(String[] args) throws IOException {
        int port = args.length == 0 ? 8080 : Integer.parseInt(args[0]);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/", new LandWeb()::serve);
        server.start();
        System.out.println("LandCore http://127.0.0.1:" + server.getAddress().getPort() + "/");
    }

    private void serve(HttpExchange exchange) throws IOException {
        try (exchange) {
            var uri = exchange.getRequestURI();
            String path = uri.getPath().equals("/") ? "/index.html" : uri.getPath();
            String method = exchange.getRequestMethod();
            String host = "127.0.0.1:" + exchange.getLocalAddress().getPort();
            var headers = exchange.getRequestHeaders();
            String origin = headers.getFirst("Origin");
            if (!host.equals(headers.getFirst("Host")) || origin != null && !origin.equals("http://" + host)) {
                exchange.sendResponseHeaders(403, -1);
                return;
            }
            if (path.startsWith("/api/")) {
                byte[] bytes = exchange.getRequestBody().readNBytes(8193);
                if (bytes.length > 8192) {
                    exchange.sendResponseHeaders(413, -1);
                    return;
                }
                Api.Response response;
                try {
                    response = api.route(method, uri.toString(), new String(bytes, StandardCharsets.UTF_8));
                } catch (RuntimeException e) {
                    e.printStackTrace();
                    response = Api.error(500, "TEMPORARY_FAILURE");
                }
                send(exchange, response.status(), "application/json",
                        response.body().toString().getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (!method.equals("GET")) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            // Static assets resolve inside /webapp only. Whitelisted extensions and a
            // traversal guard replace the old fixed file list, so a rebuilt client
            // (Vite output with hashed names) needs no server change.
            int dot = path.lastIndexOf('.');
            String type = dot < 0 ? null : TYPES.get(path.substring(dot).toLowerCase(Locale.ROOT));
            if (type == null || path.contains("..") || path.contains("\\") || path.contains("%")) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            try (var stream = LandWeb.class.getResourceAsStream("/webapp" + path)) {
                if (stream == null) {
                    exchange.sendResponseHeaders(404, -1);
                    return;
                }
                send(exchange, 200, type, stream.readAllBytes());
            }
        }
    }

    private static void send(HttpExchange exchange, int status, String type, byte[] body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type + "; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
    }
}
