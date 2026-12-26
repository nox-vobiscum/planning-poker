package com.example.planningpoker.web;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** With the feature flag off the persistent-room API does not exist: every call answers 404 FEATURE_DISABLED. */
@RestController
@ConditionalOnProperty(name = "features.persistentRooms.enabled", havingValue = "false", matchIfMissing = true)
public class DisabledPersistentRoomsController {

    @RequestMapping("/api/persistent-rooms/**")
    public ResponseEntity<Map<String, Object>> disabled() {
        return ResponseEntity.status(404).body(Map.of("error", "FEATURE_DISABLED"));
    }

    @RequestMapping("/api/persistent-rooms")
    public ResponseEntity<Map<String, Object>> disabledRoot() {
        return disabled();
    }
}
