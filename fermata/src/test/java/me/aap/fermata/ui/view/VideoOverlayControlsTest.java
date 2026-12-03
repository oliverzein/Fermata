package me.aap.fermata.ui.view;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.support.v4.media.session.PlaybackStateCompat;
import android.view.View;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import me.aap.fermata.media.service.FermataServiceUiBinder;

public class VideoOverlayControlsTest {
	@Test
	public void playPauseSelectedIsFalseOnlyWhenPlaying() {
		assertFalse(FermataServiceUiBinder.isPlayPauseSelected(PlaybackStateCompat.STATE_PLAYING));
		assertTrue(FermataServiceUiBinder.isPlayPauseSelected(PlaybackStateCompat.STATE_PAUSED));
		assertTrue(FermataServiceUiBinder.isPlayPauseSelected(PlaybackStateCompat.STATE_STOPPED));
		assertTrue(FermataServiceUiBinder.isPlayPauseSelected(PlaybackStateCompat.STATE_NONE));
		assertTrue(FermataServiceUiBinder.isPlayPauseSelected(PlaybackStateCompat.STATE_BUFFERING));
	}

	@Test
	public void playPauseActivatedRequiresPlayingAndCanPause() {
		assertTrue(FermataServiceUiBinder.isPlayPauseActivated(PlaybackStateCompat.STATE_PLAYING, true));
		assertFalse(FermataServiceUiBinder.isPlayPauseActivated(PlaybackStateCompat.STATE_PLAYING, false));
		assertFalse(FermataServiceUiBinder.isPlayPauseActivated(PlaybackStateCompat.STATE_PAUSED, true));
		assertFalse(FermataServiceUiBinder.isPlayPauseActivated(PlaybackStateCompat.STATE_PAUSED, false));
		assertFalse(FermataServiceUiBinder.isPlayPauseActivated(PlaybackStateCompat.STATE_STOPPED, true));
		assertFalse(FermataServiceUiBinder.isPlayPauseActivated(PlaybackStateCompat.STATE_NONE, false));
	}

	@Test
	public void shouldShowSeekOverlayButtonsMatchesCanSeek() {
		assertTrue(VideoView.shouldShowSeekOverlayButtons(true));
		assertFalse(VideoView.shouldShowSeekOverlayButtons(false));
	}

	@Test
	public void applyPlayPauseStateHandlesNullButtonSafely() {
		FermataServiceUiBinder.applyPlayPauseState(null, PlaybackStateCompat.STATE_PLAYING, true);
		FermataServiceUiBinder.applyPlayPauseState(null, PlaybackStateCompat.STATE_PAUSED, false);
	}

	@Test
	public void applyPlayPauseStateMutatesViewSelectedAndActivatedFlags() {
		RecordingView btn = new RecordingView(null);

		FermataServiceUiBinder.applyPlayPauseState(btn, PlaybackStateCompat.STATE_PLAYING, true);
		assertFalse(btn.isSelected());
		assertTrue(btn.isActivated());

		FermataServiceUiBinder.applyPlayPauseState(btn, PlaybackStateCompat.STATE_PLAYING, false);
		assertFalse(btn.isSelected());
		assertFalse(btn.isActivated());

		FermataServiceUiBinder.applyPlayPauseState(btn, PlaybackStateCompat.STATE_PAUSED, true);
		assertTrue(btn.isSelected());
		assertFalse(btn.isActivated());

		FermataServiceUiBinder.applyPlayPauseState(btn, PlaybackStateCompat.STATE_STOPPED, false);
		assertTrue(btn.isSelected());
		assertFalse(btn.isActivated());

		FermataServiceUiBinder.applyPlayPauseState(btn, PlaybackStateCompat.STATE_ERROR, true);
		assertTrue(btn.isSelected());
		assertFalse(btn.isActivated());
	}

	@Test
	public void focusSearchDelegationAllowsOverlayAndControlPanelTraversal() {
		assertFalse(VideoView.shouldDelegateFocusSearch(true, true, true));
		assertFalse(VideoView.shouldDelegateFocusSearch(true, false, true));
		assertFalse(VideoView.shouldDelegateFocusSearch(false, true, false));
		assertTrue(VideoView.shouldDelegateFocusSearch(false, true, true));
		assertTrue(VideoView.shouldDelegateFocusSearch(false, false, true));
		assertTrue(VideoView.shouldDelegateFocusSearch(false, false, false));

		Object root = new Object();
		Object videoView = new Object();
		Object overlayContainer = new Object();
		Object overlayBtn = new Object();
		Object controlPanel = new Object();
		Object seekBar = new Object();
		Object floatingButton = new Object();

		Map<Object, Object> parents = new HashMap<>();
		parents.put(videoView, root);
		parents.put(overlayContainer, videoView);
		parents.put(overlayBtn, overlayContainer);
		parents.put(controlPanel, root);
		parents.put(seekBar, controlPanel);
		parents.put(floatingButton, root);

		assertFalse(VideoView.isInHierarchy(null, videoView, controlPanel, parents::get));
		assertTrue(VideoView.isInHierarchy(videoView, videoView, controlPanel, parents::get));
		assertTrue(VideoView.isInHierarchy(overlayBtn, videoView, controlPanel, parents::get));
		assertTrue(VideoView.isInHierarchy(seekBar, videoView, controlPanel, parents::get));
		assertFalse(VideoView.isInHierarchy(floatingButton, videoView, controlPanel, parents::get));
	}

	@Test
	public void videoModeOverlayAndVisibilityRespectBothModeAndStoppedState() {
		assertFalse(ControlPanelView.shouldShowOverlayOnVideoMode(true, 5000));
		assertFalse(ControlPanelView.shouldShowOverlayOnVideoMode(true, 0));
		assertFalse(ControlPanelView.shouldShowOverlayOnVideoMode(false, 0));
		assertTrue(ControlPanelView.shouldShowOverlayOnVideoMode(false, 5000));

		assertFalse(ControlPanelView.shouldIgnoreSetVisible(false, false));
		assertFalse(ControlPanelView.shouldIgnoreSetVisible(true, true));
		assertTrue(ControlPanelView.shouldIgnoreSetVisible(true, false));

		assertTrue(FermataServiceUiBinder.isPlaybackStoppedState(PlaybackStateCompat.STATE_STOPPED));
		assertTrue(FermataServiceUiBinder.isPlaybackStoppedState(PlaybackStateCompat.STATE_NONE));
		assertTrue(FermataServiceUiBinder.isPlaybackStoppedState(PlaybackStateCompat.STATE_ERROR));
		assertFalse(FermataServiceUiBinder.isPlaybackStoppedState(PlaybackStateCompat.STATE_PLAYING));
		assertFalse(FermataServiceUiBinder.isPlaybackStoppedState(PlaybackStateCompat.STATE_PAUSED));
	}

	@Test
	public void resolveResetHideTimerDelayFallsBackToCurrentDelayOnlyWhenTouchDelayIsNonPositive() {
		assertEquals(5000, ControlPanelView.resolveResetHideTimerDelay(5000, 3000));
		assertEquals(2000, ControlPanelView.resolveResetHideTimerDelay(2000, 0));
		assertEquals(3000, ControlPanelView.resolveResetHideTimerDelay(0, 3000));
		assertEquals(3000, ControlPanelView.resolveResetHideTimerDelay(-1, 3000));
		assertEquals(0, ControlPanelView.resolveResetHideTimerDelay(0, 0));
		assertEquals(0, ControlPanelView.resolveResetHideTimerDelay(-1, 0));
		assertEquals(-5, ControlPanelView.resolveResetHideTimerDelay(0, -5));
		assertEquals(-5, ControlPanelView.resolveResetHideTimerDelay(-1, -5));
	}

	@Test
	public void collapseAndExpandButtonVisibilityRules() {
		assertFalse(ControlPanelView.shouldHideControlPanel(false, false, false));
		assertTrue(ControlPanelView.shouldHideControlPanel(false, false, true));
		assertTrue(ControlPanelView.shouldHideControlPanel(true, false, false));
		assertTrue(ControlPanelView.shouldHideControlPanel(true, false, true));
		assertFalse(ControlPanelView.shouldHideControlPanel(true, true, false));
		assertTrue(ControlPanelView.shouldHideControlPanel(true, true, true));

		assertFalse(ControlPanelView.shouldShowExpandButton(false, false, false, true));
		assertFalse(ControlPanelView.shouldShowExpandButton(true, false, false, false));
		assertTrue(ControlPanelView.shouldShowExpandButton(true, false, false, true));
		assertFalse(ControlPanelView.shouldShowExpandButton(true, true, false, true));
		assertTrue(ControlPanelView.shouldShowExpandButton(true, true, true, true));
	}

	@Test
	public void computeSeekRowSizesExpandsSeekRowWithoutShrinkingPlaybackButtons() {
		int[] enlarged = ControlPanelView.computeSeekRowSizes(140, 56, 88);
		assertEquals(88, enlarged[0]);
		assertEquals(172, enlarged[1]);
		assertEquals(84, enlarged[2]);

		int[] unchanged = ControlPanelView.computeSeekRowSizes(210, 100, 88);
		assertEquals(100, unchanged[0]);
		assertEquals(210, unchanged[1]);
		assertEquals(110, unchanged[2]);
	}

	private static final class RecordingView extends View {
		private boolean selected;
		private boolean activated;

		RecordingView(Context context) {
			super(context);
		}

		@Override
		public void setSelected(boolean selected) {
			this.selected = selected;
		}

		@Override
		public boolean isSelected() {
			return selected;
		}

		@Override
		public void setActivated(boolean activated) {
			this.activated = activated;
		}

		@Override
		public boolean isActivated() {
			return activated;
		}
	}
}
