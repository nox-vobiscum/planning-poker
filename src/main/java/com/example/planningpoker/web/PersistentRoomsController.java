package com.example.planningpoker.web;

import com.example.planningpoker.persistence.PersistenceException;
import com.example.planningpoker.persistence.PersistentRoomService;
import com.example.planningpoker.persistence.StoredRoom;
import com.example.planningpoker.service.RoomIdentityRegistry.Credential;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * REST API of persistent rooms (contract: docs/API.md, "Persistent rooms"). Only registered when
 * {@code features.persistentRooms.enabled} is true; otherwise {@link DisabledPersistentRoomsController} answers 404.
 * Secrets (PIN, recovery code, identity token) travel in POST bodies, never in URLs, and are never logged.
 */
@RestController
@RequestMapping("/api/persistent-rooms")
@ConditionalOnProperty(name = "features.persistentRooms.enabled", havingValue = "true")
public class PersistentRoomsController {

    /** Host proof: the identity credential the client got with {@code identityGrant}. */
    public record CredentialBody(String roomInstanceId, String participantId, String token) {
        Credential toCredential() {
            try {
                return new Credential(UUID.fromString(roomInstanceId), UUID.fromString(participantId), token);
            } catch (RuntimeException invalid) {
                throw new PersistenceException("NOT_HOST", 403);
            }
        }
    }

    public record CreateBody(String code, String pin) {}
    public record PromoteBody(String pin, CredentialBody credential) {}
    public record JoinBody(String pin) {}
    public record PinBody(String recoveryCode, String newPin) {}
    public record RecoveryBody(String recoveryCode) {}
    public record HostBody(CredentialBody credential) {}

    private final PersistentRoomService service;

    /** Proxies in front of the app that append to X-Forwarded-For (Koyeb: see docs/DEPLOYMENT.md). */
    private final int trustedProxyHops;

    public PersistentRoomsController(PersistentRoomService service,
                                     @org.springframework.beans.factory.annotation.Value("${app.security.trusted-proxy-hops:1}") int trustedProxyHops) {
        this.service = service;
        this.trustedProxyHops = trustedProxyHops;
    }

    @GetMapping("/config")
    public Map<String, Object> config() {
        return service.config();
    }

    @GetMapping("/{code}")
    public Map<String, Object> status(@PathVariable String code, HttpServletRequest request) {
        var s = service.status(code, ClientIp.resolve(request, trustedProxyHops));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", s.code());
        m.put("exists", s.exists());
        m.put("available", s.available());
        m.put("state", s.state());
        m.put("live", s.live());
        m.put("lockSeconds", s.lockSeconds());
        return m;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> create(@RequestBody CreateBody body, HttpServletRequest request) {
        var c = service.create(body.code(), body.pin(), ClientIp.resolve(request, trustedProxyHops));
        return ResponseEntity.status(201).body(created(c));
    }

    @PostMapping("/{code}/promote")
    public Map<String, Object> promote(@PathVariable String code, @RequestBody PromoteBody body) {
        var c = service.promote(code, body.pin(), body.credential() == null ? null : body.credential().toCredential());
        return created(c);
    }

    @PostMapping("/{code}/join")
    public ResponseEntity<Map<String, Object>> join(@PathVariable String code, @RequestBody JoinBody body,
                                                    HttpServletRequest request) {
        var r = service.join(code, body.pin(), ClientIp.resolve(request, trustedProxyHops));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("state", r.state());
        m.put("code", r.code());
        if (r.joinGrant() != null) m.put("joinGrant", r.joinGrant());
        return ResponseEntity.status("ready".equals(r.state()) ? 200 : 202).body(m);
    }

    @PostMapping("/{code}/pin")
    public Map<String, Object> changePin(@PathVariable String code, @RequestBody PinBody body, HttpServletRequest request) {
        service.changePin(code, body.recoveryCode(), body.newPin(), ClientIp.resolve(request, trustedProxyHops));
        return Map.of("ok", true);
    }

    @PostMapping("/{code}/recovery")
    public Map<String, Object> newRecovery(@PathVariable String code, @RequestBody RecoveryBody body,
                                           HttpServletRequest request) {
        String fresh = service.newRecoveryCode(code, body.recoveryCode(), ClientIp.resolve(request, trustedProxyHops));
        return Map.of("recoveryCode", fresh);
    }

    @PostMapping("/{code}/delete")
    public Map<String, Object> delete(@PathVariable String code, @RequestBody RecoveryBody body, HttpServletRequest request) {
        service.delete(code, body.recoveryCode(), ClientIp.resolve(request, trustedProxyHops));
        return Map.of("ok", true);
    }

    @PostMapping("/{code}/export")
    public ResponseEntity<StoredRoom> export(@PathVariable String code, @RequestBody HostBody body) {
        StoredRoom room = service.export(code, body.credential() == null ? null : body.credential().toCredential());
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("planning-poker-" + room.code() + ".json").build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(room);
    }

    private static Map<String, Object> created(PersistentRoomService.Created c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", c.code());
        m.put("recoveryCode", c.recoveryCode());
        if (c.joinGrant() != null) m.put("joinGrant", c.joinGrant());
        return m;
    }

    /** Maps business failures to {@code {"error": CODE, ...}} with the documented status. */
    @RestControllerAdvice(assignableTypes = PersistentRoomsController.class)
    static class Errors {
        @ExceptionHandler(PersistenceException.class)
        ResponseEntity<Map<String, Object>> handle(PersistenceException e) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("error", e.code());
            body.putAll(e.details());
            var response = ResponseEntity.status(e.status()).header(HttpHeaders.CACHE_CONTROL, "no-store");
            Object lock = e.details().get("lockSeconds");
            if (lock != null) response.header(HttpHeaders.RETRY_AFTER, String.valueOf(lock));
            return response.body(body);
        }

        @ExceptionHandler({org.springframework.http.converter.HttpMessageNotReadableException.class,
                org.springframework.web.HttpMediaTypeNotSupportedException.class})
        ResponseEntity<Map<String, Object>> badRequest(Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", "BAD_REQUEST"));
        }
    }
}
