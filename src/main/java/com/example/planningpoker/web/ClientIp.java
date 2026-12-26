package com.example.planningpoker.web;

import jakarta.servlet.http.HttpServletRequest;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Resolves the client IP in one place. Behind a reverse proxy the socket address is the proxy, so the limiter would
 * treat every user as one. The proxy appends the address it saw to {@code X-Forwarded-For}; with {@code hops} trusted
 * proxies the real client is the entry {@code hops} from the RIGHT. Entries further left are client-supplied and
 * can be forged, so they are never used. Malformed values fall back to the socket address.
 */
final class ClientIp {

    private static final Pattern LITERAL = Pattern.compile("[0-9a-fA-F:.]{2,45}");

    private ClientIp() {}

    static String resolve(HttpServletRequest request, int hops) {
        List<String> values = new ArrayList<>();
        var headers = request.getHeaders("X-Forwarded-For");
        while (headers != null && headers.hasMoreElements()) values.add(headers.nextElement());
        return resolve(String.join(",", values), request.getRemoteAddr(), hops);
    }

    static String resolve(String forwardedFor, String remoteAddr, int hops) {
        String fallback = remoteAddr == null || remoteAddr.isBlank() ? "unknown" : remoteAddr;
        if (hops < 1 || forwardedFor == null || forwardedFor.isBlank()) return fallback;
        String[] parts = forwardedFor.split(",", -1);
        int index = parts.length - hops;
        if (index < 0) return fallback;
        String candidate = parts[index].trim();
        boolean literal = LITERAL.matcher(candidate).matches() && (candidate.contains(".") || candidate.contains(":"));
        return literal ? candidate.toLowerCase(java.util.Locale.ROOT) : fallback;
    }
}
