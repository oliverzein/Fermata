package me.aap.fermata.ui.view;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.support.v4.media.session.PlaybackStateCompat;

import org.junit.Test;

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
}
