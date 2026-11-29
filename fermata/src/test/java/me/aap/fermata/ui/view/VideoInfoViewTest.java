package me.aap.fermata.ui.view;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class VideoInfoViewTest {
	@Test
	public void testResolveTitle_prefersMetadataThenDescriptionThenFallback() {
		assertEquals("", VideoInfoView.resolveTitle(null, null, null, null));
		assertEquals("", VideoInfoView.resolveTitle("  ", "\t", "", " "));
		assertEquals("Fallback", VideoInfoView.resolveTitle("Fallback", null, null, null));
		assertEquals("Fallback", VideoInfoView.resolveTitle("Fallback", " ", null, null));
		assertEquals("Desc Title", VideoInfoView.resolveTitle("Fallback", "Desc Title", null, null));
		assertEquals("Meta Title", VideoInfoView.resolveTitle("Fallback", "Desc Title", "Meta Title", null));
		assertEquals("Display Title", VideoInfoView.resolveTitle("Fallback", "Desc Title", "Meta Title", "Display Title"));
		assertEquals("Desc Title", VideoInfoView.resolveTitle("Fallback", "Desc Title", "  ", ""));
	}
}
