package com.tailremote.host;

import org.json.JSONObject;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Direct mode. One selected IPv4 interface, one request per socket, no proxy or file system routes. */
final class HostServer implements AutoCloseable {
    static final int PORT = 7443;
    interface Host {
        InputStream asset(String name) throws IOException;
        JSONObject status() throws Exception;
        JSONObject offer(JSONObject request) throws Exception;
        void disconnect(String id);
    }

    private final Host host;
    private final ServerSocket server;
    private final String authority;
    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(6, 6, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(18));
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private final Map<String, Long> retry = new LinkedHashMap<>();
    private final String cookie = "trhost=" + UUID.randomUUID();
    final String code;

    HostServer(InetAddress address, int port, Host host) throws IOException {
        this.host = host;
        String alphabet = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
        SecureRandom random = new SecureRandom();
        StringBuilder token = new StringBuilder();
        for (int i = 0; i < 8; i++) token.append(alphabet.charAt(random.nextInt(alphabet.length())));
        code = token.toString();
        server = new ServerSocket(port, 16, address);
        authority = address.getHostAddress() + ":" + server.getLocalPort();
    }

    String url() { return "http://" + authority; }

    void start() {
        new Thread(() -> {
            while (!server.isClosed()) {
                try {
                    Socket socket = server.accept();
                    sockets.add(socket);
                    try {
                        pool.execute(() -> handle(socket));
                    } catch (RejectedExecutionException busy) {
                        sockets.remove(socket);
                        socket.close();
                    }
                } catch (IOException e) {
                    if (!server.isClosed()) close();
                }
            }
        }, "Host HTTP").start();
    }

    @Override public void close() {
        try { server.close(); } catch (IOException ignored) {}
        pool.shutdownNow();
        for (Socket socket : sockets) {
            try { socket.close(); } catch (IOException ignored) {}
        }
        sockets.clear();
    }

    private void handle(Socket socket) {
        try (Socket client = socket) {
            client.setSoTimeout(5000);
            BufferedInputStream in = new BufferedInputStream(client.getInputStream());
            OutputStream out = client.getOutputStream();
            try {
                String[] request = line(in).split(" ");
                if (request.length != 3 || !request[2].equals("HTTP/1.1")) throw new IOException();
                Map<String, String> headers = new HashMap<>();
                for (int i = 0; ; i++) {
                    String field = line(in);
                    if (field.isEmpty()) break;
                    int colon = field.indexOf(':');
                    if (colon <= 0 || i >= 64) throw new IOException();
                    String key = field.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                    if (headers.put(key, field.substring(colon + 1).trim()) != null) throw new IOException();
                }
                if (!authority.equals(headers.get("host")) || !url().equals(headers.getOrDefault("origin", url()))
                        || headers.containsKey("transfer-encoding")) {
                    error(out, 403, "Invalid origin");
                    return;
                }
                String path = request[1].split("\\?", 2)[0];
                if (request[0].equals("GET") && !path.startsWith("/api/")) {
                    asset(out, path);
                    return;
                }
                JSONObject body = new JSONObject();
                if ("POST".equals(request[0])) {
                    int length = Integer.parseInt(headers.getOrDefault("content-length", "-1"));
                    if (length < 0 || length > 65536 ||
                            !headers.getOrDefault("content-type", "").split(";")[0].equalsIgnoreCase("application/json")) {
                        error(out, 400, "Expected JSON");
                        return;
                    }
                    byte[] bytes = new byte[length];
                    new DataInputStream(in).readFully(bytes);
                    body = new JSONObject(new String(bytes, UTF_8));
                }
                route(out, client.getInetAddress().getHostAddress(), request[0], path, headers, body);
            } catch (IllegalArgumentException | org.json.JSONException e) {
                error(out, 400, "Invalid request");
            } catch (IOException ignored) {
                // Malformed, disconnected or timed out.
            } catch (Exception e) {
                error(out, 503, "Could not start WebRTC session");
            }
        } catch (IOException ignored) {
        } finally {
            sockets.remove(socket);
        }
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder s = new StringBuilder();
        while (s.length() < 8192) {
            int c = in.read();
            if (c == '\r' && in.read() == '\n') return s.toString();
            if (c < 32 || c > 126) throw new IOException();
            s.append((char)c);
        }
        throw new IOException();
    }

    private synchronized int authenticate(String ip, String token) {
        long now = System.nanoTime();
        if (retry.containsKey(ip) && now < retry.get(ip)) return 429;
        if (code.equalsIgnoreCase(token.trim())) {
            retry.remove(ip);
            return 200;
        }
        if (retry.size() >= 256) retry.remove(retry.keySet().iterator().next());
        retry.put(ip, now + TimeUnit.SECONDS.toNanos(2));
        return 401;
    }

    private void route(OutputStream out, String ip, String method, String path, Map<String,String> headers,
                       JSONObject body) throws Exception {
        if (method.equals("POST") && path.equals("/api/auth")) {
            int result = authenticate(ip, body.optString("token"));
            if (result == 200) reply(out, 200, "application/json", "{}".getBytes(UTF_8),
                    "Set-Cookie: " + cookie + "; Path=/; HttpOnly; SameSite=Strict\r\n");
            else error(out, result, result == 429 ? "Try again in 2 seconds" : "Incorrect passcode");
            return;
        }
        if (!Arrays.asList(headers.getOrDefault("cookie", "").split(";\\s*")).contains(cookie)) {
            error(out, 401, "Authentication required");
            return;
        }
        JSONObject result;
        if (method.equals("GET") && path.equals("/api/status")) {
            result = host.status();
        } else if (method.equals("POST") && path.equals("/api/offer")) {
            if (!"screen".equals(body.optString("displayID")) || !body.optString("sdp").startsWith("v=0"))
                throw new IllegalArgumentException();
            result = host.offer(body);
        } else if (method.equals("DELETE") && path.matches("/api/sessions/[a-f0-9-]{36}")) {
            host.disconnect(path.substring("/api/sessions/".length()));
            result = new JSONObject();
        } else {
            error(out, 404, "Unsupported endpoint");
            return;
        }
        reply(out, 200, "application/json", result.toString().getBytes(UTF_8), "");
    }

    private void asset(OutputStream out, String path) throws IOException {
        if (path.equals("/") || path.equals("/display/screen")) path = "/index.html";
        if (!path.matches("/(?:[a-zA-Z0-9-]+\\.(?:html|js|css|png|svg|webmanifest)|i18n/[a-zA-Z-]+\\.json)")) {
            error(out, 404, "Not found");
            return;
        }
        String mime = switch (path.substring(path.lastIndexOf('.') + 1)) {
            case "html" -> "text/html";
            case "css" -> "text/css";
            case "js" -> "text/javascript";
            case "png" -> "image/png";
            case "svg" -> "image/svg+xml";
            default -> "application/json";
        };
        try (InputStream file = host.asset(path.substring(1))) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = file.read(buf)) != -1) bytes.write(buf, 0, n);
            reply(out, 200, mime, bytes.toByteArray(), "");
        } catch (FileNotFoundException e) {
            error(out, 404, "Not found");
        }
    }

    private static void error(OutputStream out, int status, String message) throws IOException {
        reply(out, status, "application/json", ("{\"error\":" + JSONObject.quote(message) + "}").getBytes(UTF_8), "");
    }

    private static void reply(OutputStream out, int status, String mime, byte[] body, String extra) throws IOException {
        String headers = "HTTP/1.1 " + status + (status == 200 ? " OK" : " Error")
                + "\r\nConnection: close\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff"
                + "\r\nX-Frame-Options: DENY\r\nReferrer-Policy: no-referrer\r\n" + extra
                + "Content-Type: " + mime + "\r\nContent-Length: " + body.length + "\r\n\r\n";
        out.write(headers.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
    }
}
