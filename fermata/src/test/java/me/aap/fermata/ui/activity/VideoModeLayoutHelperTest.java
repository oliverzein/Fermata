package me.aap.fermata.ui.activity;

import static androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID;
import static androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET;
import static me.aap.utils.ui.view.NavBarView.POSITION_BOTTOM;
import static me.aap.utils.ui.view.NavBarView.POSITION_LEFT;
import static me.aap.utils.ui.view.NavBarView.POSITION_RIGHT;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

import me.aap.fermata.ui.view.ControlPanelView;
import me.aap.fermata.ui.view.VideoInfoView;

public class VideoModeLayoutHelperTest {
	private static final int CONTROL_PANEL_ID = 101;
	private static final int NAV_BAR_ID = 102;

	@Test
	public void nonVideoModeAlwaysAnchorsToControlPanel() {
		assertArrayEquals(new int[] {CONTROL_PANEL_ID, UNSET},
				MainActivityDelegate.resolveBodyBottomConstraint(false, false, POSITION_BOTTOM,
						CONTROL_PANEL_ID, NAV_BAR_ID));
		assertArrayEquals(new int[] {CONTROL_PANEL_ID, UNSET},
				MainActivityDelegate.resolveBodyBottomConstraint(false, false, POSITION_LEFT,
						CONTROL_PANEL_ID, NAV_BAR_ID));
		assertArrayEquals(new int[] {CONTROL_PANEL_ID, UNSET},
				MainActivityDelegate.resolveBodyBottomConstraint(false, true, POSITION_RIGHT,
						CONTROL_PANEL_ID, NAV_BAR_ID));
	}

	@Test
	public void bothModeAlwaysAnchorsToControlPanel() {
		assertArrayEquals(new int[] {CONTROL_PANEL_ID, UNSET},
				MainActivityDelegate.resolveBodyBottomConstraint(true, true, POSITION_BOTTOM,
						CONTROL_PANEL_ID, NAV_BAR_ID));
		assertArrayEquals(new int[] {CONTROL_PANEL_ID, UNSET},
				MainActivityDelegate.resolveBodyBottomConstraint(true, true, POSITION_LEFT,
						CONTROL_PANEL_ID, NAV_BAR_ID));
		assertArrayEquals(new int[] {CONTROL_PANEL_ID, UNSET},
				MainActivityDelegate.resolveBodyBottomConstraint(true, true, POSITION_RIGHT,
						CONTROL_PANEL_ID, NAV_BAR_ID));
	}

	@Test
	public void fullscreenVideoModeWithBottomNavBarAnchorsToNavBar() {
		assertArrayEquals(new int[] {NAV_BAR_ID, UNSET},
				MainActivityDelegate.resolveBodyBottomConstraint(true, false, POSITION_BOTTOM,
						CONTROL_PANEL_ID, NAV_BAR_ID));
	}

	@Test
	public void fullscreenVideoModeWithSideNavBarAnchorsToParentBottom() {
		assertArrayEquals(new int[] {UNSET, PARENT_ID},
				MainActivityDelegate.resolveBodyBottomConstraint(true, false, POSITION_LEFT,
						CONTROL_PANEL_ID, NAV_BAR_ID));
		assertArrayEquals(new int[] {UNSET, PARENT_ID},
				MainActivityDelegate.resolveBodyBottomConstraint(true, false, POSITION_RIGHT,
						CONTROL_PANEL_ID, NAV_BAR_ID));
	}

	@Test
	public void controlPanelBackgroundUsesOverlayOnlyInFullscreenVideoMode() {
		int defaultBgColor = 0xFF121212;
		// FRAME mode
		assertEquals(defaultBgColor,
				ControlPanelView.resolveBackgroundColor(false, false, defaultBgColor));
		assertEquals(defaultBgColor,
				ControlPanelView.resolveBackgroundColor(false, true, defaultBgColor));
		// BOTH (list-split) mode
		assertEquals(defaultBgColor,
				ControlPanelView.resolveBackgroundColor(true, true, defaultBgColor));
		// Fullscreen VIDEO mode
		assertEquals(VideoInfoView.OVERLAY_BG_COLOR,
				ControlPanelView.resolveBackgroundColor(true, false, defaultBgColor));
		assertEquals(0x99000000,
				ControlPanelView.resolveBackgroundColor(true, false, defaultBgColor));
	}
}
