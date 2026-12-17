package io.github.giarrel.tvweb;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSessionSettings;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.MediaSession;
import org.mozilla.geckoview.WebRequestError;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Zeigt die eingestellte Website im Vollbild. */
public class MainActivity extends Activity {
    static final String TAG = "TvWeb";
    private static final Set<String> WEB_SCHEMES =
            Set.of("http", "https", "about", "data", "blob", "javascript", "moz-extension");

    private Config config;
    private GeckoView view;
    private CursorView cursor;
    private TextView status;
    private GeckoSession session;
    private Blocker blocker;
    private Updater updater;
    private Prompts prompts;
    private MediaSession media;
    private long mediaFeatures;

    private String home;
    private boolean started, blockerReady, canGoBack, fullscreen, playing, landing, backPressed;
    /** Ob die Seite auf die Pfeiltasten hört. Einstellungsseiten von Erweiterungen tun das nicht. */
    private boolean remoteReady, webPage;
    private long lastCrash;
    /** Im Hintergrund beendet. onStart öffnet die Sitzung wieder. */
    private boolean sessionLost;
    private final Runnable backHeld = () -> {
        backPressed = false;
        showMenu();
    };
    private AlertDialog dialog;
    /** Wird nach der Rückkehr aus den Einstellungen ausgeführt. */
    private Runnable onReturn;
    /** Entscheidungen zu fremden Websites bis zum nächsten Öffnen der Startseite. */
    private final Set<String> allowed = new HashSet<>(), denied = new HashSet<>();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        config = new Config(this);
        updater = new Updater(this, config);

        FrameLayout root = new FrameLayout(this);
        view = new GeckoView(this);
        view.coverUntilFirstPaint(getColor(R.color.bg));
        cursor = new CursorView(this, view);
        status = new TextView(this);
        status.setTextSize(20);
        status.setTextColor(0xFFFFFFFF);
        status.setGravity(Gravity.CENTER);
        status.setBackgroundColor(getColor(R.color.bg));
        status.setText(R.string.blocker_loading);
        root.addView(view);
        root.addView(status);
        root.addView(cursor);
        setContentView(root);

        blocker = new Blocker(App.runtime(this).getWebExtensionController(), config);
        openSession();
        status.setVisibility(View.VISIBLE);
        blocker.ensureRemote(ok -> {
            remoteReady = ok;
            if (!isDestroyed()) startBlocker();
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        if (sessionLost) reopenSession();
        session.setActive(true);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
        Runnable next = onReturn;
        onReturn = null;
        if (next != null) next.run();
        else if (blockerReady) openHomeIfChanged();
        updater.onStart();
        if (blockerReady) updater.checkDaily();
    }

    @Override
    protected void onStop() {
        super.onStop();
        started = false;
        updater.onStop();
        if (media != null && playing) media.pause();
        session.setActive(false);
    }

    /** Auch Dialoge und die Bildschirmtastatur fangen das Loslassen einer Taste ab. */
    @Override
    public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) return;
        cursor.release();
        cancelBack();
    }

    @Override
    protected void onDestroy() {
        if (dialog != null) dialog.dismiss();
        prompts.close();
        updater.close();
        view.releaseSession();
        session.close();
        super.onDestroy();
    }

    // ---- Start ----

    private void startBlocker() {
        status.setVisibility(View.VISIBLE);
        blocker.ensure(() -> {
            if (isDestroyed()) return;
            blockerReady = true;
            status.setVisibility(View.GONE);
            if (!sessionLost) openHomeIfChanged();
            updater.checkDaily();
        }, error -> {
            Log.e(TAG, "blocker failed", error);
            if (!isDestroyed()) showError(R.string.blocker_failed, this::startBlocker);
        });
    }

    private String configuredUrl() {
        // Nur in Test-Builds: Adresse direkt per adb vorgeben.
        Uri test = BuildConfig.DEBUG ? getIntent().getData() : null;
        return test != null ? test.toString() : config.url();
    }

    private void openHomeIfChanged() {
        String url = configuredUrl();
        if (url == null) {
            startActivity(new Intent(this, SetupActivity.class));
        } else if (!url.equals(home) || session.getSettings().getUserAgentMode() != userAgentMode()) {
            openHome();
        }
    }

    private void openHome() {
        home = configuredUrl();
        if (home == null) return;
        allowed.clear();
        denied.clear();
        allowed.add(Domains.site(home));
        landing = true;
        session.getSettings().setUserAgentMode(userAgentMode());
        session.getSettings().setViewportMode(config.desktop()
                ? GeckoSessionSettings.VIEWPORT_MODE_DESKTOP : GeckoSessionSettings.VIEWPORT_MODE_MOBILE);
        session.loadUri(home);
        view.requestFocus();
    }

    private int userAgentMode() {
        return config.desktop()
                ? GeckoSessionSettings.USER_AGENT_MODE_DESKTOP : GeckoSessionSettings.USER_AGENT_MODE_MOBILE;
    }

    // ---- Browser ----

    private void openSession() {
        session = new GeckoSession(new GeckoSessionSettings.Builder()
                .userAgentMode(userAgentMode())
                .suspendMediaWhenInactive(true)
                .useTrackingProtection(true)
                .build());
        session.setNavigationDelegate(new Navigation());
        session.setContentDelegate(new Content());
        session.setPermissionDelegate(new Permissions());
        prompts = new Prompts(this);
        session.setPromptDelegate(prompts);
        session.setMediaSessionDelegate(new Media());
        session.setProgressDelegate(new GeckoSession.ProgressDelegate() {
            @Override
            public void onPageStop(GeckoSession s, boolean success) {
                if (success) landing = false;
            }
        });
        session.open(App.runtime(this));
        view.setSession(session);
    }

    private void reopenSession() {
        sessionLost = false;
        // Neu verbinden, sonst bekommt die Sitzung keine Zeichenfläche und bleibt schwarz.
        view.releaseSession();
        session.open(App.runtime(this));
        view.setSession(session);
    }

    private final class Navigation implements GeckoSession.NavigationDelegate {
        @Override
        public void onLocationChange(GeckoSession s, String url,
                List<GeckoSession.PermissionDelegate.ContentPermission> permissions, Boolean gesture) {
            webPage = url != null && url.startsWith("http");
            if (!useCursor()) cursor.release();
        }

        @Override
        public void onCanGoBack(GeckoSession s, boolean value) { canGoBack = value; }

        @Override
        public GeckoResult<AllowOrDeny> onLoadRequest(GeckoSession s, LoadRequest r) {
            String scheme = Uri.parse(r.uri).getScheme();
            scheme = scheme == null ? "" : scheme.toLowerCase(Locale.ROOT);
            if (!WEB_SCHEMES.contains(scheme)) return GeckoResult.deny();

            boolean web = scheme.startsWith("http");
            String site = web ? Domains.site(r.uri) : null;
            if (web && site == null) return GeckoResult.deny();
            boolean known = !web || allowed.contains(site) || config.allowedSites().contains(site);

            if (r.target == TARGET_WINDOW_NEW) {
                // Es gibt nur ein Fenster: eigene Links dort öffnen, alles andere ist ein Pop-up.
                boolean open = web ? known || (!config.guard() && r.hasUserGesture)
                        : scheme.equals("moz-extension");
                if (open) session.loadUri(r.uri);
                else toast(R.string.popup_blocked);
                return GeckoResult.deny();
            }
            if (known || !config.guard()) return GeckoResult.allow();
            if (landing && (r.isRedirect || r.isDirectNavigation)) {
                // Die Startseite leitet auf ihre neue Adresse um.
                allowed.add(site);
                return GeckoResult.allow();
            }
            if (denied.contains(site)) {
                toast(R.string.leave_blocked);
                return GeckoResult.deny();
            }
            return askToLeave(site);
        }

        @Override
        public GeckoResult<String> onLoadError(
                GeckoSession s, String uri, WebRequestError error) {
            Log.w(TAG, "load error " + error.category + "/" + error.code);
            showError(R.string.load_failed, () -> {
                if (uri == null || landing) openHome(); else session.loadUri(uri);
            });
            return null;
        }
    }

    private GeckoResult<AllowOrDeny> askToLeave(String site) {
        if (isFinishing() || isDestroyed() || (dialog != null && dialog.isShowing())) return GeckoResult.deny();
        GeckoResult<AllowOrDeny> result = new GeckoResult<>();
        boolean[] allow = {false};
        dialog = new AlertDialog.Builder(this)
                .setMessage(getString(R.string.leave_message, site))
                .setNegativeButton(R.string.leave_stay, null)
                .setPositiveButton(R.string.leave_once, (d, w) -> allow[0] = true)
                .setNeutralButton(R.string.leave_always, (d, w) -> {
                    allow[0] = true;
                    config.allowSite(site);
                })
                .setOnDismissListener(d -> {
                    (allow[0] ? allowed : denied).add(site);
                    result.complete(allow[0] ? AllowOrDeny.ALLOW : AllowOrDeny.DENY);
                })
                .show();
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus();
        return result;
    }

    private final class Content implements GeckoSession.ContentDelegate {
        @Override
        public void onFullScreen(GeckoSession s, boolean value) { fullscreen = value; }

        @Override
        public void onTitleChange(GeckoSession s, String title) {
            if (BuildConfig.DEBUG) Log.i(TAG, "title " + title);
        }

        @Override
        public void onCrash(GeckoSession s) { recover(); }

        @Override
        public void onKill(GeckoSession s) { recover(); }

        private void recover() {
            if (isDestroyed()) return;
            media = null;
            mediaFeatures = 0;
            setPlaying(false);
            fullscreen = canGoBack = false;
            home = null;
            if (!started) {
                // Android braucht den Speicher. Sofort neu zu öffnen, würde nur das nächste Beenden auslösen.
                Log.w(TAG, "content process gone in background");
                sessionLost = true;
                return;
            }
            Log.w(TAG, "content process gone, reopening");
            reopenSession();
            session.setActive(true);

            long now = SystemClock.elapsedRealtime();
            boolean again = lastCrash != 0 && now - lastCrash < 15000;
            lastCrash = now;
            if (!blockerReady) return; // startBlocker öffnet die Seite.
            if (again) showError(R.string.load_failed, MainActivity.this::openHome);
            else openHome();
        }
    }

    /** Videos dürfen starten und Kopierschutz nutzen, alles andere wird abgelehnt. */
    private static final class Permissions implements GeckoSession.PermissionDelegate {
        @Override
        public GeckoResult<Integer> onContentPermissionRequest(
                GeckoSession s, ContentPermission p) {
            switch (p.permission) {
                case PERMISSION_AUTOPLAY_AUDIBLE:
                case PERMISSION_AUTOPLAY_INAUDIBLE:
                case PERMISSION_MEDIA_KEY_SYSTEM_ACCESS:
                case PERMISSION_PERSISTENT_STORAGE:
                    return GeckoResult.fromValue(ContentPermission.VALUE_ALLOW);
                default:
                    return GeckoResult.fromValue(ContentPermission.VALUE_DENY);
            }
        }
    }

    private final class Media implements MediaSession.Delegate {
        @Override
        public void onActivated(GeckoSession s, MediaSession m) { media = m; }

        @Override
        public void onDeactivated(GeckoSession s, MediaSession m) {
            media = null;
            mediaFeatures = 0;
            setPlaying(false);
        }

        @Override
        public void onFeatures(GeckoSession s, MediaSession m, long f) { mediaFeatures = f; }

        @Override
        public void onPlay(GeckoSession s, MediaSession m) { setPlaying(true); }

        @Override
        public void onPause(GeckoSession s, MediaSession m) { setPlaying(false); }

        @Override
        public void onStop(GeckoSession s, MediaSession m) { setPlaying(false); }
    }

    private void setPlaying(boolean value) {
        playing = value;
        if (value) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    // ---- Fernbedienung ----

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        boolean pressed = e.getAction() == KeyEvent.ACTION_DOWN;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_BUTTON_B:
                if (pressed && e.getRepeatCount() == 0) {
                    backPressed = true;
                    view.postDelayed(backHeld, ViewConfiguration.getLongPressTimeout());
                } else if (!pressed && backPressed) {
                    cancelBack();
                    if (!e.isCanceled()) back();
                }
                return true;
            case KeyEvent.KEYCODE_MENU:
                if (!pressed) showMenu();
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                if (media == null) break;
                if (pressed && e.getRepeatCount() == 0) {
                    boolean play = e.getKeyCode() == KeyEvent.KEYCODE_MEDIA_PLAY
                            || (e.getKeyCode() == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && !playing);
                    if (play) media.play(); else media.pause();
                }
                return true;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                return seek(e, MediaSession.Feature.SEEK_FORWARD);
            case KeyEvent.KEYCODE_MEDIA_REWIND:
                return seek(e, MediaSession.Feature.SEEK_BACKWARD);
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_BUTTON_A:
                if (!blockerReady) break;
                return useCursor() ? cursor.handleKey(e) : toPage(e, KeyEvent.KEYCODE_ENTER);
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (!blockerReady) break;
                return useCursor() ? cursor.handleKey(e) : toPage(e, e.getKeyCode());
            default:
        }
        return super.dispatchKeyEvent(e);
    }

    private boolean useCursor() { return config.cursor() || !remoteReady || !webPage; }

    /** Gibt die Taste direkt an die Seite. Dort wertet assets/remote sie aus. */
    private boolean toPage(KeyEvent e, int code) {
        if (BuildConfig.DEBUG) Log.i(TAG, "key " + KeyEvent.keyCodeToString(code) + " " + e.getAction());
        KeyEvent key = new KeyEvent(e.getDownTime(), e.getEventTime(), e.getAction(), code, e.getRepeatCount());
        if (e.getAction() == KeyEvent.ACTION_DOWN) view.onKeyDown(code, key);
        else view.onKeyUp(code, key);
        return true;
    }

    /** Spult über die Website. Kennt sie das nicht, übernimmt assets/remote. */
    private boolean seek(KeyEvent e, long feature) {
        boolean pressed = e.getAction() == KeyEvent.ACTION_DOWN;
        if (media != null && (mediaFeatures & feature) != 0) {
            if (pressed && feature == MediaSession.Feature.SEEK_FORWARD) media.seekForward();
            else if (pressed) media.seekBackward();
        } else {
            return toPage(e, e.getKeyCode());
        }
        return true;
    }

    private void cancelBack() {
        backPressed = false;
        view.removeCallbacks(backHeld);
    }

    private void back() {
        if (fullscreen) session.exitFullScreen();
        else if (canGoBack) session.goBack();
        else showMenu();
    }

    private void showMenu() {
        if (isFinishing() || (dialog != null && dialog.isShowing())) return;
        if (!blockerReady) {
            finish(); // Vorher gibt es nichts zu bedienen, und ohne Blocker lädt keine Seite.
            return;
        }
        CharSequence[] items = {
                getText(R.string.menu_home), getText(R.string.menu_reload),
                getText(config.cursor() ? R.string.menu_cursor_off : R.string.menu_cursor_on),
                getText(R.string.menu_blocker),
                getText(R.string.settings), getText(R.string.menu_update), getText(R.string.menu_exit)};
        dialog = new AlertDialog.Builder(this).setItems(items, (d, which) -> {
            switch (which) {
                case 0: openHome(); break;
                case 1: session.reload(); break;
                case 2:
                    config.setCursor(!config.cursor());
                    cursor.release();
                    break;
                case 3:
                    String page = blocker.optionsPage();
                    if (page != null && !page.isEmpty()) session.loadUri(page);
                    break;
                case 4: startActivity(new Intent(this, SetupActivity.class)); break;
                case 5: updater.checkNow(); break;
                default: finish();
            }
        }).show();
        Log.i(TAG, "menu open");
    }

    private void showError(int message, Runnable retry) {
        if (isFinishing() || isDestroyed() || (dialog != null && dialog.isShowing())) return;
        dialog = new AlertDialog.Builder(this)
                .setMessage(message)
                .setCancelable(canGoBack)
                .setPositiveButton(R.string.retry, (d, w) -> retry.run())
                .setNeutralButton(R.string.settings, (d, w) -> {
                    onReturn = retry;
                    startActivity(new Intent(this, SetupActivity.class));
                })
                .setNegativeButton(R.string.menu_exit, (d, w) -> finish())
                .show();
    }

    private void toast(int message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }
}
