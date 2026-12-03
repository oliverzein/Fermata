package me.aap.fermata.addon.tv;

import org.junit.Assert;
import org.junit.Test;

/**
 * Unit tests for {@link TvDownloadManager} URL filtering and filename sanitization.
 */
public class TvDownloadManagerTest extends Assert {

	@Test
	public void testIsDownloadableUrl_xtreamMoviesAndSeries() {
		assertTrue(TvDownloadManager.isDownloadableUrl("http", "/movie/user/pass/12345.mp4"));
		assertTrue(TvDownloadManager.isDownloadableUrl("https", "/movie/user/pass/12345.mkv"));
		assertTrue(TvDownloadManager.isDownloadableUrl("http", "/movie/user/pass/12345"));
		assertTrue(TvDownloadManager.isDownloadableUrl("http", "/movie/user/pass/12345.ts"));
		assertTrue(TvDownloadManager.isDownloadableUrl("https", "/series/user/pass/999.mkv"));
		assertTrue(TvDownloadManager.isDownloadableUrl("http", "/series/user/pass/999.avi"));
		assertTrue(TvDownloadManager.isDownloadableUrl("https", "/vod/film.MP4?token=abc"));
		assertTrue(TvDownloadManager.isDownloadableUrl("https", "/audio/track.mp3"));
	}

	@Test
	public void testIsDownloadableUrl_rejectsLiveAndStreamingManifests() {
		assertFalse(TvDownloadManager.isDownloadableUrl("http", "/user/pass/12345"));
		assertFalse(TvDownloadManager.isDownloadableUrl("http", "/live/user/pass/12345.ts"));
		assertFalse(TvDownloadManager.isDownloadableUrl("http", "/user/pass/12345.ts"));
		assertFalse(TvDownloadManager.isDownloadableUrl("https", "/live/user/pass/12345.m3u8"));
		assertFalse(TvDownloadManager.isDownloadableUrl("https", "/movie/user/pass/12345.m3u8"));
		assertFalse(TvDownloadManager.isDownloadableUrl("https", "/stream/playlist.m3u"));
		assertFalse(TvDownloadManager.isDownloadableUrl("https", "/dash/manifest.mpd"));
		assertFalse(TvDownloadManager.isDownloadableUrl("https", "/smooth/stream.ism"));
	}

	@Test
	public void testIsDownloadableUrl_rejectsInvalidSchemesAndPaths() {
		assertFalse(TvDownloadManager.isDownloadableUrl("file", "/sdcard/Movies/test.mp4"));
		assertFalse(TvDownloadManager.isDownloadableUrl("smb", "/share/test.mp4"));
		assertFalse(TvDownloadManager.isDownloadableUrl("rtsp", "/live/stream"));
		assertFalse(TvDownloadManager.isDownloadableUrl(null, "/movie/u/p/1.mp4"));
		assertFalse(TvDownloadManager.isDownloadableUrl("https", null));
		assertFalse(TvDownloadManager.isDownloadableUrl("https", "/"));
		assertFalse(TvDownloadManager.isDownloadableUrl("https", ""));
	}

	@Test
	public void testBuildFileName_normalAndExtensionHandling() {
		assertEquals("Matrix (1999).mkv",
				TvDownloadManager.buildFileName("Matrix (1999)", "/movie/u/p/123.mkv"));
		assertEquals("Matrix (1999).mp4",
				TvDownloadManager.buildFileName("Matrix (1999)", "/movie/u/p/123"));
		assertEquals("Matrix.mp4",
				TvDownloadManager.buildFileName("Matrix.mp4", "/movie/u/p/123.mp4"));
		assertEquals("Matrix.mkv",
				TvDownloadManager.buildFileName("Matrix.MKV", "/movie/u/p/123.mkv?token=1"));
	}

	@Test
	public void testBuildFileName_sanitizationAndTruncation() {
		assertEquals("Movie Part 1 2 test.mp4",
				TvDownloadManager.buildFileName("Movie: Part 1 / 2? *test*", "/movie/u/p/1.mp4"));
		assertEquals("video.mp4",
				TvDownloadManager.buildFileName(null, "/movie/u/p/1.mp4"));
		assertEquals("video.mkv",
				TvDownloadManager.buildFileName("   ///...   ", "/movie/u/p/1.mkv"));

		String longTitle = "Überlanger Filmtitel mit Umlauten äöüß und Emojis \uD83C\uDFAC ".repeat(8);
		String built = TvDownloadManager.buildFileName(longTitle, "/movie/u/p/99.mkv");
		assertTrue(built.endsWith(".mkv"));
		assertTrue(built.length() <= 124);
		assertTrue(built.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 204);
		// Ensure no broken surrogate pairs
		for (int i = 0; i < built.length(); i++) {
			if (Character.isHighSurrogate(built.charAt(i))) {
				assertTrue(i + 1 < built.length() && Character.isLowSurrogate(built.charAt(i + 1)));
			}
		}
	}

	@Test
	public void testParseContentRange() {
		TvDownloadManager.ContentRange large = TvDownloadManager.parseContentRange("bytes 0-10485759/2147483648");
		assertNotNull(large);
		assertEquals(0L, large.start);
		assertEquals(10485759L, large.end);
		assertEquals(2147483648L, large.total);

		TvDownloadManager.ContentRange exact = TvDownloadManager.parseContentRange("Bytes 100-199/200");
		assertNotNull(exact);
		assertEquals(100L, exact.start);
		assertEquals(199L, exact.end);
		assertEquals(200L, exact.total);

		TvDownloadManager.ContentRange unknownTotal = TvDownloadManager.parseContentRange("bytes 0-99/*");
		assertNotNull(unknownTotal);
		assertEquals(0L, unknownTotal.start);
		assertEquals(99L, unknownTotal.end);
		assertEquals(-1L, unknownTotal.total);

		assertNull(TvDownloadManager.parseContentRange(null));
		assertNull(TvDownloadManager.parseContentRange("bytes */200"));
		assertNull(TvDownloadManager.parseContentRange("bytes 200-100/300"));
		assertNull(TvDownloadManager.parseContentRange("items 0-10/20"));
	}

	@Test
	public void testIsHlsContentType() {
		assertTrue(TvDownloadManager.isHlsContentType("application/vnd.apple.mpegurl"));
		assertTrue(TvDownloadManager.isHlsContentType("audio/mpegurl; charset=utf-8"));
		assertTrue(TvDownloadManager.isHlsContentType("application/x-mpegURL"));
		assertFalse(TvDownloadManager.isHlsContentType("video/x-matroska"));
		assertFalse(TvDownloadManager.isHlsContentType(null));
	}

	@Test
	public void testFormatBytes() {
		assertEquals("0 B", TvDownloadManager.formatBytes(0L));
		assertEquals("512 B", TvDownloadManager.formatBytes(512L));
		assertEquals("512 KB", TvDownloadManager.formatBytes(512L * 1024L));
		assertEquals("142.0 MB", TvDownloadManager.formatBytes(142L * 1024L * 1024L));
		assertEquals("1.85 GB", TvDownloadManager.formatBytes((long) (1.85 * 1024L * 1024L * 1024L)));
	}
}
