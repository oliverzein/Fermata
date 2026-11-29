# Design-Spec: Video-Wiedergabe-UI als kompaktes Overlay

**Datum:** 2026-11-29
**Status:** Entwurf (zur Freigabe)
**Geltungsbereich:** Phone & Android Auto (`Fermata FS` nutzt dieselbe Activity-/View-Hierarchie über `MainActivityDelegate`)

---

## 1. Ziel & Motivation

Während der Vollbild-Videowiedergabe (Lokal, TV/VOD, YouTube) soll die Touch-Bedienung – insbesondere im Fahrzeug – verbessert werden, ohne das Videobild zu verdecken oder zu stauchen:

1. **Kompakte Titel-Infoleiste oben:** Aktuell belegt `VideoInfoView` durch Thumbnail (`15 %` Breite, `1:1`), mehrzeiligen Subtitle und Beschreibung sehr viel Bildschirmfläche mit opak schwarzem Hintergrund. Künftig soll nur eine einzeilige Titelzeile mit halbtransparentem dunklem Hintergrund erscheinen.
2. **Wiedergabeleiste als Overlay ohne Videostauchung:** Aktuell liegt `#body_layout` per Constraint über `#control_panel`. Beim Einblenden der Wiedergabeleiste verkleinert sich `#body_layout` und staucht das Videobild. Im Video-Modus soll `#control_panel` stattdessen als halbtransparentes Overlay über dem unteren Videobereich schweben.
3. **Große Overlay-Buttons in der Videomitte (`RW` – `Play/Pause` – `FF`):** Die kleinen Vor-/Zurückspul-Buttons im unteren `ControlPanelView` sind während der Fahrt schwer zu treffen. Große zentrierte Overlay-Buttons direkt im Video sollen bequemes Tippen ermöglichen, während `ControlPanelView` selbst in seiner Größe unverändert bleibt.

## 2. Nicht-Ziele & Anti-Ziele

- **Nicht-Ziel:** Änderung der Größe, Button-Anordnung oder des Dock-Verhaltens von `ControlPanelView` im normalen Listen-/Audio-Modus.
- **Nicht-Ziel:** Änderung der nativen YouTube-HTML-Controls (wenn `youtubePlayerControls()` ohne Fullscreen aktiv ist).
- **Anti-Ziel:** Keine Überdeckung der Medienliste durch `ControlPanelView` im Browse-/Audio-Modus (`!isVideoMode()`).
- **Anti-Ziel:** Keine `getChildAt(index)`-Regressionen in `VideoView` / `YoutubeVideoView` oder Bruch von `SubtitleSurface` / `TextClock`.

## 3. Rahmenbedingungen im Codebase

- `MainActivityDelegate.setVideoMode(boolean videoMode, @Nullable VideoView v)` ist der zentrale Umschaltpunkt für Lokal/TV (`BodyLayout.Mode.VIDEO` / `BOTH`), YouTube-Fullscreen (`YoutubeChromeClient`) und Web-Fullscreen (`FermataChromeClient`).
- `YoutubeVideoView` erbt von `VideoView`; beide teilen sich `VideoInfoView`, Touch-Erkennung (`ControlPanelView.onVideoViewTouch`) und `HideTimer`.
- `VideoView` nutzt bisher Positionsindizes (`getChildAt(2)` bzw. `getChildAt(1)` in `YoutubeVideoView`, `getChildCount() - 1` für `TextClock`).
- `FermataServiceUiBinder` blendet `rwButton`/`ffButton` bei nicht-spulbaren Streams (`!eng.canSeek()`, z. B. Live-TV) aus und steuert über `selected`/`activated` am `play_pause`-Selector (`play`, `pause`, `stop`).

## 4. Betrachtete Ansätze & Architekturentscheidung

### 4.1 Positionierung von `ControlPanelView` (1B)
- **Option A:** `#body_layout` dauerhaft bis `@id/nav_bar` / `parent` spannen und `#control_panel` immer als Overlay führen.
  - *Nachteil:* Verdeckt im Listen- und Audio-Modus die untersten Listeneinträge.
- **Option B (gewählt):** In `MainActivityDelegate.setVideoMode(videoMode, v)` die Bottom-Constraint von `#body_layout` dynamisch umschalten (`@id/nav_bar` bzw. `PARENT_ID` im Video-Modus; `@id/control_panel` im Normalmodus).
  - *Vorteil:* Listen-/Audio-Modus bleibt unverändert; im Video-Modus (inkl. YouTube-Fullscreen) ändert sich die Höhe von `#body_layout` beim Ein-/Ausblenden von `#control_panel` nicht mehr.

### 4.2 Platzierung der großen Overlay-Buttons (2)
- **Option A:** Overlay in `main_activity*.xml` über `#body_layout` legen.
  - *Nachteil:* Im Split-Modus (`BodyLayout.Mode.BOTH`) wären die Buttons über Liste + Video statt mittig auf dem Video positioniert.
- **Option B (gewählt):** Overlay direkt in `VideoView` (und damit automatisch auch in `YoutubeVideoView` aktiv) einbauen; Zugriff auf `VideoInfoView`, Overlay-Container und `TextClock` über explizite View-Felder statt `getChildAt(...)`-Indizes.
  - *Vorteil:* Exakt auf den Videobereich zentriert (Lokal, TV/VOD, YouTube-Fullscreen) und konsistent über `ControlPanelView` + `HideTimer` gesteuert.

## 5. Komponentendesign

### 5.1 Infoleiste oben (`VideoInfoView` / `video_info_layout.xml`)
- **Layout:** `media_item_icon`, `media_item_subtitle`, `media_item_dsc` und `vinfo_guideline` werden aus `video_info_layout.xml` entfernt (bzw. dauerhaft `GONE`, falls Getter als No-Op erhalten bleiben sollen – bevorzugt sauberes Entfernen ungenutzter Views und Anpassen von `VideoInfoView`).
- **Titel:** `media_item_title` spannt über die volle Breite (`startToStart="parent"`, `endToEnd="parent"`), einzeilig (`singleLine="true"`, `maxLines="1"`, `ellipsize="marquee"`, `setSelected(true)` bei `VISIBLE` falls nötig für Marquee), kompaktes Padding (`6dp–8dp` horizontal, `4dp–6dp` vertikal).
- **Hintergrund:** Halbtransparentes Dunkel (`#99000000`) statt `Color.BLACK`.
- **Datenbindung:** `VideoInfoView.setDescription` / `setMetadata` / `onPlayableChanged` setzen ausschließlich den Titel (Fallback `item.getName()`). `StreamEngine` kann weiter unverändert `vi.onPlayableChanged` / `vi.setDescription` aufrufen.

### 5.2 Wiedergabeleiste als Video-Overlay (`main_activity*.xml`, `MainActivityDelegate`, `ControlPanelView`)
- **Layouts (`main_activity.xml`, `main_activity_left.xml`, `main_activity_right.xml`):** `#control_panel` erhält `android:elevation="8dp"` (unterhalb/gleich `floating_button` und `control_menu` mit `10dp`, die im XML danach stehen und somit darüber bleiben).
- **`MainActivityDelegate.setVideoMode(boolean videoMode, @Nullable VideoView v)`:**
  - Bei `videoMode == true`: Bottom-Constraint von `#body_layout` per `ConstraintLayout.LayoutParams` auf `R.id.nav_bar` (Bottom-NavBar in `main_activity.xml`) bzw. `PARENT_ID` (`main_activity_left.xml` / `main_activity_right.xml`) setzen; `bottomToTop` / `bottomToBottom` entsprechend umschalten.
  - Bei `videoMode == false`: Bottom-Constraint von `#body_layout` wieder auf `R.id.control_panel` setzen (`bottomToTop = R.id.control_panel`, `bottomToBottom = UNSET`).
  - Hinweis für `BodyLayout.Mode.BOTH`: Falls im Split-Modus gewünscht ist, dass `#control_panel` die Liste nicht überlappt, kann die Overlay-Constraint optional auf `!isBothMode()` begrenzt werden; im Vollbild-Video (`Mode.VIDEO` sowie YouTube/Web-Fullscreen) ist das Overlay aktiv.
- **`ControlPanelView`:**
  - Speichert die normale Hintergrundfarbe aus `R.styleable.ControlPanelView_android_colorBackground` (`defaultBgColor`).
  - `enableVideoMode`: setzt halbtransparenten dunklen Hintergrund (`#99000000`).
  - `disableVideoMode`: stellt `defaultBgColor` wieder her.

### 5.3 Große Video-Overlay-Buttons (`RW` – `Play/Pause` – `FF`)
- **UI-Struktur in `VideoView`:**
  - Neues Overlay-Container-Layout (`video_overlay_controls.xml`, horizontal zentriertes `LinearLayout`, `Gravity.CENTER`, initial `GONE`), eingefügt in `VideoView.init` und `YoutubeVideoView.init` über `addOverlayControls(context)`.
  - Drei runde/abgerundete halbtransparente Buttons (`#99000000` mit Focus-/Ripple-Feedback für Touch & D-Pad), jeweils groß dimensioniert (z. B. `72dp × 72dp`, Icon-Padding ~`16dp`, Abstand `24dp–32dp` zwischen den Buttons):
    1. **Zurückspulen (`@drawable/rw`):** Klick -> `binder.onRwFfButtonClick(false)`, Langdruck -> `binder.onRwFfButtonLongClick(false)`.
    2. **Play / Pause (`@drawable/play_pause`):** Klick -> `binder.onPlayPauseButtonClick()`, Langdruck -> `binder.onPlayPauseButtonLongClick()`. Status (`selected` / `activated`) synchronisiert über `PlaybackStateCompat` + `eng.canPause()`, sodass Play/Pause/Stop immer identisch zu `#control_play_pause` im `ControlPanelView` ist.
    3. **Vorspulen (`@drawable/ff`):** Klick -> `binder.onRwFfButtonClick(true)`, Langdruck -> `binder.onRwFfButtonLongClick(true)`.
- **Sichtbarkeits- & Timer-Logik:**
  - `VideoView.getVideoInfoView()`, `getOverlayControlsView()` und `setClockPos()` nutzen direkte Feldreferenzen statt `getChildAt(...)`.
  - Beim Einblenden durch `ControlPanelView` (`enableVideoMode` bei `delay > 0`, `onTouch`, `onVideoSeek`):
    - Overlay-Container wird synchron mit `#control_panel`, `VideoInfoView` und `FloatingButton` eingeblendet und über `HideTimer` wieder ausgeblendet.
    - Bei `onVideoSeek()` (Swipe-/D-Pad-Seek) bleibt das Verhalten konsistent: entweder nur `#control_panel` + Info oder mit Overlay-Buttons. Standardmäßig steuert `HideTimer` alle eingeblendeten Views gemeinsam.
    - Prüfung von `eng.canSeek()` beim Anzeigen: wenn `!eng.canSeek()` (z. B. Live-TV), bleiben `RW` und `FF` auf `GONE`, nur der mittige `Play/Pause`-Button (bzw. Stop bei `!eng.canPause()`) bleibt sichtbar.
    - Beim Antippen oder Langdrücken eines Overlay-Buttons wird `controlPanel.resetHideTimer()` aufgerufen, damit das Overlay nicht während der Bedienung verschwindet.

## 6. Verifikation

- **Build-Check:** `./gradlew :fermata:compileAutoDebugJavaWithJavac :fermata:compileMobileDebugJavaWithJavac` (bzw. vollständiger Debug-Build).
- **Manuelle Tests (Phone & Android Auto / `Fermata FS`):**
  1. Lokales Video, TV-VOD (`canSeek() == true`), Live-TV (`canSeek() == false`) und YouTube-Fullscreen:
     - Antippen blendet oben kompakte einzeilige Titelzeile, mittig `RW` / `Play-Pause` / `FF` (bei Live-TV nur `Play-Pause/Stop`) und unten `ControlPanelView` als halbtransparentes Overlay ein.
     - Das Videobild springt oder staucht nicht beim Ein-/Ausblenden.
     - Nach Ablauf des Touch-Timers verschwinden alle Overlays gemeinsam; Antippen der Overlay-Buttons hält das Overlay offen.
     - Kurzdruck und Langdruck auf `RW`/`FF` spulen korrekt; `Play/Pause`-Icon spiegelt Play/Pause/Stop exakt wider.
  2. Rückkehr in Listen-/Audio-Modus:
     - `#control_panel` dockt wieder regulär unter `#body_layout` an, Standard-Hintergrundfarbe ist wieder aktiv, Listeneinträge werden nicht verdeckt.
