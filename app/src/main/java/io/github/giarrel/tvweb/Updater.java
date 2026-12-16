package io.github.giarrel.tvweb;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Holt neue Versionen aus den GitHub-Releases. Android installiert sie nur, wenn sie mit
 * demselben Schlüssel signiert sind wie die vorhandene App.
 */
final class Updater {
    private static final String LATEST =
            "https://api.github.com/repos/" + BuildConfig.UPDATE_REPO + "/releases/latest";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private static final AtomicBoolean busy = new AtomicBoolean();
    private static boolean visible;
    /** Installationsabfrage, die im Hintergrund nicht erscheinen durfte. */
    private static Intent pending;

    private final Activity activity;
    private final Config config;
    private AlertDialog dialog;

    Updater(Activity activity, Config config) {
        this.activity = activity;
        this.config = config;
    }

    void onStart() {
        visible = true;
        Intent next = pending;
        pending = null;
        if (next != null) activity.startActivity(next);
    }

    void onStop() { visible = false; }

    void close() {
        if (dialog != null) dialog.dismiss();
    }

    /** Android zeigt die Abfrage nur, solange die App sichtbar ist. Sonst beim nächsten Öffnen. */
    static void confirm(Context context, Intent intent) {
        if (visible) context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        else pending = intent;
    }

    void checkDaily() {
        if (!BuildConfig.DEBUG && System.currentTimeMillis() >= config.time("nextUpdateCheck")) check(false);
    }

    void checkNow() { check(true); }

    private void check(boolean manual) {
        if (!busy.compareAndSet(false, true)) return;
        IO.execute(() -> {
            try {
                JSONObject release = new JSONObject(read(LATEST));
                int version = Integer.parseInt(release.getString("tag_name").replaceFirst("^v", ""));
                String apk = apkUrl(release.getJSONArray("assets"));
                snooze(1);
                if (version > BuildConfig.VERSION_CODE && apk != null) ui(() -> offer(apk));
                else if (manual) ui(() -> toast(R.string.update_none));
            } catch (Exception e) {
                Log.w(MainActivity.TAG, "update check failed", e);
                if (manual) ui(() -> toast(R.string.update_failed));
            } finally {
                busy.set(false);
            }
        });
    }

    private static String apkUrl(JSONArray assets) throws Exception {
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.getJSONObject(i);
            if (a.getString("name").endsWith(".apk")) return a.getString("browser_download_url");
        }
        return null;
    }

    private void offer(String apk) {
        if (dialog != null && dialog.isShowing()) return;
        dialog = new AlertDialog.Builder(activity)
                .setMessage(R.string.update_available)
                .setPositiveButton(R.string.update_install, (d, w) -> install(apk))
                .setNegativeButton(R.string.update_later, (d, w) -> snooze(7))
                .show();
    }

    private void install(String apk) {
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            toast(R.string.update_permission);
            snooze(0);
            try {
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName())));
            } catch (RuntimeException e) {
                activity.startActivity(new Intent(Settings.ACTION_SETTINGS));
            }
            return;
        }
        if (!busy.compareAndSet(false, true)) return;
        toast(R.string.update_loading);
        IO.execute(() -> {
            try {
                stage(apk);
            } catch (Exception e) {
                Log.w(MainActivity.TAG, "update failed", e);
                ui(() -> toast(R.string.update_failed));
            } finally {
                busy.set(false);
            }
        });
    }

    private void stage(String apk) throws IOException {
        PackageInstaller installer = activity.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(activity.getPackageName());
        int id = installer.createSession(params);
        try (PackageInstaller.Session s = installer.openSession(id)) {
            try {
                HttpURLConnection c = open(apk);
                try (InputStream in = c.getInputStream();
                        OutputStream out = s.openWrite("app.apk", 0, c.getContentLengthLong())) {
                    copy(in, out);
                    s.fsync(out);
                }
            } catch (IOException | RuntimeException e) {
                s.abandon();
                throw e;
            }
            int flags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            s.commit(PendingIntent.getBroadcast(
                    activity, id, new Intent(activity, InstallReceiver.class), flags).getIntentSender());
        }
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "tv-web");
        if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
        return c;
    }

    private static String read(String url) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = open(url).getInputStream()) {
            copy(in, out);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[1 << 16];
        for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
    }

    private void snooze(int days) {
        config.setTime("nextUpdateCheck", System.currentTimeMillis() + TimeUnit.DAYS.toMillis(days));
    }

    private void ui(Runnable r) {
        activity.runOnUiThread(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed()) r.run();
        });
    }

    private void toast(int message) { Toast.makeText(activity, message, Toast.LENGTH_LONG).show(); }
}
