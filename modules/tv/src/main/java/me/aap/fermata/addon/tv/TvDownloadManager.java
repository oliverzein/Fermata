package me.aap.fermata.addon.tv;

import static me.aap.fermata.util.Utils.dynCtx;

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.content.res.ResourcesCompat;

import java.io.File;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

import me.aap.fermata.addon.tv.m3u.TvM3uTrackItem;
import me.aap.utils.app.App;
import me.aap.utils.io.FileUtils;
import me.aap.utils.log.Log;
import me.aap.utils.net.http.HttpHeader;
import me.aap.utils.resource.Rid;
import me.aap.utils.ui.UiUtils;

/**
 * Manages M3U / Xtream VOD downloads via {@link TvDownloadService}.
 */
public final class TvDownloadManager {
	static final String SUBFOLDER = "Fermata";
	private static final int MAX_BASE_CHARS = 120;
	private static final int MAX_BASE_UTF8_BYTES = 200;
	private static final Pattern ILLEGAL_CHARS = Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}]+");
	private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");

	private static final Set<String> MEDIA_EXTENSIONS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
			"mp4", "mkv", "avi", "mov", "m4v", "webm", "flv", "wmv", "mpg", "mpeg", "3gp", "3g2", "m2ts",
			"mp3", "m4a", "flac", "ogg", "aac", "opus", "wav"
	)));

	private static final Set<String> STREAM_EXTENSIONS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
			"m3u8", "m3u", "mpd", "ism"
	)));

	static final ConcurrentHashMap<String, DownloadTask> ACTIVE_BY_URL = new ConcurrentHashMap<>();
	static final ConcurrentHashMap<Long, DownloadTask> ACTIVE_BY_ID = new ConcurrentHashMap<>();
	static final ConcurrentLinkedQueue<DownloadTask> QUEUE = new ConcurrentLinkedQueue<>();
	private static final AtomicLong NEXT_ID = new AtomicLong(1L);

	static final class DownloadTask {
		final long id;
		final String url;
		final String displayName;
		final String fileName;
		@Nullable
		final String userAgent;
		volatile boolean cancelled;
		volatile HttpURLConnection activeConn;

		DownloadTask(long id, String url, String displayName, String fileName, @Nullable String userAgent) {
			this.id = id;
			this.url = url;
			this.displayName = displayName;
			this.fileName = fileName;
			this.userAgent = userAgent;
		}
	}

	static final class ContentRange {
		final long start;
		final long end;
		final long total;

		ContentRange(long start, long end, long total) {
			this.start = start;
			this.end = end;
			this.total = total;
		}
	}

	private TvDownloadManager() {
	}

	public static boolean isDownloadable(@Nullable TvM3uTrackItem track) {
		if (track == null) return false;
		Rid rid = track.getResource().getRid();
		return (rid != null) && isDownloadableUrl(rid.getScheme(), rid.getPath());
	}

	static boolean isDownloadableUrl(@Nullable String scheme, @Nullable String path) {
		if ((scheme == null) || (path == null)) return false;
		if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) return false;

		String cleanPath = stripQueryAndFragment(path).trim();
		if (cleanPath.isEmpty() || "/".equals(cleanPath)) return false;

		String lowerPath = cleanPath.toLowerCase(Locale.ROOT);
		String ext = extractExtension(lowerPath);
		if ((ext != null) && STREAM_EXTENSIONS.contains(ext)) return false;

		boolean isVodPath = lowerPath.contains("/movie/") || lowerPath.contains("/series/");
		if ("ts".equals(ext)) return isVodPath;
		if ((ext != null) && MEDIA_EXTENSIONS.contains(ext)) return true;
		return isVodPath;
	}

	static String buildFileName(@Nullable String rawTitle, @Nullable String urlPath) {
		String ext = null;
		if (urlPath != null) {
			String e = extractExtension(stripQueryAndFragment(urlPath).toLowerCase(Locale.ROOT));
			if ((e != null) && (MEDIA_EXTENSIONS.contains(e) || "ts".equals(e))) ext = e;
		}
		if (ext == null) ext = "mp4";

		String base = sanitizeBaseName(rawTitle, ext);
		return base + '.' + ext;
	}

	@Nullable
	static ContentRange parseContentRange(@Nullable String header) {
		if (header == null) return null;
		String s = header.trim();
		if (!s.regionMatches(true, 0, "bytes ", 0, 6)) return null;
		String spec = s.substring(6).trim();
		int slash = spec.indexOf('/');
		int dash = spec.indexOf('-');
		if ((dash <= 0) || (slash <= dash + 1) || (slash >= spec.length() - 1)) return null;

		try {
			long start = Long.parseLong(spec.substring(0, dash).trim());
			long end = Long.parseLong(spec.substring(dash + 1, slash).trim());
			String totalPart = spec.substring(slash + 1).trim();
			long total = "*".equals(totalPart) ? -1L : Long.parseLong(totalPart);
			if ((start < 0) || (end < start)) return null;
			if ((total != -1L) && (total <= end)) return null;
			return new ContentRange(start, end, total);
		} catch (NumberFormatException ex) {
			return null;
		}
	}

	static boolean isHlsContentType(@Nullable String contentType) {
		if (contentType == null) return false;
		String lower = contentType.toLowerCase(Locale.ROOT);
		return lower.contains("mpegurl") || lower.contains("vnd.apple.mpegurl");
	}

	static String formatBytes(long bytes) {
		if (bytes < 0) bytes = 0;
		if (bytes < 1024L) return bytes + " B";
		if (bytes < 1024L * 1024L) {
			return String.format(Locale.ROOT, "%.0f KB", bytes / 1024.0);
		}
		if (bytes < 1024L * 1024L * 1024L) {
			return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
		}
		return String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
	}

	static String resolveMimeType(String fileName) {
		String ext = FileUtils.getFileExtension(fileName);
		String mime = FileUtils.getMimeTypeFromExtension(ext);
		if (mime != null) return mime;
		if (ext != null) {
			switch (ext.toLowerCase(Locale.ROOT)) {
				case "mkv":
					return "video/x-matroska";
				case "mp4":
				case "m4v":
					return "video/mp4";
				case "ts":
				case "m2ts":
					return "video/mp2t";
				case "flv":
					return "video/x-flv";
			}
		}
		return "application/octet-stream";
	}

	private static String sanitizeBaseName(@Nullable String rawTitle, String ext) {
		if (rawTitle == null) return "video";
		String s = ILLEGAL_CHARS.matcher(rawTitle).replaceAll(" ");
		s = MULTI_SPACE.matcher(s).replaceAll(" ").trim();
		s = stripLeadingTrailingDotsAndSpaces(s);

		String suffix = '.' + ext;
		if (s.length() > suffix.length() && s.toLowerCase(Locale.ROOT).endsWith(suffix)) {
			s = stripLeadingTrailingDotsAndSpaces(s.substring(0, s.length() - suffix.length()));
		}

		if (s.isEmpty()) return "video";
		s = truncateUtf8Safe(s, MAX_BASE_CHARS, MAX_BASE_UTF8_BYTES);
		s = stripLeadingTrailingDotsAndSpaces(s);
		return s.isEmpty() ? "video" : s;
	}

	private static String truncateUtf8Safe(String s, int maxChars, int maxBytes) {
		int len = Math.min(s.length(), maxChars);
		if ((len > 0) && (len < s.length()) && Character.isHighSurrogate(s.charAt(len - 1))) {
			len--;
		}
		String sub = s.substring(0, len);
		while ((sub.getBytes(StandardCharsets.UTF_8).length > maxBytes) && (len > 0)) {
			len--;
			if ((len > 0) && Character.isHighSurrogate(sub.charAt(len - 1))) {
				len--;
			}
			sub = sub.substring(0, len);
		}
		return sub;
	}

	private static String stripLeadingTrailingDotsAndSpaces(String s) {
		int start = 0;
		int end = s.length();
		while ((start < end) && ((s.charAt(start) == '.') || Character.isWhitespace(s.charAt(start)))) {
			start++;
		}
		while ((end > start) && ((s.charAt(end - 1) == '.') || Character.isWhitespace(s.charAt(end - 1)))) {
			end--;
		}
		return s.substring(start, end);
	}

	private static String stripQueryAndFragment(String path) {
		int q = path.indexOf('?');
		int h = path.indexOf('#');
		int cut = -1;
		if (q >= 0 && h >= 0) cut = Math.min(q, h);
		else if (q >= 0) cut = q;
		else if (h >= 0) cut = h;
		return (cut >= 0) ? path.substring(0, cut) : path;
	}

	@Nullable
	private static String extractExtension(String lowerPath) {
		int slash = lowerPath.lastIndexOf('/');
		int dot = lowerPath.lastIndexOf('.');
		if ((dot <= slash) || (dot >= lowerPath.length() - 1)) return null;
		return lowerPath.substring(dot + 1);
	}

	public static long findActiveDownloadId(@NonNull Context ctx, @Nullable TvM3uTrackItem track) {
		if (!isDownloadable(track)) return -1L;
		String targetUrl = track.getResource().getRid().toString();
		DownloadTask t = ACTIVE_BY_URL.get(targetUrl);
		return ((t != null) && !t.cancelled) ? t.id : -1L;
	}

	public static boolean cancel(@NonNull Context ctx, @Nullable TvM3uTrackItem track) {
		if (track == null) return false;
		long id = findActiveDownloadId(ctx, track);
		if (id == -1L) return false;
		return cancelById(ctx, id);
	}

	static boolean cancelById(@NonNull Context ctx, long id) {
		DownloadTask task = ACTIVE_BY_ID.remove(id);
		if (task == null) return false;

		task.cancelled = true;
		ACTIVE_BY_URL.remove(task.url, task);
		QUEUE.remove(task);

		HttpURLConnection conn = task.activeConn;
		if (conn != null) {
			App.get().execute(() -> {
				try {
					conn.disconnect();
				} catch (Throwable ignored) {
				}
			});
		}

		Context dctx = dynCtx(ctx);
		showToast(dctx, dctx.getString(R.string.tv_download_cancelled, task.displayName));
		return true;
	}

	static void finishTask(DownloadTask task) {
		ACTIVE_BY_ID.remove(task.id, task);
		ACTIVE_BY_URL.remove(task.url, task);
		task.activeConn = null;
	}

	public static void downloadWithConfirm(@NonNull Context uiCtx, @Nullable TvM3uTrackItem track) {
		if (!isDownloadable(track)) return;
		Context dctx = dynCtx(uiCtx);
		String displayName = safeDisplayName(track);

		if (findActiveDownloadId(uiCtx, track) != -1L) {
			showToast(dctx, dctx.getString(R.string.tv_download_already_running, displayName));
			return;
		}

		Rid rid = track.getResource().getRid();
		String fileName = buildFileName(track.getName(), rid.getPath());

		if (existsInTargetFolder(uiCtx, fileName)) {
			Drawable icon = ResourcesCompat.getDrawable(dctx.getResources(), R.drawable.download, dctx.getTheme());
			UiUtils.showQuestion(
					uiCtx,
					dctx.getString(R.string.tv_download_exists_title),
					dctx.getString(R.string.tv_download_exists_msg, fileName),
					icon
			).onSuccess(v -> enqueueSingle(uiCtx, track, fileName, true));
		} else {
			enqueueSingle(uiCtx, track, fileName, true);
		}
	}

	public static void downloadBatch(@NonNull Context ctx, @NonNull List<TvM3uTrackItem> tracks) {
		if (tracks.isEmpty()) return;
		Context dctx = dynCtx(ctx);
		int started = 0;

		for (TvM3uTrackItem track : tracks) {
			if (!isDownloadable(track)) continue;
			if (findActiveDownloadId(ctx, track) != -1L) continue;
			Rid rid = track.getResource().getRid();
			String fileName = buildFileName(track.getName(), rid.getPath());
			if (enqueueSingle(ctx, track, fileName, false) != -1L) {
				started++;
			}
		}

		if (started > 0) {
			showToast(dctx, dctx.getString(R.string.tv_downloads_started, started));
		} else {
			showToast(dctx, dctx.getString(R.string.tv_download_already_running, safeDisplayName(tracks.get(0))));
		}
	}

	private static long enqueueSingle(Context ctx, TvM3uTrackItem track, String fileName, boolean showToast) {
		Context appCtx = ctx.getApplicationContext();
		Context dctx = dynCtx(ctx);
		String displayName = safeDisplayName(track);
		String url = track.getResource().getRid().toString();

		String ua = track.getUserAgent();
		if ((ua == null) || ua.trim().isEmpty()) {
			ua = HttpHeader.USER_AGENT.getDefaultValue();
		}

		DownloadTask task = new DownloadTask(NEXT_ID.getAndIncrement(), url, displayName, fileName, ua);
		if (ACTIVE_BY_URL.putIfAbsent(url, task) != null) {
			if (showToast) {
				showToast(dctx, dctx.getString(R.string.tv_download_already_running, displayName));
			}
			return -1L;
		}
		ACTIVE_BY_ID.put(task.id, task);

		boolean queuedBehind = !QUEUE.isEmpty();
		QUEUE.offer(task);

		try {
			ContextCompat.startForegroundService(appCtx, new Intent(appCtx, TvDownloadService.class));
			if (showToast) {
				int msgRes = queuedBehind ? R.string.tv_download_queued : R.string.tv_download_started;
				showToast(dctx, dctx.getString(msgRes, displayName));
			}
			return task.id;
		} catch (Exception ex) {
			QUEUE.remove(task);
			finishTask(task);
			Log.e(ex, "Failed to start TvDownloadService for ", displayName);
			showToast(dctx, dctx.getString(R.string.tv_download_error_start, ex.getClass().getSimpleName()));
			return -1L;
		}
	}

	private static boolean existsInTargetFolder(Context ctx, String fileName) {
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
			String relSlash = Environment.DIRECTORY_DOWNLOADS + "/" + SUBFOLDER + "/";
			String relNoSlash = Environment.DIRECTORY_DOWNLOADS + "/" + SUBFOLDER;
			String[] projection = {MediaStore.Downloads._ID};
			String selection = MediaStore.MediaColumns.DISPLAY_NAME + "=? AND ("
					+ MediaStore.MediaColumns.RELATIVE_PATH + "=? OR "
					+ MediaStore.MediaColumns.RELATIVE_PATH + "=?)";
			String[] args = {fileName, relSlash, relNoSlash};

			try (Cursor c = ctx.getContentResolver().query(
					MediaStore.Downloads.EXTERNAL_CONTENT_URI, projection, selection, args, null)) {
				return (c != null) && c.moveToFirst();
			} catch (Exception ex) {
				Log.d(ex, "MediaStore existence check failed");
				return false;
			}
		} else {
			File dir = ctx.getApplicationContext().getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
			return (dir != null) && new File(dir, fileName).isFile();
		}
	}

	private static String safeDisplayName(TvM3uTrackItem track) {
		String name = track.getName();
		if (name == null) return "Video";
		String trimmed = MULTI_SPACE.matcher(ILLEGAL_CHARS.matcher(name).replaceAll(" ")).replaceAll(" ").trim();
		if (trimmed.isEmpty() || trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
			return "Video";
		}
		return trimmed;
	}

	static void showToast(Context ctx, String msg) {
		Context appCtx = ctx.getApplicationContext();
		App.get().getHandler().post(() -> Toast.makeText(appCtx, msg, Toast.LENGTH_LONG).show());
	}
}
