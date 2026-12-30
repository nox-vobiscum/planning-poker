package com.example.planningpoker.model;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** Room names: free text for people, not unique and never used to find a room (that is the room ID). */
public final class RoomNames {

    /** In UTF-16 units, like the {@code maxlength} of the forms. */
    public static final int MAX_LENGTH = 40;

    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}]+");
    /** Control, unpaired surrogate and private characters, and format characters except the joiners used in emoji. */
    private static final Pattern INVISIBLE = Pattern.compile("[\\p{Cc}\\p{Cs}\\p{Co}]|[\\p{Cf}&&[^\\u200C\\u200D]]");

    private RoomNames() {}

    /** The name as it is stored and shown, or null when nothing visible is left. */
    public static String clean(String input) {
        if (input == null) return null;
        String name = SPACES.matcher(Normalizer.normalize(input, Normalizer.Form.NFC)).replaceAll(" ");
        name = INVISIBLE.matcher(name).replaceAll("").strip();
        if (name.length() > MAX_LENGTH) {
            int end = Character.isHighSurrogate(name.charAt(MAX_LENGTH - 1)) ? MAX_LENGTH - 1 : MAX_LENGTH;
            name = name.substring(0, end).strip();
        }
        boolean visible = name.codePoints().anyMatch(c -> c != 0x200C && c != 0x200D && c != ' ');
        return visible ? name : null;
    }
}
