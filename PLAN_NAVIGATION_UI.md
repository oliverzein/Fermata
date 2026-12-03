# Plan: Fermata-Auto-UI über Android Auto `NAVIGATION` (Fullscreen ohne Handy-Display)

## Ziel
Die native Fermata-Auto-UI (`MainActivityDelegate`) soll in Android Auto als **`CarAppService` (`androidx.car.app.category.NAVIGATION` + `NavigationTemplate`)** laufen, damit:
1. Auf Widescreen-Headunits (z. B. BMW iX1) der **volle Bildschirm** genutzt wird statt des 2/3-Splits von `CarActivityService` (`CATEGORY_PROJECTION`).
2. Das **Handy-Display ausgeschaltet/gesperrt bleiben** kann (kein `MediaProjection`-Screen-Mirroring nötig).

---

## Verifizierte Vorab-Tests (Samsung Galaxy S25 / SM-S931B, Android 15)

| Variante | Ansatz | Ergebnis auf S25 |
|---|---|---|
| **A** | `MainActivity` per `ActivityOptions.setLaunchDisplayId()` auf privatem `VirtualDisplay` | **Fehlgeschlagen:** `SecurityException: Permission Denial ... with launchDisplayId` (`SafeActivityOptions.checkPermissions`). |
| **B** | `android.app.Presentation` auf privatem `VirtualDisplay` (`OWN_CONTENT_ONLY \| PRESENTATION`) | **Funktioniert:** Rendert Frames ohne `MediaProjection`, `decorView.dispatchTouchEvent()` funktioniert in-process, läuft bei `interactive=false` (Display aus) weiter. |

---

## Bestehende Ausgangslage in Fermata
- `fermata/src/auto/AndroidManifest.xml` enthält bereits:
  - `CarService` (`CarActivityService`, `CATEGORY_PROJECTION`) → „Fermata Auto“ (2/3-Split)
  - `MirrorService` (`CarActivityService`, `CATEGORY_PROJECTION`) → „Fermata Mirror“
  - `MirrorServiceFS` (`CarAppService`, `androidx.car.app.category.NAVIGATION` + `NavigationTemplate`) → „FS Fermata Mirror“ (Mirroring über `MediaProjection`)
- `depends/utils/.../AppActivity.java` abstrahiert die Activity-Abhängigkeiten auf 18 Methoden.
- `MainCarActivity.java` nutzt bereits `MainActivityDelegate(this, binder)` ohne `FragmentActivity`-Vererbung.

---

## Umsetzungsplan (Variante B)

### 1. `FermataPresentation` (`fermata/src/auto/java/me/aap/fermata/auto/FermataPresentation.java`)
- Erbt von `android.app.Presentation` (`Dialog`, **kein** `Context` / `AppCompatDialog`) und implementiert `FermataActivity` (`AppActivity`).
- **Context, Theme & AppCompat:**
  - `MainActivityDelegate.attachBaseContext(...)` auf den Basis-Context anwenden.
  - Theme **vor** Konstruktion per `ContextThemeWrapper` bzw. `Presentation(ctx, display, themeResId)` setzen (`Dialog` hat kein `setTheme(int)`).
  - `AppCompatViewInflater` / `LayoutInflaterCompat.setFactory2` prüfen bzw. anhängen, damit XML-Standard-Tags (`<TextView>`, `<ImageView>`) ihre `app:`-Attribute (`app:tint`, `app:srcCompat`) behalten.
  - `isCarActivity()` gibt `true` zurück.
- **Window-Token aus Service-Context:**
  - Da `CarAppFSService` ein `Service` ist (kein Activity-Window-Token), `presentation.show()` gegen `WindowManager.BadTokenException` absichern (ggf. `TYPE_APPLICATION_OVERLAY` über vorhandenes `SYSTEM_ALERT_WINDOW` oder Display-Window-Context).
- **Delegate-Lookup & Initialisierung:**
  - Verbindet sich über `FermataMediaServiceConnection.connect(ctx)` (wie `MainCarActivity`) und erstellt `MainActivityDelegate(this, connection.createBinder())`.
  - `ActivityDelegate.setContextToDelegate(ctx -> d)` beim Create setzen und beim Destroy auf `null` räumen (zwingend, da `Presentation` kein `Context` ist und `ctx instanceof AppActivity` in `ActivityDelegate.getActivityDelegate()` sonst fehlschlägt).
  - Hinweis: `MainActivityDelegate.onActivityCreate()` erstellt `PendingIntent.getActivity(ctx, 0, new Intent(ctx, a.getClass()), ...)` — da `FermataPresentation` keine `Activity` ist, ggf. auf `MainActivity.class` absichern.
- **Fragment-Host (`androidx.fragment:1.9.0`):**
  - `FragmentController.createController(new FragmentHostCallback<>(ctx, handler, 0))` (public-Konstruktor vorhanden; Fermata-Fragments nutzen `ActivityDelegate.get(ctx)` statt `requireActivity()`).
  - `controller.attachHost(null)` **vor** `dispatchCreate()` aufrufen.
  - Im Callback überschreiben: `onFindViewById(id)` → `FermataPresentation.this.findViewById(id)`, `onHasView()` → `getWindow() != null`, `onGetLayoutInflater()` → `getLayoutInflater().cloneInContext(getContext())`.
  - Lifecycle-Methoden weiterleiten: `dispatchCreate()`, `dispatchActivityCreated()`, `dispatchStart()`, `dispatchResume()`, `dispatchPause()`, `dispatchStop()`, `dispatchDestroy()`.
- **`AppActivity`-Stubs:**
  - `startActivity(intent, options)` mit `FLAG_ACTIVITY_NEW_TASK` (Service-Context), `getIntent()` null-safe, `checkPermissions(...)` / `startActivityForResult(...)` wie in `MainCarActivity` (`failed(UnsupportedOperationException)`), `recreate()`, `finish()`, `getCurrentFocus()`.
- **Touch-Helfer:** Methode `dispatchTouch(MotionEvent e)` leitet Events an `getWindow().getDecorView().dispatchTouchEvent(e)` weiter.

### 2. `CarAppFSService` (`fermata/src/auto/java/me/aap/fermata/auto/CarAppFSService.java`)
- Erbt von `androidx.car.app.CarAppService`.
- **Template (`Screen.onGetTemplate()`):**
  - `NavigationTemplate.Builder()` verlangt in `androidx.car.app:1.7.0` **zwingend** ein nicht-leeres `setActionStrip(...)` (sonst `IllegalStateException`). `Action.PAN` gehört in `setMapActionStrip(...)` (`ACTIONS_CONSTRAINTS_MAP`, wie in `MirrorServiceFS`).
  - Minimalen `ActionStrip` vorsehen bzw. vorab gegen `ACTIONS_CONSTRAINTS_NAVIGATION` verifizieren, falls der `MyCar`-Trick ohne sichtbare Buttons genutzt werden soll.
- **VirtualDisplay + Presentation (`SurfaceCallback` & `Screen`-Lifecycle):**
  - `Screen`-Lifecycle (`DefaultLifecycleObserver`) und `SurfaceCallback` sauber trennen (`onSurfaceDestroyed` feuert beim AA-App-Wechsel, während die Session weiterlebt):
    - `Screen` `onResume` → `MainActivityDelegate.onActivityResume()`
    - `Screen` `onStop` → `getMediaSessionCallback().onCarScreenLeft()`
    - `Screen` `onDestroy` → `MainActivityDelegate.onActivityDestroy()`, `Presentation.dismiss()`, `VirtualDisplay.release()`
  - `onSurfaceAvailable(SurfaceContainer sc)`:
    - Erstellt `DisplayManager.createVirtualDisplay("FermataAutoFS", sc.getWidth(), sc.getHeight(), sc.getDpi(), sc.getSurface(), VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY | VIRTUAL_DISPLAY_FLAG_PRESENTATION)`.
    - Erstellt und zeigt `FermataPresentation(ctx, vd.getDisplay(), themeResId)` (bei erneutem `onSurfaceAvailable` mit bestehendem `vd`: `vd.resize(...)` + `vd.setSurface(sc.getSurface())` und prüfen, ob `Presentation` Größen-/DPI-Wechsel sauber übernimmt).
  - `onSurfaceDestroyed(SurfaceContainer sc)`:
    - `vd.setSurface(null)` (Presentation pausieren, Surface lösen; Display/Session erst bei `Screen.onDestroy` freigeben).
- **Touch-Forwarding (`SurfaceCallback`):**
  - `onClick(x, y)` → `ACTION_DOWN` + `ACTION_UP` an `FermataPresentation.dispatchTouch(...)`.
  - `onScroll(distanceX, distanceY)` → `ACTION_DOWN` / `ACTION_MOVE` / verzögertes `ACTION_UP` (analog `MirrorServiceFS`; Startpunkt-Heuristik nötig, da AA keine `(x, y)`-Startkoordinate liefert).
  - `onScale(focusX, focusY, scaleFactor)` → optional an `MainActivityDelegate` / `VideoView` weiterleiten.
- **Zurück-Taste:** `getCarContext().getOnBackPressedDispatcher()` an `MainActivityDelegate.onBackPressed()` koppeln.

### 3. Manifest, Ressourcen & `MirrorServiceFS`-Konflikt
- **`fermata/src/auto/AndroidManifest.xml`:**
  - Neuen `<service android:name="me.aap.fermata.auto.CarAppFSService" android:exported="true" ...>` mit:
    - `<action android:name="androidx.car.app.CarAppService" />`
    - `<category android:name="androidx.car.app.category.NAVIGATION" />`
  - **Konflikt mit `MirrorServiceFS`:** `AndroidManifest.xml` deklariert bereits `MirrorServiceFS` als `CarAppService` + `NAVIGATION`. Zwei `NAVIGATION`-Services in einer APK kollidieren in Android Auto → **Toggle via `PackageManager.setComponentEnabledSetting`** (gegenseitiges Aktivieren/Deaktivieren von `CarAppFSService` vs. `MirrorServiceFS` bzw. Ausblenden, um den `NAVIGATION`-Slot für Maps/Waze frei zu halten) direkt mit einplanen (Default-Enabled-Zustand klären).
- **`fermata/src/main/res/values/strings.xml`** & **`fermata/build.gradle`:**
  - String-Ressource für den Service-Namen: `Fermata FS` (Release) / `FS Debug` (Debug).

---

## Live-Test-Status (Samsung Galaxy S25 + DHU + BMW iX1)
- **Umgesetzt & verifiziert (2026-11-20):**
  - `CarAppFSService` + `FermataPresentation` auf privatem `VirtualDisplay` (`OWN_CONTENT_ONLY | PRESENTATION`) erfolgreich getestet auf S25 (Android 15), Desktop Head Unit (DHU) und BMW iX1.
  - **Vollbild:** Nutzt im iX1 den kompletten Screen ohne 2/3-Split und ohne sichtbare AA-Overlay-Buttons.
  - **Screen-Off & Medien:** UI, Touch, Scroll/Fling, `VideoView` und `WebView` (YouTube/Browser) laufen stabil, auch bei ausgeschaltetem/gesperrtem Handy-Display (`BadTokenException` nicht aufgetreten).
  - **Umbenennung & Side-by-Side-Release:** Service/App auf `Fermata FS` gekürzt (`FS Debug` für Debug) und als Release Universal APK mit `-PAPP_ID_SFX=.fs -PAPP_NAME="Fermata FS"` (`me.aap.fermata.auto.fs`) parallel zum bestehenden Fermata gebaut.

---

## Bekannte Einschränkungen / Offene Punkte
1. **Texteingabe:** `NavigationTemplate` bietet keine native AA-Systemtastatur (`CarUiController` fehlt; im iX1-Test bestätigt). Suche läuft über Voice-Input (`startSpeechRecognizer`) oder On-Screen-Eingabe (optional später via AA-`SearchTemplate`-Screen).
2. **Touch-Verhalten:** `SurfaceCallback` meldet `onClick` erst beim Loslassen und `onScroll` erst nach Überschreiten des Touch-Slops (Long-Press eingeschränkt; im Test für Listen/Scrolling flüssig).
3. **AA-17.3 `MediaService`-Konflikt:** Durch `<uses name="template" />` wird im gleichen Paket (`me.aap.fermata.auto.*`) der `MediaService`-Eintrag im AA-Launcher ausgeblendet — durch die Side-by-Side-Installation (`me.aap.fermata.auto.fs` neben dem Original) unkritisch.
4. **KingInstaller:** Release-APK mit `APP_ID_SFX` (`.fs` für Side-by-Side oder `.dear.google.why`) über KingInstaller installieren, damit `CAR.VALIDATOR` die App im AA-Launcher freischaltet.
