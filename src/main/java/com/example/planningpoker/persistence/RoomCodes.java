package com.example.planningpoker.persistence;

import java.util.Locale;
import java.util.regex.Pattern;

/** Code rules for persistent rooms (also guards file names: no separators, no dots, no unicode surprises;
 * spaces only inside the code, see {@link #toFileName}). */
public final class RoomCodes {

    private static final Pattern VALID = Pattern.compile("(?=.{3,40}$)[A-Za-z0-9_-][A-Za-z0-9 _-]*[A-Za-z0-9_-]");

    private RoomCodes() {}

    public static boolean isValid(String code) {
        return code != null && VALID.matcher(code).matches();
    }

    /** File name without suffix. A space becomes '+', which no code contains, so FTP commands and listings never see spaces. */
    static String toFileName(String code) {
        return code.replace(' ', '+');
    }

    /** Reverse of {@link #toFileName}; a name that no code maps to (for example one with a space) gives an invalid code. */
    static String fromFileName(String name) {
        return name.indexOf(' ') >= 0 ? "" : name.replace('+', ' ');
    }

    /** Case-insensitive identity of a code (a persistent code is unique regardless of case). */
    public static String key(String code) {
        return code == null ? "" : code.trim().toLowerCase(Locale.ROOT);
    }
}
