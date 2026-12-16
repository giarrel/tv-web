package io.github.giarrel.tvweb;

import java.net.IDN;
import java.util.Locale;
import java.util.Set;

/** Adressen prüfen und vergleichen. Bewusst ohne Android-Klassen, damit es als Unit-Test läuft. */
final class Domains {
    // Zweiteilige Endungen wie "co.uk". Bei unbekannten Endungen fragt die App höchstens seltener nach.
    private static final Set<String> SECOND_LEVEL =
            Set.of("ac", "co", "com", "edu", "gov", "net", "or", "org");

    private Domains() {}

    /** Macht aus einer Eingabe wie "beispiel.de" eine vollständige Adresse, sonst null. */
    static String normalize(String input) {
        String s = input == null ? "" : input.trim();
        if (s.isEmpty() || s.contains(" ")) return null;
        int scheme = s.indexOf("://");
        s = scheme < 0 ? "https://" + s : s.substring(0, scheme).toLowerCase(Locale.ROOT) + s.substring(scheme);
        String host = host(s);
        boolean web = s.startsWith("http://") || s.startsWith("https://");
        return web && host != null && (host.contains(".") || host.equals("localhost")) ? s : null;
    }

    /** Liest nur den Teil zwischen "://" und dem Pfad, damit Sonderzeichen dahinter nicht stören. */
    static String host(String url) {
        int start = url.indexOf("://");
        if (start < 0) return null;
        String host = url.substring(start + 3).split("[/\\\\?#]", 2)[0];
        host = host.substring(host.lastIndexOf('@') + 1).replaceFirst(":[0-9]*$", "").replaceFirst("\\.$", "");
        try {
            host = IDN.toASCII(host).toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            return null;
        }
        return host.isEmpty() ? null : host;
    }

    /** "https://www.video.beispiel.de/x" wird zu "beispiel.de". */
    static String site(String url) {
        String host = host(url);
        if (host == null || host.matches("[0-9.]+") || host.startsWith("[")) return host;
        String[] p = host.split("\\.");
        int n = p.length;
        if (n <= 2) return host;
        boolean twoPart = p[n - 1].length() == 2 && SECOND_LEVEL.contains(p[n - 2]);
        return twoPart ? p[n - 3] + "." + p[n - 2] + "." + p[n - 1] : p[n - 2] + "." + p[n - 1];
    }
}
