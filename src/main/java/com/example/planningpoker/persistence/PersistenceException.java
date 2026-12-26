package com.example.planningpoker.persistence;

import java.util.Map;

/** Business failure of a persistent-room operation; {@code code} is the stable machine-readable error code. */
public class PersistenceException extends RuntimeException {

    private final String code;
    private final int status;
    private final Map<String, Object> details;

    public PersistenceException(String code, int status) {
        this(code, status, Map.of());
    }

    public PersistenceException(String code, int status, Map<String, Object> details) {
        super(code);
        this.code = code;
        this.status = status;
        this.details = details;
    }

    public String code() { return code; }
    public int status() { return status; }
    public Map<String, Object> details() { return details; }
}
