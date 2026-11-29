# Playback UI Overlay Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the oversized video info banner with a compact single-line dark-translucent title overlay, turn the bottom playback control panel into a non-squashing overlay in video mode, and add large centered `RW` / `Play-Pause` / `FF` overlay buttons in the video view.

**Architecture:** Three cohesive UI layers share the fullscreen video lifecycle across local playback, IPTV/VOD, and YouTube fullscreen (`YoutubeVideoView` extends `VideoView`). `VideoInfoView` simplifies to a full-width single-line marquee title on `#99000000`; `MainActivityDelegate.setVideoMode` dynamically switches `#body_layout`'s bottom constraint between `@id/control_panel` (docked list/audio mode) and `@id/nav_bar`/`PARENT_ID` (video overlay mode) while `ControlPanelView` swaps its background; and `VideoView` owns an explicit-reference overlay bar (`RW`, `Play/Pause`, `FF`) synchronized with `HideTimer` and `FermataServiceUiBinder`.

**Tech Stack:** Android Views (`ConstraintLayout`, `FrameLayout`, `AppCompatImageButton`, `MaterialTextView`), Java 17, Gradle (`auto` & `mobile` flavors), JUnit 4 (`unitTests.returnDefaultValues = true`).

**Spec:** [docs/superpowers/specs/2026-11-29-playback-ui-overlay-design.md](../specs/2026-11-29-playback-ui-overlay-design.md)

## Global Constraints

- Behavior must be identical on phone and Android Auto (`Fermata FS` shares `MainActivityDelegate` / `VideoView` / `ControlPanelView`).
- `VideoInfoView` background and video-mode `ControlPanelView` / overlay button backgrounds use semi-transparent dark `#99000000` (`0x99000000`).
- `VideoInfoView` displays only a single line title (`singleLine="true"`, `maxLines="1"`, `ellipsize="marquee"`); no thumbnail icon, no subtitle, no description.
- `ControlPanelView` height, padding, and button sizes remain unchanged; in non-video / list-split (`BodyLayout.Mode.BOTH`) modes it stays docked below `#body_layout` with its theme background (`defaultBgColor`).
- Center video overlay buttons (`RW`, `Play/Pause`, `FF`) are `72dp × 72dp` with `16dp` icon padding and white icon tint (`#FFFFFF`); `RW` and `FF` are `GONE` when `!eng.canSeek()` (e.g. Live TV), while `Play/Pause` remains visible and mirrors `play`/`pause`/`stop` state identically to `#control_play_pause`.
- `VideoView` / `YoutubeVideoView` must use explicit view fields rather than fragile `getChildAt(...)` indices, preserving `SubtitleSurface` and `TextClock` behavior.

## Review Focus

- **Live TV / non-seekable streams (`!eng.canSeek()`):** `RW` and `FF` overlay buttons must remain `GONE` while `Play/Pause` (or `Stop` when `!eng.canPause()`) stays centered and reflects playback state.
- **YouTube fullscreen (`YoutubeVideoView`):** `YoutubeVideoView` overrides `init()` and `getVideoInfoView()`; it must inflate the overlay controls above the custom view container without breaking `getVideoInfoView()` or `SubtitleSurface == null`.
- **Split mode (`BodyLayout.Mode.BOTH`) vs fullscreen (`VIDEO` / YouTube):** `ControlPanelView` must NOT overlap the bottom of the media list in `FRAME` or `BOTH` mode, and must restore `defaultBgColor` and `@id/control_panel` bottom constraint when leaving video mode.
- **Overlay button clicks & `HideTimer`:** Tapping or long-pressing `RW`, `Play/Pause`, or `FF` must reset `ControlPanelView`'s `HideTimer` so the overlay does not auto-hide mid-interaction.
- **`TextClock` and `FloatingButton` / `control_menu` Z-order:** Adding overlay controls to `VideoView` must not displace `TextClock` (`setClockPos`), and `floating_button`/`control_menu` (`10dp` elevation) must remain above `#control_panel` (`8dp` elevation).

---

### Task 1: Compact Single-Line `VideoInfoView`

**Files:**
- Modify: `fermata/src/main/res/layout/video_info_layout.xml`
- Modify: `fermata/src/main/java/me/aap/fermata/ui/view/VideoInfoView.java`
- Create: `fermata/src/test/java/me/aap/fermata/ui/view/VideoInfoViewTest.java`

**Interfaces:**
- Consumes: `PlayableItem.getName()`, `MediaDescriptionCompat.getTitle()`, `MediaMetadataCompat` (`METADATA_KEY_DISPLAY_TITLE`, `METADATA_KEY_TITLE`).
- Produces: `VideoInfoView` (single-line title overlay, `#99000000` background), preserving public methods `setData(PlayableItem, FutureSupplier<MediaDescriptionCompat>, FutureSupplier<MediaMetadataCompat>)`, `setDescription(PlayableItem, MediaDescriptionCompat)`, `setMetadata(PlayableItem, MediaMetadataCompat)`, `onPlayableChanged(PlayableItem, PlayableItem)`, and adding package-private `static String resolveTitle(@Nullable PlayableItem item, @Nullable MediaDescriptionCompat dsc, @Nullable MediaMetadataCompat md)`.

- [ ] **Step 1: Write the failing unit test for title resolution**

Create `fermata/src/test/java/me/aap/fermata/ui/view/VideoInfoViewTest.java` verifying `VideoInfoView.resolveTitle(...)` priority (`md` display title > `md` title > `dsc` title > `item.getName()` > `""`) and blank-string fallback:

```java
package me.aap.fermata.ui.view;

import static org.junit.Assert.assertEquals;

import android.support.v4.media.MediaDescriptionCompat;
import android.support.v4.media.MediaMetadataCompat;

import org.junit.Test;

public class VideoInfoViewTest {
	@Test
	public void testResolveTitle_prefersMetadataThenDescriptionThenFallback() {
		assertEquals("", VideoInfoView.resolveTitle(null, null, null, null));
		assertEquals("Fallback", VideoInfoView.resolveTitle("Fallback", null, null, null));
		assertEquals("Desc Title", VideoInfoView.resolveTitle("Fallback", "Desc Title", null, null));
		assertEquals("Meta Title", VideoInfoView.resolveTitle("Fallback", "Desc Title", "Meta Title", null));
		assertEquals("Display Title", VideoInfoView.resolveTitle("Fallback", "Desc Title", "Meta Title", "Display Title"));
		assertEquals("Desc Title", VideoInfoView.resolveTitle("Fallback", "Desc Title", "  ", ""));
	}
}
```
*(Implement a package-private `static String resolveTitle(@Nullable String itemName, @Nullable CharSequence dscTitle, @Nullable String mdTitle, @Nullable String mdDisplayTitle)` helper alongside the `PlayableItem`/`MediaDescriptionCompat`/`MediaMetadataCompat` overload so pure JVM tests need zero Android parcelable mocks.)*

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :fermata:testMobileDebugUnitTest --tests "me.aap.fermata.ui.view.VideoInfoViewTest"`
Expected: FAIL with compilation error (`cannot find symbol: method resolveTitle`).

- [ ] **Step 3: Simplify `video_info_layout.xml` to a single full-width title line**

In `fermata/src/main/res/layout/video_info_layout.xml`, remove `media_item_icon`, `media_item_subtitle`, `media_item_dsc`, and `vinfo_guideline`. Keep only `media_item_title` constrained `startToStartOf="parent"`, `endToEndOf="parent"`, `topToTopOf="parent"`, `bottomToBottomOf="parent"`, with `android:layout_width="0dp"`, `android:layout_height="wrap_content"`, `android:singleLine="true"`, `android:maxLines="1"`, `android:ellipsize="marquee"`, `android:marqueeRepeatLimit="marquee_forever"`, `android:paddingStart="10dp"`, `android:paddingEnd="10dp"`, `android:paddingTop="6dp"`, `android:paddingBottom="6dp"`, `style="?attr/appVideoInfoStyle"`, `android:textAppearance="?attr/textAppearanceListItem"`.

- [ ] **Step 4: Update `VideoInfoView.java`**

In `fermata/src/main/java/me/aap/fermata/ui/view/VideoInfoView.java`:
- Define `static final int OVERLAY_BG_COLOR = 0x99000000;` and replace `setBackgroundColor(Color.BLACK)` with `setBackgroundColor(OVERLAY_BG_COLOR)`.
- Enable marquee in `setVisibility(int visibility)` (`if (visibility == VISIBLE) getTitleView().setSelected(true);`) and when setting title text.
- Remove `getIconView()`, `getSubtitleView()`, `getDescriptionView()`, and `setIcon(...)`.
- Update `setData`, `setDescription`, `setMetadata` to compute and display only the resolved title string via `resolveTitle(...)` (preserving public signatures used by `StreamEngine`).
- Add `static String resolveTitle(@Nullable String itemName, @Nullable CharSequence dscTitle, @Nullable String mdTitle, @Nullable String mdDisplayTitle)` returning the first non-blank value in order: `mdDisplayTitle`, `mdTitle`, `dscTitle`, `itemName`, or `""`.

- [ ] **Step 5: Run unit tests and compile check**

Run: `./gradlew :fermata:testMobileDebugUnitTest --tests "me.aap.fermata.ui.view.VideoInfoViewTest" :fermata:compileAutoDebugJavaWithJavac :fermata:compileMobileDebugJavaWithJavac`
Expected: PASS (`BUILD SUCCESSFUL`).

- [ ] **Step 6: Commit Task 1**

```bash
git add fermata/src/main/res/layout/video_info_layout.xml fermata/src/main/java/me/aap/fermata/ui/view/VideoInfoView.java fermata/src/test/java/me/aap/fermata/ui/view/VideoInfoViewTest.java
git commit -m "ui: compact VideoInfoView to single-line translucent title bar"
```

---

### Task 2: `ControlPanelView` as Non-Squashing Video Overlay

**Files:**
- Modify: `fermata/src/main/res/layout/main_activity.xml`
- Modify: `fermata/src/main/res/layout/main_activity_left.xml`
- Modify: `fermata/src/main/res/layout/main_activity_right.xml`
- Modify: `fermata/src/main/java/me/aap/fermata/ui/activity/MainActivityDelegate.java`
- Modify: `fermata/src/main/java/me/aap/fermata/ui/view/ControlPanelView.java`
- Create: `fermata/src/test/java/me/aap/fermata/ui/activity/VideoModeLayoutHelperTest.java`

**Interfaces:**
- Consumes: `BodyLayout.isBothMode()`, `MainActivityPrefs.getNavBarPosPref(MainActivityDelegate)`, `NavBarView.POSITION_LEFT`, `NavBarView.POSITION_RIGHT`, `ConstraintLayout.LayoutParams.PARENT_ID`, `ConstraintLayout.LayoutParams.UNSET`.
- Produces:
  - `MainActivityDelegate.resolveBodyBottomConstraint(boolean videoMode, boolean bothMode, int navBarPos, int controlPanelId, int navBarId)` (package-private static helper returning `int[2]` `{bottomToTop, bottomToBottom}`).
  - `ControlPanelView.enableVideoMode(@Nullable VideoView v)` / `disableVideoMode()` switching background between `0x99000000` and `defaultBgColor`.

- [ ] **Step 1: Write the failing unit test for `#body_layout` bottom constraint resolution**

Create `fermata/src/test/java/me/aap/fermata/ui/activity/VideoModeLayoutHelperTest.java` testing `MainActivityDelegate.resolveBodyBottomConstraint(videoMode, bothMode, navBarPos, controlPanelId, navBarId)`:
- `videoMode=false`, any `bothMode`/`navBarPos` -> `{controlPanelId, UNSET}`
- `videoMode=true, bothMode=true`, any `navBarPos` -> `{controlPanelId, UNSET}`
- `videoMode=true, bothMode=false, navBarPos=POSITION_BOTTOM` -> `{navBarId, UNSET}`
- `videoMode=true, bothMode=false, navBarPos=POSITION_LEFT` -> `{UNSET, PARENT_ID}`
- `videoMode=true, bothMode=false, navBarPos=POSITION_RIGHT` -> `{UNSET, PARENT_ID}`

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :fermata:testMobileDebugUnitTest --tests "me.aap.fermata.ui.activity.VideoModeLayoutHelperTest"`
Expected: FAIL (`cannot find symbol: method resolveBodyBottomConstraint`).

- [ ] **Step 3: Add `android:elevation="8dp"` to `#control_panel` in main activity layouts**

In `fermata/src/main/res/layout/main_activity.xml`, `main_activity_left.xml`, and `main_activity_right.xml`:
- Add `android:elevation="8dp"` on `<me.aap.fermata.ui.view.ControlPanelView android:id="@+id/control_panel" ... />`.
- Remove `app:layout_constraintTop_toBottomOf="@id/body_layout"` from `#control_panel` in all three XMLs so `#control_panel` stays anchored to `@id/nav_bar` (bottom) / `parent` (left/right) without creating a circular/conflicting constraint when `#body_layout` spans over it in video mode.

- [ ] **Step 4: Update `MainActivityDelegate.java` to switch `#body_layout` bottom constraint**

In `fermata/src/main/java/me/aap/fermata/ui/activity/MainActivityDelegate.java`:
- Add package-private `static int[] resolveBodyBottomConstraint(boolean videoMode, boolean bothMode, int navBarPos, int controlPanelId, int navBarId)` implementing the verified constraint pair `{bottomToTop, bottomToBottom}`.
- Add helper `private void updateBodyBottomConstraint(boolean videoMode)` that reads `getBody().isBothMode()` and `getPrefs().getNavBarPosPref(this)`, resolves `{bottomToTop, bottomToBottom}`, updates `((ConstraintLayout.LayoutParams) body.getLayoutParams())` if changed, and calls `body.setLayoutParams(lp)`.
- Call `updateBodyBottomConstraint(videoMode)` inside `setVideoMode(boolean videoMode, @Nullable VideoView v)` (for both `videoMode == true` and `videoMode == false`), and also when `BodyLayout` switches between `VIDEO` and `BOTH` modes (`BodyLayout.setMode` calls `a.setVideoMode(true, vv)`, so if transitioning from `VIDEO` to `BOTH` while `this.videoMode` is already `true`, call `a.updateBodyOverlayMode()` or ensure `updateBodyBottomConstraint(this.videoMode)` runs on `MODE_CHANGED`!). *Crucial check:* in `MainActivityDelegate.setVideoMode`, line 608 short-circuits `if (videoMode == this.videoMode) return;`, so also call `updateBodyBottomConstraint(this.videoMode)` right before or via `fireBroadcastEvent` / a package-private `updateBodyLayoutConstraint()` called from `BodyLayout.setMode`!

- [ ] **Step 5: Update `ControlPanelView.java` background in video mode**

In `fermata/src/main/java/me/aap/fermata/ui/view/ControlPanelView.java`:
- Store `private final int defaultBgColor;` from `ta.getColor(R.styleable.ControlPanelView_android_colorBackground, 0)` in constructor.
- In `enableVideoMode(@Nullable VideoView v)`: call `setBackgroundColor(VideoInfoView.OVERLAY_BG_COLOR);`.
- In `disableVideoMode()`: call `setBackgroundColor(defaultBgColor);`.

- [ ] **Step 6: Run unit tests and compile check**

Run: `./gradlew :fermata:testMobileDebugUnitTest --tests "me.aap.fermata.ui.activity.VideoModeLayoutHelperTest" :fermata:compileAutoDebugJavaWithJavac :fermata:compileMobileDebugJavaWithJavac`
Expected: PASS (`BUILD SUCCESSFUL`).

- [ ] **Step 7: Commit Task 2**

```bash
git add fermata/src/main/res/layout/main_activity.xml fermata/src/main/res/layout/main_activity_left.xml fermata/src/main/res/layout/main_activity_right.xml fermata/src/main/java/me/aap/fermata/ui/activity/MainActivityDelegate.java fermata/src/main/java/me/aap/fermata/ui/view/ControlPanelView.java fermata/src/test/java/me/aap/fermata/ui/activity/VideoModeLayoutHelperTest.java
git commit -m "ui: make ControlPanelView an overlay in fullscreen video mode"
```

---

### Task 3: Large Centered Video Overlay Controls (`RW` – `Play/Pause` – `FF`)

**Files:**
- Create: `fermata/src/main/res/drawable/video_overlay_btn_bg.xml`
- Create: `fermata/src/main/res/layout/video_overlay_controls.xml`
- Modify: `fermata/src/main/java/me/aap/fermata/media/service/FermataServiceUiBinder.java`
- Modify: `fermata/src/main/java/me/aap/fermata/ui/view/VideoView.java`
- Modify: `modules/web/src/main/java/me/aap/fermata/addon/web/yt/YoutubeVideoView.java`
- Modify: `fermata/src/main/java/me/aap/fermata/ui/view/ControlPanelView.java`
- Create: `fermata/src/test/java/me/aap/fermata/ui/view/VideoOverlayControlsTest.java`

**Interfaces:**
- Consumes:
  - `FermataServiceUiBinder.onRwFfButtonClick(boolean ff)`, `onRwFfButtonLongClick(boolean ff)`, `onPlayPauseButtonClick()`, `onPlayPauseButtonLongClick()`.
  - `ControlPanelView.resetHideTimer()` (new public helper method that restarts the active `HideTimer` with `getTouchDelay()`).
  - `VideoInfoView.OVERLAY_BG_COLOR`.
- Produces:
  - `FermataServiceUiBinder.applyPlayPauseState(@Nullable View button, int playbackState, boolean canPause)` (public static helper updating `selected` / `activated` for `play_pause.xml`).
  - `FermataServiceUiBinder.Listener.onPlaybackStateChanged(int state, boolean canSeek, boolean canPause)` (default interface method).
  - `VideoView.getOverlayControlsView()` returning the centered overlay container (`@Nullable View`), plus safe field-backed `getVideoInfoView()` and `setClockPos(int)`.

- [ ] **Step 1: Write the failing unit test for play/pause state flags and seek visibility**

Create `fermata/src/test/java/me/aap/fermata/ui/view/VideoOverlayControlsTest.java` testing pure static helper methods:
- `FermataServiceUiBinder.isPlayPauseSelected(int state)` -> `true` when not `STATE_PLAYING`, `false` when `STATE_PLAYING`.
- `FermataServiceUiBinder.isPlayPauseActivated(int state, boolean canPause)` -> `true` when `state == STATE_PLAYING && canPause`, `false` otherwise (e.g. Live TV stop state).
- `VideoView.shouldShowSeekOverlayButtons(boolean canSeek)` -> `true` iff `canSeek`.

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :fermata:testMobileDebugUnitTest --tests "me.aap.fermata.ui.view.VideoOverlayControlsTest"`
Expected: FAIL (`cannot find symbol`).

- [ ] **Step 3: Create `video_overlay_btn_bg.xml` and `video_overlay_controls.xml`**

- Create `fermata/src/main/res/drawable/video_overlay_btn_bg.xml`: oval/circle ripple/selector drawable with solid `#99000000` (and focused/pressed highlight).
- Create `fermata/src/main/res/layout/video_overlay_controls.xml`: centered horizontal `LinearLayout` (`android:gravity="center"`, `android:visibility="gone"`) containing three `androidx.appcompat.widget.AppCompatImageButton` items (`overlay_rw`, `overlay_play_pause`, `overlay_ff`), each `72dp × 72dp`, `padding="16dp"`, `scaleType="fitCenter"`, `background="@drawable/video_overlay_btn_bg"`, `app:tint="#FFFFFF"`, `clickable="true"`, `longClickable="true"`, `focusable="true"`, with `28dp` horizontal spacing (`layout_marginEnd` / `layout_marginStart="14dp"`).

- [ ] **Step 4: Add `applyPlayPauseState` and `onPlaybackStateChanged` broadcast in `FermataServiceUiBinder.java`**

In `fermata/src/main/java/me/aap/fermata/media/service/FermataServiceUiBinder.java`:
- Extract `public static boolean isPlayPauseSelected(int state)` and `public static boolean isPlayPauseActivated(int state, boolean canPause)`, plus `public static void applyPlayPauseState(@Nullable View button, int state, boolean canPause)` setting `setSelected` / `setActivated` cleanly.
- Use `applyPlayPauseState(playPauseButton, st, canPause)` inside `MediaControllerCallback.playPause(...)` and also invoke `fireBroadcastEvent(l -> l.onPlaybackStateChanged(st, canSeek, canPause));`.
- Add `default void onPlaybackStateChanged(int state, boolean canSeek, boolean canPause) {}` to `FermataServiceUiBinder.Listener`.

- [ ] **Step 5: Refactor `VideoView.java` & `YoutubeVideoView.java` with explicit fields and overlay controls**

In `fermata/src/main/java/me/aap/fermata/ui/view/VideoView.java`:
- Replace brittle index lookups (`getChildAt(2)`, `getChildCount() - 1`) with explicit fields:
  - `private VideoInfoView infoView;`
  - `private View overlayControls;`
  - `private View overlayRw;`
  - `private View overlayPlayPause;`
  - `private View overlayFf;`
  - `private TextClock clockView;`
- In `addInfoView(Context)` store `infoView = d;`, in `setClockPos(int)` manage `clockView` directly.
- Add `protected void addOverlayControls(Context context)` inflating `R.layout.video_overlay_controls` with `FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER)`, storing `overlayControls`, `overlayRw`, `overlayPlayPause`, `overlayFf`, and wiring click/long-click listeners:
  - `overlayRw`: `onRwFfButtonClick(false)` / `onRwFfButtonLongClick(false)` + `resetHideTimer()`.
  - `overlayPlayPause`: `onPlayPauseButtonClick()` / `onPlayPauseButtonLongClick()` + `resetHideTimer()`.
  - `overlayFf`: `onRwFfButtonClick(true)` / `onRwFfButtonLongClick(true)` + `resetHideTimer()`.
- Call `addOverlayControls(context)` in both `VideoView.init(context)` and `YoutubeVideoView.init(context)` (and update `YoutubeVideoView.getVideoInfoView()` to inherit `VideoView.getVideoInfoView()` via field reference instead of `getChildAt(1)`!).
- Implement `FermataServiceUiBinder.Listener` on `VideoView` (registered in constructor, unregistered on `ACTIVITY_DESTROY`):
  - `syncOverlayControls()`: reads current `MediaEngine` + `PlaybackStateCompat` from `FermataServiceUiBinder` (`canSeek`, `canPause`, `state`), sets `overlayRw` and `overlayFf` visibility to `shouldShowSeekOverlayButtons(canSeek) ? VISIBLE : GONE`, and calls `FermataServiceUiBinder.applyPlayPauseState(overlayPlayPause, state, canPause)`.
  - Override `onPlaybackStateChanged(int state, boolean canSeek, boolean canPause)` to update `overlayRw`, `overlayFf`, and `overlayPlayPause` live.
- Add `@Nullable public View getOverlayControlsView()` returning `overlayControls`.
- Add `public static boolean shouldShowSeekOverlayButtons(boolean canSeek) { return canSeek; }`.

- [ ] **Step 6: Synchronize overlay controls with `ControlPanelView.java` and `HideTimer`**

In `fermata/src/main/java/me/aap/fermata/ui/view/ControlPanelView.java`:
- Add `public void resetHideTimer()` restarting `hideTimer` with `getTouchDelay()` if `hideTimer != null` (reuse the same logic as `onInterceptTouchEvent`).
- In `enableVideoMode(@Nullable VideoView v)`: obtain `View overlay = (v != null) ? v.getOverlayControlsView() : null;`; if `delay == 0` hide `overlay`, else call `v.syncOverlayControls()`, show `overlay`, and pass `info, overlay, fb` to `HideTimer`.
- In `onTouch(VideoView video)`: include `View overlay = video.getOverlayControlsView();` alongside `info` and `fb` — hide when `VISIBLE`, call `video.syncOverlayControls()` and show with `HideTimer(..., info, overlay, fb)` when `GONE`.
- In `onVideoSeek()`: include `View overlay = vv.getOverlayControlsView();`, call `vv.syncOverlayControls()`, show `overlay`, and pass `info, overlay, fb` to `HideTimer`.
- In `HideTimer.run()`: keep timer alive if `ControlPanelView.this.hasFocus()` OR any `v != null && v.hasFocus()` among `views` (so D-Pad focus on an overlay button does not vanish mid-navigation).

- [ ] **Step 7: Run all unit tests and verify both flavors compile cleanly**

Run: `./gradlew :fermata:testAutoDebugUnitTest :fermata:testMobileDebugUnitTest :fermata:compileAutoDebugJavaWithJavac :fermata:compileMobileDebugJavaWithJavac :web:compileAutoDebugJavaWithJavac :web:compileMobileDebugJavaWithJavac`
Expected: PASS (`BUILD SUCCESSFUL`, all unit tests green).

- [ ] **Step 8: Commit Task 3**

```bash
git add fermata/src/main/res/drawable/video_overlay_btn_bg.xml fermata/src/main/res/layout/video_overlay_controls.xml fermata/src/main/java/me/aap/fermata/media/service/FermataServiceUiBinder.java fermata/src/main/java/me/aap/fermata/ui/view/VideoView.java modules/web/src/main/java/me/aap/fermata/addon/web/yt/YoutubeVideoView.java fermata/src/main/java/me/aap/fermata/ui/view/ControlPanelView.java fermata/src/test/java/me/aap/fermata/ui/view/VideoOverlayControlsTest.java
git commit -m "ui: add large centered RW/PlayPause/FF overlay controls in VideoView"
```

---

## Final Whole-Change Verification

After Task 3 passes review:
1. Run full unit tests & debug compile across `fermata` and `web` modules:
   `./gradlew :fermata:testAutoDebugUnitTest :fermata:testMobileDebugUnitTest :web:compileAutoDebugJavaWithJavac :web:compileMobileDebugJavaWithJavac`
2. Check `git status` and review full diff against `docs/superpowers/specs/2026-11-29-playback-ui-overlay-design.md`.
