package io.github.giarrel.tvweb;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;

import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoSession;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/** Dialoge, die eine Website öffnet: Hinweise, Eingaben, Auswahllisten und Anmeldung. */
final class Prompts implements GeckoSession.PromptDelegate {
    private final Activity activity;
    private final Set<AlertDialog> open = new HashSet<>();

    Prompts(Activity activity) { this.activity = activity; }

    /** Schließt der Nutzer den Dialog ohne Auswahl, gilt die Abfrage als abgebrochen. */
    private GeckoResult<PromptResponse> show(
            AlertDialog.Builder builder, BasePrompt prompt, GeckoResult<PromptResponse> result) {
        if (activity.isFinishing() || activity.isDestroyed()) return GeckoResult.fromValue(prompt.dismiss());
        AlertDialog dialog = builder.create();
        dialog.setOnDismissListener(d -> {
            open.remove(dialog);
            complete(prompt, result, prompt::dismiss);
        });
        // Die Website kann ihre Abfrage selbst zurückziehen, etwa beim Seitenwechsel.
        prompt.setDelegate(new PromptInstanceDelegate() {
            @Override
            public void onPromptDismiss(BasePrompt p) { dialog.dismiss(); }
        });
        open.add(dialog);
        dialog.show();
        return result;
    }

    /** Eine Abfrage darf nur einmal beantwortet werden, auch bei doppeltem Tastendruck. */
    private static void complete(
            BasePrompt prompt, GeckoResult<PromptResponse> result, Supplier<PromptResponse> answer) {
        if (!prompt.isComplete()) result.complete(answer.get());
    }

    void close() {
        for (AlertDialog d : new ArrayList<>(open)) d.dismiss();
    }

    private AlertDialog.Builder dialog(String title, String message) {
        return new AlertDialog.Builder(activity).setTitle(title).setMessage(message);
    }

    @Override
    public GeckoResult<PromptResponse> onAlertPrompt(GeckoSession s, AlertPrompt p) {
        return show(dialog(p.title, p.message).setPositiveButton(R.string.ok, null), p, new GeckoResult<>());
    }

    @Override
    public GeckoResult<PromptResponse> onButtonPrompt(GeckoSession s, ButtonPrompt p) {
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        return show(dialog(p.title, p.message)
                .setPositiveButton(R.string.ok,
                        (d, w) -> complete(p, result, () -> p.confirm(ButtonPrompt.Type.POSITIVE)))
                .setNegativeButton(R.string.cancel,
                        (d, w) -> complete(p, result, () -> p.confirm(ButtonPrompt.Type.NEGATIVE))), p, result);
    }

    @Override
    public GeckoResult<PromptResponse> onTextPrompt(GeckoSession s, TextPrompt p) {
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        EditText input = new EditText(activity);
        input.setSingleLine();
        input.setText(p.defaultValue);
        return show(dialog(p.title, p.message).setView(input)
                .setPositiveButton(R.string.ok,
                        (d, w) -> complete(p, result, () -> p.confirm(input.getText().toString())))
                .setNegativeButton(R.string.cancel, null), p, result);
    }

    @Override
    public GeckoResult<PromptResponse> onAuthPrompt(GeckoSession s, AuthPrompt p) {
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        boolean onlyPassword = (p.authOptions.flags & AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD) != 0;
        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        EditText user = new EditText(activity);
        user.setSingleLine();
        user.setHint(R.string.username);
        EditText password = new EditText(activity);
        password.setHint(R.string.password);
        password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        if (!onlyPassword) form.addView(user);
        form.addView(password);
        return show(dialog(p.title, p.message).setView(form)
                .setPositiveButton(R.string.ok, (d, w) -> {
                    String pass = password.getText().toString();
                    complete(p, result, () -> onlyPassword
                            ? p.confirm(pass) : p.confirm(user.getText().toString(), pass));
                })
                .setNegativeButton(R.string.cancel, null), p, result);
    }

    @Override
    public GeckoResult<PromptResponse> onChoicePrompt(GeckoSession s, ChoicePrompt p) {
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        List<ChoicePrompt.Choice> choices = new ArrayList<>();
        flatten(p.choices, choices);
        CharSequence[] labels = new CharSequence[choices.size()];
        boolean[] checked = new boolean[labels.length];
        int selected = -1;
        for (int i = 0; i < labels.length; i++) {
            labels[i] = choices.get(i).label;
            checked[i] = choices.get(i).selected;
            if (checked[i]) selected = i;
        }
        AlertDialog.Builder b = new AlertDialog.Builder(activity).setTitle(p.title);
        if (p.type == ChoicePrompt.Type.MULTIPLE) {
            b.setMultiChoiceItems(labels, checked, (d, i, on) -> checked[i] = on)
                    .setPositiveButton(R.string.ok, (d, w) -> {
                        List<String> ids = new ArrayList<>();
                        for (int i = 0; i < checked.length; i++) if (checked[i]) ids.add(choices.get(i).id);
                        complete(p, result, () -> p.confirm(ids.toArray(new String[0])));
                    });
        } else {
            b.setSingleChoiceItems(labels, selected, (d, i) -> {
                complete(p, result, () -> p.confirm(choices.get(i).id));
                d.dismiss();
            });
        }
        return show(b, p, result);
    }

    private static void flatten(ChoicePrompt.Choice[] from, List<ChoicePrompt.Choice> to) {
        for (ChoicePrompt.Choice c : from) {
            if (c.separator || c.disabled) continue;
            if (c.items != null) flatten(c.items, to);
            else to.add(c);
        }
    }

    @Override
    public GeckoResult<PromptResponse> onBeforeUnloadPrompt(
            GeckoSession s, BeforeUnloadPrompt p) {
        return GeckoResult.fromValue(p.confirm(AllowOrDeny.ALLOW));
    }

    @Override
    public GeckoResult<PromptResponse> onPopupPrompt(GeckoSession s, PopupPrompt p) {
        return GeckoResult.fromValue(p.confirm(AllowOrDeny.DENY));
    }

    @Override
    public GeckoResult<PromptResponse> onRedirectPrompt(GeckoSession s, RedirectPrompt p) {
        return GeckoResult.fromValue(p.confirm(AllowOrDeny.DENY));
    }
}
