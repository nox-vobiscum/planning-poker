package com.example.planningpoker.web;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ClientIpTest {

    @Test void takesTheEntryTheTrustedProxyAppended() {
        assertEquals("203.0.113.7", ClientIp.resolve("203.0.113.7", "10.0.0.1", 1));
        assertEquals("203.0.113.7", ClientIp.resolve("1.1.1.1, 203.0.113.7", "10.0.0.1", 1), "forged left entries are ignored");
        assertEquals("203.0.113.7", ClientIp.resolve("9.9.9.9, 203.0.113.7, 10.1.1.1", "10.0.0.1", 2));
    }

    @Test void neverUsesTheLeftMostEntryAndFallsBackWhenTooShort() {
        assertEquals("10.0.0.1", ClientIp.resolve("203.0.113.7", "10.0.0.1", 2));
        assertEquals("10.0.0.1", ClientIp.resolve("203.0.113.7", "10.0.0.1", 0));
        assertEquals("10.0.0.1", ClientIp.resolve(null, "10.0.0.1", 1));
        assertEquals("10.0.0.1", ClientIp.resolve(" ", "10.0.0.1", 1));
    }

    @Test void ignoresMalformedValues() {
        for (String bad : new String[]{"not-an-ip", "1.2.3.4; DROP", "<script>", "", "1.1.1.1,", "a".repeat(60), "999"}) {
            assertEquals("10.0.0.1", ClientIp.resolve(bad, "10.0.0.1", 1), bad);
        }
        assertEquals("2001:db8::1", ClientIp.resolve("2001:DB8::1", "10.0.0.1", 1));
        assertEquals("unknown", ClientIp.resolve("x", null, 1));
    }
}
