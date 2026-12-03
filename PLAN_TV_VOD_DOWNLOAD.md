# Plan: M3U / Xtream VOD Download (`Download/Fermata/`)

## Ziel
VOD-Inhalte (Filme & Serien) aus M3U-/Xtream-Quellen im TV-Addon (`modules/tv`) direkt herunterladen können, gespeichert unter `Download/Fermata/`, sodass heruntergeladene Dateien ohne Zusatz-Berechtigungen über den `Folders`-Tab oder Dateimanager abspielbar sind.

---

## Scope (Phase 1)
- **In Scope:**
  - VOD-Filme und Serien-Episoden aus M3U / Xtream-M3U (`http://` / `https://`)
  - Einzel-Download & Abbruch über das Kontextmenü eines `TvM3uTrackItem` (sowie Abbrechen direkt in der Notification)
  - Batch-Download über Multi-Select im NavBar-Menü von `TvFragment` (sequenzielle Queue)
  - Zielordner: `Download/Fermata/` (API 29+ via `MediaStore.Downloads` mit `IS_PENDING`; API 28 Fallback auf `ExternalFilesDir`)
- **Out of Scope (Phase 1):**
  - LiveTV-Aufnahme (endloser `.ts`-Stream / `.m3u8` HLS) → bewusst ausgefiltert
  - Catchup-/Archiv-Downloads (`TvM3uArchiveItem`)
  - Download-Trigger direkt aus `FavoritesFragment` / `PlaylistsFragment` (folgt bei Bedarf in Phase 2)

---

## Architektur-Entscheidung & Live-Test-Erkenntnis (S25 / Xtream)
- **Initialer Versuch (`android.app.DownloadManager`):** Im S25-Live-Test mit Xtream-VOD (`.mkv`) fehlgeschlagen mit `status=489 / CANNOT_RESUME: Expected OK, but received partial`.
  - **Ursache:** Der Xtream-VOD-Server antwortet bereits auf einen normalen `GET` ohne `Range`-Header mit `HTTP 206 Partial Content`. Während ExoPlayer/VLC das akzeptieren, bricht Androids System-`DownloadManager` neue Downloads bei `206` hart ab.
- **Aktuelle Architektur (`HttpURLConnection` + `MediaStore.Downloads` + `TvDownloadService`):**
  - **Gekapselt hinter:** `me.aap.fermata.addon.tv.TvDownloadManager` + Foreground-Service `me.aap.fermata.addon.tv.TvDownloadService` (`foregroundServiceType="dataSync"`).
  - **Transport:** Akzeptiert sowohl `HTTP 200 OK` als auch `HTTP 206 Partial Content` (inkl. `Content-Range`-Parsing für komplette und chunked `206`-Antworten), folgt Cross-Protocol-Redirects (`http` ↔ `https`), nutzt `User-Agent` aus der M3U-Quelle und führt bei Verbindungsabbrüchen automatische `Range`-Retries durch.
  - **Sequenzielle Queue:** Lädt maximal 1 Datei gleichzeitig herunter, um Xtream-Connection-Limits bei Serien-Batch-Downloads zu schonen.
  - **Speicherung ohne Extra-Permissions:** Ab API 29 via `MediaStore.Downloads` (`RELATIVE_PATH = Download/Fermata`, `IS_PENDING = 1` während Download, `IS_PENDING = 0` erst nach Abschluss; sauberes Löschen bei Abbruch/Fehler). API 28 Fallback auf `ExternalFilesDir`.
  - **Notification & Lifecycle:** Throttled Progress-Notification (~500 ms) mit MB/Prozent-Anzeige und **Abbrechen**-Action sowie Android-15-`onTimeout`-Handling.

---

## Technische Details

### 1. VOD-Erkennung (`TvDownloadManager.isDownloadable`)
- URL wird direkt über `track.getResource().getRid()` gelesen (nicht `getLocation()`, da `getLocation()` bei VFS-Net-Resources eine `http://localhost:...`-Proxy-URL liefert).
- Schema muss `http` oder `https` sein.
- Ablehnung von Streaming-Manifesten: `.m3u8`, `.m3u`, `.mpd`, `.ism` (zusätzlicher `Content-Type`-Check für HLS beim Verbindungsaufbau).
- `.ts`: wird als Live-Stream abgelehnt, außer der Pfad enthält explizit `/movie/` oder `/series/`.
- Akzeptiert werden bekannte Media-Dateiendungen (`.mp4`, `.mkv`, `.avi`, `.mov`, `.m4v`, `.webm`, `.flv`, `.wmv`, `.mpg`, `.mpeg`, `.3gp`, `.3g2`, `.m2ts`, `.mp3`, `.m4a`, `.flac`, `.ogg`, `.aac`, `.opus`, `.wav`) oder URLs unter `/movie/` bzw. `/series/` (auch ohne Endung).

### 2. Dateiname & Datenschutz (`TvDownloadManager.buildFileName`)
- Illegale Dateizeichen (`\/:*?"<>|` + Steuerzeichen) werden bereinigt; doppelte Dateiendungen (z. B. `.mp4.mp4`) werden vermieden; max. 120 Zeichen / UTF-8-sicher unter 200 Bytes gekürzt.
- Extension aus URL-Pfad, Fallback `.mp4` bei fehlender Endung.
- Notification-Titel und Toasts verwenden ausschließlich den bereinigten Track-Namen — **niemals** die rohe URL (Schutz von Xtream-User/Passwort).

### 3. UI-Integration (`TvFragment`)
- **Kontextmenü:** `Herunterladen` bzw. `Download abbrechen` bei aktivem Download (Ressourcen/Icons über `dynCtx` für Split-APK-Kompatibilität aufgelöst).
- **NavBar-Menü (Multi-Select):** `Herunterladen` stellt alle ausgewählten VOD-Tracks in die sequenzielle Queue und zeigt eine Sammel-Meldung.
- **Duplikat-Prüfung:** Existiert eine Datei gleichen Namens bereits in `Download/Fermata/` (Check via `MediaStore.Downloads`), fragt `UiUtils.showQuestion` vor dem Start nach.

---

## Bekannte Einschränkungen (Phase 1)
1. **Xtream 1-Connection-Limit:** Gleichzeitige Wiedergabe eines Streams + paralleler VOD-Download kann je nach Provider-Account zur Unterbrechung führen (Batch-Downloads untereinander laufen bereits sequenziell).
2. **Kein Live-/HLS-DVR:** `.m3u8` und Live-`.ts` bleiben ausgefiltert.
3. **Nur TV-Tab:** Kontextmenü-Integration in `FavoritesFragment` / `PlaylistsFragment` ist nicht Teil von Phase 1.

---

## Verifikation
- Kompilierung beider Flavors + Unit Tests:
  `ANDROID_HOME=/home/oliverzein/Android/Sdk ./gradlew :tv:compileAutoDebugJavaWithJavac :tv:compileMobileDebugJavaWithJavac :tv:testAutoDebugUnitTest`
- Live-Test auf Samsung S25 (Android 15) + DHU / `Fermata FS`:
  1. Xtream-VOD-Film herunterladen (inkl. HTTP-206-Antwort) → Datei unter `Download/Fermata/` prüfen & im `Folders`-Tab abspielen.
  2. LiveTV-Sender → kein Download-Eintrag im Kontextmenü.
  3. Laufenden Download über Kontextmenü oder Notification abbrechen → `IS_PENDING`-Eintrag sauber entfernt.
  4. Multi-Select Batch-Download mehrerer Serien-Episoden (sequenziell) prüfen.
  5. Verhalten bei ausgeschaltetem Handy-Display prüfen.

---

## Live-Test-Status (Samsung Galaxy S25, Android 15)
- **Verifiziert (2026-11-21):**
  - **Abbruch-Test (`ACTION_CANCEL` über Notification):** Laufenden 10-GB-`.mkv`-Download (`Mob Land 2023.mkv`) bei ~1,0 GB abgebrochen → `TvDownloadService` FGS sauber beendet, `.pending`-Eintrag aus `/sdcard/Download/Fermata/` vollständig entfernt.
  - **Vollständiger VOD-Download & Wiedergabe:** `Bobo Siebenschläfer S1 E8.mkv` (413 MB, Xtream HTTP 206) ohne Retries/Fehler abgeschlossen, `IS_PENDING = 0` gesetzt, Umlaute im Dateinamen erhalten, FGS sauber gestoppt, lokale Wiedergabe funktioniert.
  - **Noch offen für späteren Check:** Multi-Select-Batch-Download & Test unter Android Auto / Screen-Off.

