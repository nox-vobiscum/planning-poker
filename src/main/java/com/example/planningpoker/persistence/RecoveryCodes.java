package com.example.planningpoker.persistence;

import java.security.SecureRandom;
import java.util.Locale;

/**
 * Recovery codes: 20 characters (100 bits) from an unambiguous base32 alphabet (no 0/O, 1/I), shown as five
 * groups of four, e.g. {@code RK7M-4QXD-93TA-WZ6P-HC2N}. Only a peppered hash is stored.
 */
public final class RecoveryCodes {

    static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // 32 symbols = 5 bits each
    static final int LENGTH = 20;
    private static final SecureRandom RANDOM = new SecureRandom();

    private RecoveryCodes() {}

    public static String generate() {
        StringBuilder sb = new StringBuilder(LENGTH + 4);
        for (int i = 0; i < LENGTH; i++) {
            if (i > 0 && i % 4 == 0) sb.append('-');
            sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }

    /** Canonical form for hashing/comparison: upper case, separators and blanks removed. */
    public static String normalize(String input) {
        if (input == null) return "";
        return input.toUpperCase(Locale.ROOT).replaceAll("[\\s-]", "");
    }

    public static boolean isWellFormed(String input) {
        String n = normalize(input);
        if (n.length() != LENGTH) return false;
        for (int i = 0; i < n.length(); i++) if (ALPHABET.indexOf(n.charAt(i)) < 0) return false;
        return true;
    }
}
