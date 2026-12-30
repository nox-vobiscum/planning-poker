package com.example.planningpoker.persistence;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Code rules for persistent rooms: 3 to 40 characters (UTF-16 units, like the {@code maxlength} of the forms), any visible
 * character and inner spaces. Invisible characters are refused, because two codes must not look the same.
 */
public final class RoomCodes {

    /** Control, format, unpaired surrogate and private characters, line separators, every space except U+0020. */
    private static final Pattern INVISIBLE =
            Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Cs}\\p{Co}\\p{Zl}\\p{Zp}]|[\\p{Zs}&&[^ ]]");

    private RoomCodes() {}

    public static boolean isValid(String code) {
        return code != null && code.length() >= 3 && code.length() <= 40
                && code.equals(code.strip()) && !INVISIBLE.matcher(code).find();
    }

    /** Identity of a code: case does not matter, and neither does how an umlaut is composed (some devices send u + U+0308). */
    public static String key(String code) {
        return code == null ? "" : Normalizer.normalize(code.trim(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    /**
     * File name without suffix. Letters a-z, digits, '-' and '_' stay; every other UTF-16 unit becomes '+' and four hex
     * digits. FTP commands and listings therefore only see plain ASCII without separators, at most 200 characters.
     */
    static String toFileName(String code) {
        StringBuilder out = new StringBuilder();
        for (char c : code.toCharArray()) {
            if (isPlain(c)) out.append(c);
            else out.append(String.format("+%04x", (int) c));
        }
        return out.toString();
    }

    /** Reverse of {@link #toFileName}, or null when no code has this file name (a foreign file). */
    static String fromFileName(String name) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c != '+') { out.append(c); continue; }
            if (i + 5 > name.length()) return null;
            try {
                out.append((char) Integer.parseInt(name.substring(i + 1, i + 5), 16));
            } catch (NumberFormatException foreign) {
                return null;
            }
            i += 4;
        }
        String code = out.toString();
        return isValid(code) && toFileName(code).equals(name) ? code : null;
    }

    private static boolean isPlain(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-' || c == '_';
    }

    /**
     * A code as it arrives in an API path. Servers and proxies refuse an encoded slash or backslash in a path, so clients
     * write "~" as "~0", "/" as "~1" (as in JSON Pointer, RFC 6901) and "\\" as "~2".
     */
    public static String fromPath(String segment) {
        return segment.replace("~2", "\\").replace("~1", "/").replace("~0", "~");
    }
}
