package com.tailremote.host;

import org.json.JSONObject;
import org.junit.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;

public class HostServerTest implements HostServer.Host {
    private HostServer server;
    private int offers;
    private String deleted;
    private static final String ID = "00000000-0000-0000-0000-000000000001";
    @Before public void open() throws Exception {
        server = new HostServer(InetAddress.getByName("127.0.0.1"), 0, this);
        server.start();
    }
    @After public void close() { server.close(); }

    public InputStream asset(String name) throws IOException {
        if (!name.equals("index.html")) throw new FileNotFoundException();
        return new ByteArrayInputStream("viewer".getBytes(StandardCharsets.UTF_8));
    }
    public JSONObject status() throws Exception { return new JSONObject().put("platform", "android"); }
    public JSONObject offer(JSONObject request) throws Exception {
        offers++;
        return new JSONObject().put("sessionID", ID);
    }
    public void disconnect(String id) { deleted = id; }

    private String request(String method, String path, String extra, String body) throws Exception {
        URI uri = URI.create(server.url());
        try (Socket s = new Socket(uri.getHost(), uri.getPort())) {
            s.setSoTimeout(3000);
            String req = method + " " + path + " HTTP/1.1\r\nHost: " + uri.getAuthority() + "\r\n" + extra
                    + "Content-Type: application/json\r\nContent-Length: " + body.length() + "\r\n\r\n" + body;
            s.getOutputStream().write(req.getBytes(StandardCharsets.US_ASCII));
            return new String(s.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test public void viewerAndAuthenticatedLifecycle() throws Exception {
        assertTrue(request("GET", "/display/screen", "", "").endsWith("viewer"));
        String offer = "{\"displayID\":\"screen\",\"sdp\":\"v=0\"}";
        assertTrue(request("POST", "/api/offer", "", offer).startsWith("HTTP/1.1 401"));
        assertEquals(0, offers);
        String login = request("POST", "/api/auth", "", "{\"token\":\"" + server.code + "\"}");
        assertTrue(login.contains("HttpOnly; SameSite=Strict"));
        String cookie = "Cookie: " + login.split("Set-Cookie: ")[1].split(";")[0] + "\r\n";
        assertTrue(request("GET", "/api/status", cookie, "").contains("\"android\""));
        assertTrue(request("POST", "/api/offer", cookie, offer).contains(ID));
        assertEquals(1, offers);
        assertTrue(request("DELETE", "/api/sessions/" + ID, cookie, "").startsWith("HTTP/1.1 200"));
        assertEquals(ID, deleted);
        server.close();
        open();
        assertTrue(request("GET", "/api/status", cookie, "").startsWith("HTTP/1.1 401"));
    }

    @Test public void rejectsCrossOriginTraversalAndFastRetries() throws Exception {
        assertTrue(request("GET", "/../index.html", "", "").startsWith("HTTP/1.1 404"));
        assertTrue(request("POST", "/api/auth", "Origin: http://other.test\r\n", "{}").startsWith("HTTP/1.1 403"));
        assertTrue(request("POST", "/api/auth", "", "{}").startsWith("HTTP/1.1 401"));
        assertTrue(request("POST", "/api/auth", "", "{}").startsWith("HTTP/1.1 429"));
    }
}
