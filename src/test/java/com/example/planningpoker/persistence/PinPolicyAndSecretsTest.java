package com.example.planningpoker.persistence;

import com.example.planningpoker.security.PasswordHasher;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PinPolicyAndSecretsTest {

    @Test void acceptsGoodPinsAndRejectsBadFormat() {
        assertEquals(PinPolicy.Result.OK, PinPolicy.check("482915"));
        assertEquals(PinPolicy.Result.OK, PinPolicy.check("730194"));
        for (String bad : new String[]{null, "", "12345", "1234567", "12345a", "12 456", "４８２９１５"}) {
            assertEquals(PinPolicy.Result.FORMAT, PinPolicy.check(bad), String.valueOf(bad));
        }
    }

    @Test void rejectsWeakPins() {
        for (String weak : new String[]{"000000", "111111", "999999", "123456", "654321", "234567", "012345",
                "567890", "901234", "987654", "121212", "123123", "112233", "159753", "654321"}) {
            assertEquals(PinPolicy.Result.WEAK, PinPolicy.check(weak), weak);
        }
        assertEquals(PinPolicy.Result.OK, PinPolicy.check("123457"));
        assertEquals(PinPolicy.Result.OK, PinPolicy.check("135792"));
    }

    @Test void hasherAppliesThePepper() {
        PasswordHasher a = new PasswordHasher("pepper-A", 4);
        PasswordHasher b = new PasswordHasher("pepper-B", 4);
        String hash = a.hash("482915");
        assertTrue(a.matches("482915", hash));
        assertFalse(a.matches("482916", hash));
        assertFalse(b.matches("482915", hash), "a different pepper must not verify the same hash");
        assertNotEquals(hash, a.hash("482915"), "BCrypt salts every hash");
        assertTrue(hash.startsWith("$2"), "stored value is a BCrypt hash");
        assertFalse(hash.contains("482915"));
    }

    @Test void blankOrMissingHashNeverMatches() {
        PasswordHasher h = new PasswordHasher("p", 4);
        assertFalse(h.matches("", ""));
        assertFalse(h.matches("x", null));
        assertFalse(h.matches("x", " "));
    }

    @Test void recoveryCodeFormatAndNormalization() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            String code = RecoveryCodes.generate();
            assertTrue(code.matches("([A-HJ-NP-Z2-9]{4}-){4}[A-HJ-NP-Z2-9]{4}"), code);
            assertTrue(RecoveryCodes.isWellFormed(code));
            assertTrue(seen.add(code), "codes must not repeat");
        }
        assertEquals(20 * 5, RecoveryCodes.LENGTH * 5, "at least 80 bits (here 100)");
        assertEquals("RK7M4QXD93TAWZ6PHC2N", RecoveryCodes.normalize(" rk7m-4qxd 93ta-wz6p-hc2n "));
        assertFalse(RecoveryCodes.isWellFormed("RK7M-4QXD-93TA"));
        assertFalse(RecoveryCodes.isWellFormed("0000-0000-0000-0000-0000"), "ambiguous characters are not in the alphabet");
        assertFalse(RecoveryCodes.isWellFormed(null));
    }

    @Test void recoveryCodeIsStoredAsPepperedHashAndVerifiesAfterNormalization() {
        PasswordHasher h = new PasswordHasher("pepper", 4);
        String code = RecoveryCodes.generate();
        String hash = h.hash(RecoveryCodes.normalize(code));
        assertFalse(hash.contains(RecoveryCodes.normalize(code)));
        assertTrue(h.matches(RecoveryCodes.normalize(code.toLowerCase().replace("-", " ")), hash));
        assertFalse(h.matches(RecoveryCodes.normalize(RecoveryCodes.generate()), hash));
    }
}
