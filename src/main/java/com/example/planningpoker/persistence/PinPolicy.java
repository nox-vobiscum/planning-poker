package com.example.planningpoker.persistence;

import java.util.Set;
import java.util.regex.Pattern;

/** Rules for the 6-digit room PIN: exact format plus a denylist of trivially guessable PINs. */
public final class PinPolicy {

    public enum Result { OK, FORMAT, WEAK }

    private static final Pattern FORMAT = Pattern.compile("[0-9]{6}");
    private static final Set<String> COMMON = Set.of("112233", "123321", "159753", "147258", "258369", "121212",
            "654321", "696969", "101010", "202020", "111222", "222333");

    private PinPolicy() {}

    public static boolean isFormatValid(String pin) {
        return pin != null && FORMAT.matcher(pin).matches();
    }

    public static Result check(String pin) {
        if (!isFormatValid(pin)) return Result.FORMAT;
        return isWeak(pin) ? Result.WEAK : Result.OK;
    }

    /** Repeated digit, ascending/descending run (with wrap-around), repeating pattern of 1-3 digits, common PINs. */
    static boolean isWeak(String pin) {
        if (COMMON.contains(pin)) return true;
        for (int period = 1; period <= 3; period++) {
            boolean repeats = true;
            for (int i = period; i < pin.length() && repeats; i++) repeats = pin.charAt(i) == pin.charAt(i - period);
            if (repeats) return true; // 000000, 121212, 123123
        }
        return isRun(pin, 1) || isRun(pin, 9); // +1 and -1 modulo 10
    }

    private static boolean isRun(String pin, int step) {
        for (int i = 1; i < pin.length(); i++) {
            if ((pin.charAt(i - 1) - '0' + step) % 10 != pin.charAt(i) - '0') return false;
        }
        return true;
    }
}
