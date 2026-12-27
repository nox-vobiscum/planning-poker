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
@org.springframework.stereotype.Component
final class ClientIp implements jakarta.servlet.ServletRequestListener {

    /** Request attribute holding the resolved address. */
    static final String ATTRIBUTE = ClientIp.class.getName() + ".address";

    private static final Pattern LITERAL = Pattern.compile("[0-9a-fA-F:.]{2,45}");

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(ClientIp.class);
    private static final String PROBE = "pp-19fa7e62cd844b208736";
    private final int hops;
    private String wifiAddress;
    private boolean wifiRightmost;
    private boolean probeComplete;

    ClientIp(@org.springframework.beans.factory.annotation.Value("${app.security.trusted-proxy-hops:1}") int hops) {
        this.hops = hops;
    }

    /**
     * With {@code server.forward-headers-strategy=framework} Spring's ForwardedHeaderFilter strips the
     * {@code X-Forwarded-*} headers (and may rewrite the remote address) before a controller runs. A request
     * listener runs before every filter, so the address is resolved from the raw header here, once.
     */
    @Override
    public void requestInitialized(jakarta.servlet.ServletRequestEvent event) {
        if (event.getServletRequest() instanceof HttpServletRequest request) {
            String address = resolve(request, hops);
            request.setAttribute(ATTRIBUTE, address);
            recordProbe(request, address);
        }
    }

    /** Temporary production probe. The public response and limiter counters are unchanged. */
    private void recordProbe(HttpServletRequest request, String address) {
        if (!"GET".equals(request.getMethod()) || !"/healthz".equals(request.getRequestURI())) return;
        String query = request.getQueryString();
        if (!(("ip-check=" + PROBE + "-wifi").equals(query)
                || ("ip-check=" + PROBE + "-mobile").equals(query))) return;
        boolean rightmost = hops == 1 && address.equals(resolve(request, 1))
                && !address.equals(request.getRemoteAddr());
        synchronized (this) {
            if (probeComplete) return;
            if (query.endsWith("-wifi")) {
                wifiAddress = address;
                wifiRightmost = rightmost;
                LOG.info("Koyeb IP probe: wifi captured, selected_forwarded={}", rightmost);
            } else if (wifiAddress != null) {
                LOG.info("Koyeb IP probe: distinct_keys={}, wifi_selected_forwarded={}, mobile_selected_forwarded={}",
                        !wifiAddress.equals(address), wifiRightmost, rightmost);
                wifiAddress = null;
                probeComplete = true;
            }
        }
    }

    /** The client address of a request as resolved by the listener; the socket address if it did not run. */
    static String of(HttpServletRequest request) {
        return request.getAttribute(ATTRIBUTE) instanceof String ip ? ip : String.valueOf(request.getRemoteAddr());
    }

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
