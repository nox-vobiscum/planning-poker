package com.example.planningpoker.persistence;

import java.util.Locale;
import java.util.regex.Pattern;

/** Code rules for persistent rooms (also guards file names: no separators, no dots, no unicode surprises). */
public final class RoomCodes {

    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9_-]{3,40}");

    private RoomCodes() {}

    public static boolean isValid(String code) {
        return code != null && VALID.matcher(code).matches();
    }

    /** Case-insensitive identity of a code (a persistent code is unique regardless of case). */
    public static String key(String code) {
        return code == null ? "" : code.trim().toLowerCase(Locale.ROOT);
    }
}
