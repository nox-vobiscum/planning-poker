package com.example.planningpoker.persistence;

import java.security.SecureRandom;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Room IDs: 5 characters from A-Z and 2-9 without I, O, 0 and 1. The server generates them and additionally avoids
 * anything that reads like a word (see {@link #random}, about 7.2 million IDs remain); the
 * room name is a separate, free text that need not be unique. In code, forms and URLs the ID is called {@code roomCode}.
 */
public final class RoomCodes {

    static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    public static final int LENGTH = 5;

    private static final Pattern VALID = Pattern.compile("[" + ALPHABET + "]{" + LENGTH + "}");
    private static final Pattern IGNORED = Pattern.compile("[\\s\\p{Z}\\p{Cf}-]+");
    /** Generated IDs: no vowels, always letters and digits, never three letters in a row, no well-known hate codes. */
    private static final String GENERATED = "BCDFGHJKLMNPQRSTVWXZ23456789";
    private static final Pattern UNWANTED = Pattern.compile("[A-Z]{3}|^[A-Z]+$|^[0-9]+$|88|SS|HH");
    private static final SecureRandom RANDOM = new SecureRandom();

    private RoomCodes() {}

    /** Whether this is a room ID in its canonical form (see {@link #normalize}). */
    public static boolean isValid(String code) {
        return code != null && VALID.matcher(code).matches();
    }

    /** Canonical form of an ID as typed or pasted: upper case, without spaces and hyphens. Never null, maybe invalid. */
    public static String normalize(String input) {
        return input == null ? "" : IGNORED.matcher(input).replaceAll("").toUpperCase(Locale.ROOT);
    }

    /** A random ID; the caller checks that it is free. */
    public static String random() {
        while (true) {
            StringBuilder out = new StringBuilder(LENGTH);
            for (int i = 0; i < LENGTH; i++) out.append(GENERATED.charAt(RANDOM.nextInt(GENERATED.length())));
            if (!UNWANTED.matcher(out).find()) return out.toString();
        }
    }
}
