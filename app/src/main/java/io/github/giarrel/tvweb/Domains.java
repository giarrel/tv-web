package io.github.giarrel.tvweb;

import java.net.URI;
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
        if (!s.contains("://")) s = "https://" + s;
        String host = host(s);
        boolean web = s.startsWith("http://") || s.startsWith("https://");
        return web && host != null && (host.contains(".") || host.equals("localhost")) ? s : null;
    }

    static String host(String url) {
        try {
            String host = new URI(url.split("[?#]", 2)[0]).getHost();
            return host == null ? null : host.toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            return null;
        }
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
