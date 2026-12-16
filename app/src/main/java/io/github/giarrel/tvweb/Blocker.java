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
                    WebExtension ext, String[] permissions,
                    String[] origins, String[] data) {
                return GeckoResult.fromValue(
                        new WebExtension.PermissionPromptResponse(ID.equals(ext.id), false, false));
            }

            @Override
            public GeckoResult<AllowOrDeny> onUpdatePrompt(
                    WebExtension ext, String[] permissions,
                    String[] origins, String[] data) {
                return ID.equals(ext.id) ? GeckoResult.allow() : GeckoResult.deny();
            }
        });
    }

    /** Ruft ready erst auf, wenn der Blocker aktiv ist. Ohne Blocker wird keine Seite geladen. */
    void ensure(Runnable ready, Consumer<Throwable> failed) {
        controller.list().accept(list -> {
            WebExtension found = null;
            if (list != null) for (WebExtension e : list) if (ID.equals(e.id)) found = e;
            if (found == null) {
                controller.install(XPI).accept(e -> {
                    config.setTime("blockerUpdate", System.currentTimeMillis());
                    activated(e, ready);
                }, failed::accept);
            } else if (!found.metaData.enabled) {
                controller.enable(found, WebExtensionController.EnableSource.USER)
                        .accept(e -> activated(e, ready), failed::accept);
            } else {
                activated(found, ready);
                updateDaily();
            }
        }, failed::accept);
    }

    private void activated(WebExtension e, Runnable ready) {
        extension = e;
        Log.i(MainActivity.TAG, "blocker ready " + (e == null ? "?" : e.metaData.version));
        ready.run();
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
