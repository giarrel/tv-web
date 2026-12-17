# TV Web

Zeigt eine Website als eigene App auf Android TV, mit uBlock Origin als Werbeblocker.
Gebaut für die Nvidia Shield TV Pro (64 Bit).

## Installieren

Die neueste APK liegt unter
`https://github.com/giarrel/tv-web/releases/latest/download/tv-web.apk`.

- Auf der Shield zum Beispiel mit der App „Downloader“ öffnen, oder
- vom PC: `adb connect <IP der Shield>` und `adb install tv-web.apk`.

Danach auf der Shield wieder ausschalten: Netzwerk-Debugging und bei „Downloader“ die Erlaubnis, Apps zu
installieren. TV Web braucht nur seine eigene Erlaubnis für Updates.

Echt ist die APK, wenn `apksigner verify --print-certs tv-web.apk` diesen SHA-256-Wert zeigt:
`e93e609ef474863a32320d361223bce4ab6450e2ce390671fe22df7b423671c4`

Beim ersten Start fragt die App nach der Website. Ändern lässt sie sich jederzeit über das Menü.
Soll eine Adresse fest eingebaut sein, `default_url` in `app/src/main/res/values/strings.xml` setzen.

## Bedienung

| Taste | Wirkung |
|---|---|
| Steuerkreuz | springt zum nächsten Link, Knopf oder Feld und scrollt die Seite |
| OK | Klick, im Textfeld Bildschirmtastatur |
| Zurück | Vollbild verlassen, dann eine Seite zurück, dann Menü |
| Zurück gedrückt halten | Menü |
| Play/Pause, Vor- und Zurückspulen | steuern das Video |

Im Vollbild spulen links und rechts, OK hält an, hoch und runter wählen die Knöpfe des Players.
Lässt sich etwas auf einer Seite nicht auswählen: Menü, „Mauszeiger einschalten“.

## Wartung

| Was | Wer kümmert sich |
|---|---|
| Filterlisten | uBlock Origin selbst |
| uBlock Origin | die App, täglich aus Mozillas Add-on-Verzeichnis |
| Browser-Engine (GeckoView) | GitHub Actions, etwa einmal im Monat |
| Update auf der Shield | die App bietet es an, einmal bestätigen |

Jede neue Version muss vorher auf einem virtuellen Android TV starten, Werbung blocken und sich
bedienen lassen (`scripts/smoke-test.sh`). Klappt das nicht, erscheint sie nicht, GitHub schickt eine
E-Mail, und die installierte Version läuft weiter. Eine Woche später folgt der nächste Versuch.

Von Hand nötig wird es voraussichtlich nur, wenn eine neue Engine ein neueres Android-Gradle-Plugin
(`build.gradle`) oder ein neueres Android als das der Shield verlangt.

Von Hand auslösen: `gh workflow run release.yml`.

## Entwickeln

GeckoView ist die einzige Abhängigkeit der App. JDK, Gradle und Android SDK liegen auf dem
Entwicklungs-PC unter `.toolchain/` (nicht im Repo). In Git Bash:

```sh
export JAVA_HOME="$(cygpath -w .toolchain/jdk/jdk-*)" ANDROID_HOME="$(cygpath -w "$PWD/.toolchain/sdk")"
./gradlew testDebugUnitTest assembleRelease
```

| Datei | Aufgabe |
|---|---|
| `MainActivity` | Browser, Fernbedienung, Menü, Schutz vor Pop-ups und fremden Seiten |
| `Blocker` | uBlock Origin installieren und aktualisieren |
| `assets/remote` | Sprung von Link zu Link, läuft als Erweiterung in jeder Seite |
| `CursorView` | Mauszeiger |
| `Prompts` | Dialoge der Website |
| `Updater`, `InstallReceiver` | App-Updates aus den GitHub-Releases |
| `SetupActivity`, `Config` | Einstellungen |

**`.signing/` sichern:** Der Schlüssel darin signiert die App. Geht er verloren, lassen sich
vorhandene Installationen nicht mehr aktualisieren, nur neu installieren. Er gehört nie ins Repo.
Zum Veröffentlichen reicht die Kopie in den GitHub-Secrets. Nach dem Sichern, etwa im Passwortmanager,
kann der Ordner vom PC gelöscht werden.
