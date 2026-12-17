package io.github.giarrel.tvweb;

import android.util.Log;

import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.WebExtension;
import org.mozilla.geckoview.WebExtensionController;

import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Installiert uBlock Origin aus Mozillas Add-on-Verzeichnis und hält es aktuell.
 * Die Filterlisten aktualisiert uBlock Origin selbst.
 */
final class Blocker {
    private static final String ID = "uBlock0@raymondhill.net";
    private static final String REMOTE_ID = "remote@tvweb.giarrel.github.io";
    private static final String REMOTE = "resource://android/assets/remote/";
    private static final String XPI =
            "https://addons.mozilla.org/firefox/downloads/latest/ublock-origin/latest.xpi";

    private final WebExtensionController controller;
    private final Config config;
    private WebExtension extension;

    Blocker(WebExtensionController controller, Config config) {
        this.controller = controller;
        this.config = config;
        controller.setPromptDelegate(new WebExtensionController.PromptDelegate() {
            @Override
            public GeckoResult<WebExtension.PermissionPromptResponse> onInstallPromptRequest(
                    WebExtension ext, String[] permissions, String[] origins, String[] data) {
                return GeckoResult.fromValue(
                        new WebExtension.PermissionPromptResponse(ID.equals(ext.id), false, false));
            }

            @Override
            public GeckoResult<AllowOrDeny> onUpdatePrompt(
                    WebExtension ext, String[] permissions, String[] origins, String[] data) {
                return ID.equals(ext.id) ? GeckoResult.allow() : GeckoResult.deny();
            }
        });
        controller.setAddonManagerDelegate(new WebExtensionController.AddonManagerDelegate() {
            @Override
            public void onReady(WebExtension ext) {
                // Erst ab hier ist die Adresse der Einstellungsseite bekannt.
                if (ID.equals(ext.id)) extension = ext;
            }
        });
        // Nach mehreren Abstürzen startet die Engine Erweiterungen sonst nicht mehr.
        controller.setExtensionProcessDelegate(new WebExtensionController.ExtensionProcessDelegate() {
            @Override
            public void onDisabledProcessSpawning() { controller.enableExtensionProcessSpawning(); }
        });
    }

    /** Richtet die Steuerung per Fernbedienung ein (assets/remote). Ohne sie bleibt der Mauszeiger. */
    void ensureRemote(Consumer<Boolean> done) {
        // Nach einem App-Update neu einlesen, sonst bliebe die alte Fassung im Zwischenspeicher.
        boolean fresh = BuildConfig.DEBUG || config.time("remoteVersion") != BuildConfig.VERSION_CODE;
        (fresh ? controller.installBuiltIn(REMOTE) : controller.ensureBuiltIn(REMOTE, REMOTE_ID)).accept(e -> {
            config.setTime("remoteVersion", BuildConfig.VERSION_CODE);
            done.accept(true);
        }, t -> {
            Log.e(MainActivity.TAG, "remote failed", t);
            done.accept(false);
        });
    }

    /** Ruft ready erst auf, wenn der Blocker aktiv ist. Ohne Blocker wird keine Seite geladen. */
    void ensure(Runnable ready, Consumer<Throwable> failed) {
        controller.list().then(list -> {
            if (list != null) for (WebExtension e : list) if (ID.equals(e.id)) return activate(e);
            return install();
        }).accept(e -> {
            if (!active(e)) {
                failed.accept(new IllegalStateException("blocker disabled"));
                return;
            }
            // onReady kann schon eine vollständigere Fassung geliefert haben.
            if (extension == null) extension = e;
            Log.i(MainActivity.TAG, "blocker ready " + e.metaData.version);
            ready.run();
            updateDaily();
        }, failed::accept);
    }

    private static boolean active(WebExtension e) { return e != null && e.metaData.enabled; }

    private GeckoResult<WebExtension> activate(WebExtension e) {
        if (active(e)) return GeckoResult.fromValue(e);
        boolean byApp = (e.metaData.disabledFlags & WebExtension.DisabledFlags.APP) != 0;
        int source = byApp ? WebExtensionController.EnableSource.APP : WebExtensionController.EnableSource.USER;
        // Bleibt er aus, etwa weil er zu alt für die Engine ist, hilft die neueste Version.
        return controller.enable(e, source).then(on -> active(on) ? GeckoResult.fromValue(on) : install());
    }

    private GeckoResult<WebExtension> install() {
        return controller.install(XPI).then(e -> {
            config.setTime("blockerUpdate", System.currentTimeMillis());
            return GeckoResult.fromValue(e);
        });
    }

    private void updateDaily() {
        long now = System.currentTimeMillis();
        if (now - config.time("blockerUpdate") < TimeUnit.DAYS.toMillis(1)) return;
        controller.update(extension).accept(e -> {
            config.setTime("blockerUpdate", now);
            if (e != null) extension = e;
        }, t -> Log.w(MainActivity.TAG, "blocker update failed", t));
    }

    String optionsPage() {
        return extension == null ? null : extension.metaData.optionsPageUrl;
    }
}
