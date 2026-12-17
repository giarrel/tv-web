package io.github.giarrel.tvweb;

import android.app.Application;
import android.content.Context;

import org.mozilla.geckoview.ContentBlocking;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoRuntimeSettings;

/** Hält die eine Browser-Engine, die es pro Prozess geben darf. */
public class App extends Application {
    private static GeckoRuntime runtime;

    static GeckoRuntime runtime(Context c) {
        if (runtime == null) {
            runtime = GeckoRuntime.create(c.getApplicationContext(), new GeckoRuntimeSettings.Builder()
                    .remoteDebuggingEnabled(BuildConfig.DEBUG)
                    .globalPrivacyControlEnabled(true)
                    // Textfelder sollen die Seite nicht vergrößern.
                    .inputAutoZoomEnabled(false)
                    // Ohne Warten auf ein zweites Tippen klickt der Mauszeiger sofort.
                    .doubleTapZoomingEnabled(false)
                    // Websites aus dem Internet sollen keine Geräte im Heimnetz ansprechen.
                    .setLnaEnabled(true)
                    .setLnaBlocking(true)
                    .preferredColorScheme(GeckoRuntimeSettings.COLOR_SCHEME_DARK)
                    .contentBlocking(new ContentBlocking.Settings.Builder()
                            .enhancedTrackingProtectionLevel(ContentBlocking.EtpLevel.DEFAULT)
                            .antiTracking(ContentBlocking.AntiTracking.DEFAULT
                                    | ContentBlocking.AntiTracking.CRYPTOMINING
                                    | ContentBlocking.AntiTracking.FINGERPRINTING)
                            .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
                            .build())
                    .build());
            // Die Engine lässt sich nicht neu starten, der Prozess schon.
            runtime.setDelegate(() -> System.exit(0));
        }
        return runtime;
    }
}
