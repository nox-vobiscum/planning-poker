package com.example.planningpoker.persistence;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** The REST API plus the WebSocket join gate against the real application (feature on, in-memory store). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "features.persistentRooms.enabled=true",
        "app.storage.mode=memory",
        "app.security.password.pepper=integration-test-pepper",
        "app.security.password.bcrypt-cost=4",
        "app.persistence.debounce-ms=100"})
class PersistentRoomsIntegrationTest {

    private static final String PIN = "482915";
    private final JsonMapper json = new JsonMapper();
    private final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    private record Reply(int status, JsonNode body, String raw) {}

    private Reply send(String method, String path, Map<String, ?> body) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/persistent-rooms" + path))
                .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json");
        var publisher = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body));
        var response = http.send(builder.method(method, publisher).build(), HttpResponse.BodyHandlers.ofString());
        return new Reply(response.statusCode(), json.readTree(response.body()), response.body());
    }

    /** A WebSocket client that collects JSON frames. */
    private final class Client implements WebSocket.Listener {
        final LinkedBlockingQueue<JsonNode> frames = new LinkedBlockingQueue<>();
        final WebSocket socket;
        private final StringBuilder buffer = new StringBuilder();

        Client() throws Exception {
            socket = http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(10))
                    .buildAsync(URI.create("ws://localhost:" + port + "/gameSocket"), this).get(10, TimeUnit.SECONDS);
        }

        @Override public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                String text = buffer.toString();
                buffer.setLength(0);
                if (text.startsWith("{")) frames.add(json.readTree(text));
            }
            ws.request(1);
            return null;
        }

        void join(String code, String name, String grant) throws Exception {
            Map<String, Object> msg = new LinkedHashMap<>(Map.of("version", 2, "type", "newJoin",
                    "roomCode", code, "participantName", name));
            if (grant != null) msg.put("joinGrant", grant);
            socket.sendText(json.writeValueAsString(msg), true).get(5, TimeUnit.SECONDS);
        }

        JsonNode next(String type) throws Exception {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (System.nanoTime() < deadline) {
                JsonNode f = frames.poll(500, TimeUnit.MILLISECONDS);
                if (f != null && type.equals(f.path("type").asString())) return f;
            }
            return fail("no " + type + " frame");
        }

        /** Completes the handshake of an admitted join and returns the first room state. */
        JsonNode admit() throws Exception {
            JsonNode grant = next("identityGrant");
            socket.sendText("identityAck", true).get(5, TimeUnit.SECONDS);
            next("identityReady");
            return grant;
        }
    }

    @Test
    void createJoinGateAndPromoteEndToEnd() throws Exception {
        assertEquals(200, send("GET", "/config", null).status());
        assertEquals(180, send("GET", "/config", null).body().path("retentionDays").asInt());

        // create from the landing page
        var created = send("POST", "", Map.of("code", "int-alpha", "pin", PIN));
        assertEquals(201, created.status(), created.raw());
        String recovery = created.body().path("recoveryCode").asString();
        assertTrue(RecoveryCodes.isWellFormed(recovery));
        assertEquals(409, send("POST", "", Map.of("code", "INT-alpha", "pin", PIN)).status());
        assertEquals("PIN_WEAK", send("POST", "", Map.of("code", "int-weak", "pin", "123456")).body().path("error").asString());

        // status: exists, not available, canonical code
        var status = send("GET", "/INT-ALPHA", null);
        assertEquals("int-alpha", status.body().path("code").asString());
        assertTrue(status.body().path("exists").asBoolean());
        assertFalse(status.body().path("available").asBoolean());

        // the WebSocket refuses a join without grant
        Client intruder = new Client();
        intruder.join("int-alpha", "Mallory", null);
        assertEquals("pinRequired", intruder.next("identityError").path("reason").asString());
        // ... and with a forged one
        Client forger = new Client();
        forger.join("int-alpha", "Mallory", "forged");
        assertEquals("pinRequired", forger.next("identityError").path("reason").asString());

        // wrong PIN, then the right one
        var wrong = send("POST", "/int-alpha/join", Map.of("pin", "000001"));
        assertEquals(401, wrong.status());
        assertEquals("PIN_WRONG", wrong.body().path("error").asString());
        assertEquals(4, wrong.body().path("attemptsLeft").asInt());
        var ok = send("POST", "/int-alpha/join", Map.of("pin", PIN));
        assertEquals(200, ok.status(), ok.raw());
        assertEquals("ready", ok.body().path("state").asString());

        Client ada = new Client();
        ada.join("int-alpha", "Ada", ok.body().path("joinGrant").asString());
        ada.admit();
        JsonNode state = ada.next("voteUpdate");
        assertTrue(state.path("persistence").path("persistent").asBoolean(), state.toString());
        assertTrue(state.path("persistence").path("attendanceRecorded").asBoolean());
        assertFalse(state.path("persistence").path("keptUntil").asString().isEmpty());

        // a quick room is unaffected and can be promoted by its host only
        Client host = new Client();
        host.join("int-quick", "Hanna", null);
        JsonNode credential = host.admit();
        JsonNode quickState = host.next("voteUpdate");
        assertFalse(quickState.path("persistence").path("persistent").asBoolean());
        Map<String, String> cred = Map.of("roomInstanceId", credential.path("roomInstanceId").asString(),
                "participantId", credential.path("participantId").asString(), "token", credential.path("token").asString());

        assertEquals(403, send("POST", "/int-quick/promote", Map.of("pin", PIN, "credential",
                Map.of("roomInstanceId", cred.get("roomInstanceId"), "participantId", cred.get("participantId"),
                        "token", "x".repeat(43)))).status());
        var promoted = send("POST", "/int-quick/promote", Map.of("pin", PIN, "credential", cred));
        assertEquals(200, promoted.status(), promoted.raw());
        assertTrue(RecoveryCodes.isWellFormed(promoted.body().path("recoveryCode").asString()));
        JsonNode after = host.next("voteUpdate");
        assertTrue(after.path("persistence").path("persistent").asBoolean(), "everyone is told that the room is permanent");

        var export = send("POST", "/int-quick/export", Map.of("credential", cred));
        assertEquals(200, export.status());
        assertEquals("Hanna", export.body().path("sessions").get(0).path("names").get(0).asString());
        assertTrue(export.body().path("pinHash").isNull() || export.body().path("pinHash").isMissingNode());

        // delete needs the recovery code and closes the live room
        assertEquals(403, send("POST", "/int-alpha/delete", Map.of("recoveryCode", "AAAA-AAAA-AAAA-AAAA-AAAA")).status());
        assertEquals(200, send("POST", "/int-alpha/delete", Map.of("recoveryCode", recovery)).status());
        assertTrue(send("GET", "/int-alpha", null).body().path("available").asBoolean());

        for (Client c : new Client[]{intruder, forger, ada, host}) c.socket.abort();
    }

    @Test
    void malformedRequestsGetAMachineReadableError() throws Exception {
        var bad = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/persistent-rooms"))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString("not json")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(400, bad.statusCode());
        assertEquals("BAD_REQUEST", json.readTree(bad.body()).path("error").asString());
    }
}
