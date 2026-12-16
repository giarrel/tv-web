package io.github.giarrel.tvweb;

import android.app.Activity;
import android.os.Bundle;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.Switch;
import android.widget.TextView;

/** Einstellungen: Adresse der Website und zwei Schalter. */
public class SetupActivity extends Activity {
    private Config config;
    private EditText url;
    private Switch desktop, guard;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.setup);
        config = new Config(this);
        url = findViewById(R.id.url);
        desktop = findViewById(R.id.desktop);
        guard = findViewById(R.id.guard);
        if (state == null) {
            url.setText(config.url());
            desktop.setChecked(config.desktop());
            guard.setChecked(config.guard());
        }
        url.setOnEditorActionListener((v, action, e) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            save();
            return true;
        });
        findViewById(R.id.save).setOnClickListener(v -> save());
        ((TextView) findViewById(R.id.version)).setText("Version " + BuildConfig.VERSION_NAME);
    }

    private void save() {
        String address = Domains.normalize(url.getText().toString());
        if (address == null) {
            url.setError(getString(R.string.setup_invalid));
            url.requestFocus();
            return;
        }
        config.save(address, desktop.isChecked(), guard.isChecked());
        finish();
    }

    @Override
    public void onBackPressed() {
        // Ohne Adresse gibt es nichts anzuzeigen, dann die App ganz verlassen.
        if (config.url() == null) finishAffinity();
        else super.onBackPressed();
    }
}
