package io.github.giarrel.tvweb;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

/** Alle Einstellungen, die auf dem Gerät gespeichert werden. */
final class Config {
    private final SharedPreferences prefs;
    private final String defaultUrl;

    Config(Context c) {
        prefs = c.getSharedPreferences("config", Context.MODE_PRIVATE);
        defaultUrl = Domains.normalize(c.getString(R.string.default_url));
    }

    String url() { return prefs.getString("url", defaultUrl); }
    boolean desktop() { return prefs.getBoolean("desktop", true); }
    /** Mauszeiger statt Sprung von Link zu Link. */
    boolean cursor() { return prefs.getBoolean("cursor", false); }
    void setCursor(boolean value) { prefs.edit().putBoolean("cursor", value).apply(); }
    boolean guard() { return prefs.getBoolean("guard", true); }

    void save(String url, boolean desktop, boolean guard) {
        SharedPreferences.Editor e = prefs.edit();
        // Dauerhafte Freigaben gelten nur für die Website, für die sie erteilt wurden.
        if (!url.equals(url())) e.remove("allowed");
        e.putString("url", url).putBoolean("desktop", desktop).putBoolean("guard", guard).apply();
    }

    Set<String> allowedSites() { return new HashSet<>(prefs.getStringSet("allowed", Set.of())); }

    void allowSite(String site) {
        Set<String> sites = allowedSites();
        sites.add(site);
        prefs.edit().putStringSet("allowed", sites).apply();
    }

    long time(String key) { return prefs.getLong(key, 0); }
    void setTime(String key, long value) { prefs.edit().putLong(key, value).apply(); }
}
