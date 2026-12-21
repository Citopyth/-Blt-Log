# Blt-Logger

Bluetooth-Logger und -Wächter für Android: erkennt fremde Verbindungen und Kopplungen, warnt laut bei Eingabegeräten (Tastatur/Maus können dein Handy fernsteuern) und stellt mit einer **echten Bluetooth-Falle** fest, wer in deiner Nähe gezielt nach verwundbaren Geräten sucht. Alles lokal, **ohne Internet-Berechtigung**.

## Funktionen

| Bereich | Was passiert |
|---|---|
| 🛡️ **Schutz** | Status, Wächter-Schalter, Sirene, Testalarm und ein Schutz-Check (Berechtigungen, Sichtbarkeit, gekoppelte Geräte, Eingabegeräte, Akku-Optimierung, USB-/WLAN-Debugging, NFC, Patch-Stand) mit Sofort-Buttons |
| 📱 **Geräte** | Jedes Gerät, das sich verbunden, gekoppelt oder die Falle berührt hat. Einstufung vertraut / unbekannt / blockiert, Hersteller (offline), Fallen-Treffer |
| 🪤 **Falle** | BLE-Köder (GATT-Server mit Nordic-UART-, Akku- und Geräteinfo-Dienst) und Classic-Köder (offener serieller Port per RFCOMM/SPP). Protokolliert Verbindungen, Lese- und Schreibzugriffe samt mitgeschickter Daten |
| 📡 **Radar** | Geräte in der Nähe (BLE + Classic) mit geglättetem Signal und Heiß/Kalt-Suche |
| 📜 **Log** | Alle Ereignisse, Filter „nur verdächtig“, Teilen, Leeren |

## Wie die Falle arbeitet

- Das Handy sendet ein verbindbares BLE-Signal mit einem Ködernamen (Standard: „SmartLock S2“) und bietet Dienste an, nach denen Scanner und Angriffswerkzeuge suchen. Normale Geräte verbinden sich damit nicht von selbst.
- **Treffer-Stufen:** Liest oder beschreibt jemand den UART-Köder oder öffnet den seriellen Port, gibt es Sirenen-Alarm. Eine reine BLE-Verbindung eines unbekannten Geräts löst nur eine Warnung aus. Vertraute und gekoppelte Geräte werden ignoriert, denn Android leitet jede LE-Verbindung durch jeden GATT-Server, zum Beispiel auch die deiner Smartwatch.
- **Nichts wird ausgeführt:** Lesezugriffe bekommen feste Dummy-Werte, Schreibzugriffe werden nur protokolliert (max. 1 KB pro Besuch).
- **Ködername:** Auf Wunsch heißt dein Handy, solange die Falle scharf ist, wie der Köder. Der echte Name wird beim Entschärfen, nach einem Absturz und nach einem Neustart zurückgesetzt.
- **Grenzen:** Angreifer nutzen oft wechselnde Zufallsadressen, eine Adresse identifiziert also keine Person. Die Falle sammelt Hinweise, sie wehrt nichts aktiv ab.

## Zuverlässigkeit

- Verbindungen (ACL) werden über einen Manifest-Empfänger erfasst, also auch bei geschlossener App.
- Ein Vordergrunddienst (Typ `connectedDevice`) empfängt Kopplungen, Kopplungsanfragen und Bluetooth an/aus und hält die Falle am Leben. Er startet nach Neustart und App-Update automatisch.
- Ein Watchdog prüft alle ~15 Minuten, ob der Wächter läuft, und startet ihn neu. Android erlaubt das aus dem Hintergrund nur, wenn die Akku-Optimierung für die App aus ist; sonst erscheint „Tippen zum Neustart“.
- Kopplungen, die passiert sind, während der Wächter nicht lief, werden beim nächsten Start über einen Vergleich mit der gespeicherten Kopplungsliste erkannt.
- Daten werden atomar gespeichert: Ein Absturz beim Schreiben zerstört die Gerätedatei nicht.

## Bauen und Signieren

GitHub Actions testet, baut eine Release-APK, prüft den Signaturschlüssel gegen den hinterlegten Fingerabdruck und veröffentlicht sie als Release:

`https://github.com/Citopyth/-Blt-Log/releases/latest/download/Blt-Logger.apk`

Signiert wird mit einem **festen Schlüssel** aus den Repository-Secrets, damit jede neue Version über die alte installiert werden kann:

| Secret | Inhalt |
|---|---|
| `BTW_KEYSTORE_BASE64` | Keystore (PKCS12), base64-kodiert |
| `BTW_KEYSTORE_PASSWORD` | Keystore-Passwort |
| `BTW_KEY_ALIAS` | `btwaechter` |
| `BTW_KEY_PASSWORD` | Schlüssel-Passwort |

**Den Keystore und das Passwort sicher aufbewahren** (z. B. im Passwort-Manager). Geht er verloren, lässt sich die installierte App nicht mehr aktualisieren, nur noch neu installieren.

Lokal: `./gradlew testDebugUnitTest assembleDebug` (ohne Secrets wird mit dem Debug-Schlüssel signiert).

## Herstellerdaten

`app/src/main/assets/oui.tsv` wird mit `tools/make_oui.py` aus dem npm-Paket [oui-data](https://www.npmjs.com/package/oui-data) (IEEE-MA-L-Register, BSD-2-Clause, siehe `assets/licenses/`) erzeugt.

## iPhone-Version (`ios/`)

SwiftUI-App mit dem, was iOS erlaubt: **BLE-Falle, Radar und Logbuch**. iOS gibt Apps keinen Zugriff auf Verbindungen oder Kopplungen des eigenen iPhones, auf MAC-Adressen oder auf Classic Bluetooth. Den Wächter, die Classic-Falle und den Schutz-Check gibt es dort deshalb nicht.

| | Android | iPhone |
|---|---|---|
| BLE-Falle (Nordic-UART-Köder) | ✅ | ✅ – Ködername nur mit offener App; im Hintergrund bleibt die Falle erreichbar, ist aber für Nicht-Apple-Scanner kaum sichtbar |
| Classic-Falle (serieller Port) | ✅ | ❌ |
| Wächter für Verbindungen/Kopplungen, Schutz-Check | ✅ | ❌ |
| Radar | ✅ BLE + Classic | ✅ nur BLE |
| Hersteller | über MAC (IEEE) | über die mitgesendete Hersteller-ID (Bluetooth SIG) |

- `ios/BltCore`: reine Logik als Swift-Paket (Modelle, Bewertung, RSSI, Herstellertabelle, Speicherformat), getestet mit `swift test` – auch unter Linux.
- `ios/BltLogger`: App (SwiftUI, CoreBluetooth, lokale Benachrichtigungen mit „Vertrauen“/„Blockieren“).
- `ios/project.yml`: Projektbeschreibung für [XcodeGen](https://github.com/yonaskolb/XcodeGen); `cd ios && xcodegen generate` erzeugt das Xcode-Projekt.
- CI (`.github/workflows/ios.yml`, macOS): Logik-Tests, Simulator-Build und eine **unsignierte** `.ipa`, immer unter demselben Link:
  `https://github.com/Citopyth/-Blt-Log/releases/download/ios-latest/Blt-Logger-iOS.ipa`
  Zum Installieren muss sie mit einer Apple-ID signiert werden. Empfohlen: **SideStore** (einmalig mit Computer einrichten, danach Verlängern alle 7 Tage direkt am iPhone).
- **SideStore-Quelle** (zeigt Updates mit Update-Knopf an), in Safari öffnen:
  `sidestore://source?url=https://github.com/Citopyth/-Blt-Log/releases/download/ios-latest/source.json`
- **Direkt installieren** mit SideStore:
  `sidestore://install?url=https://github.com/Citopyth/-Blt-Log/releases/download/ios-latest/Blt-Logger-iOS.ipa`
- Die Quelle erzeugt `tools/make_altsource.py` aus der fertig gebauten App (Format: [AltStore „Make a Source“](https://faq.altstore.io/developers/make-a-source)); die Build-Nummer ist die Laufnummer des Workflows.

Herstellertabelle: `ios/BltCore/Sources/BltCore/Resources/companies.tsv`, erzeugt mit `tools/make_companies.py` aus dem PyPI-Paket [bluetooth-numbers](https://pypi.org/project/bluetooth-numbers/) (MIT, Daten der Bluetooth SIG).
