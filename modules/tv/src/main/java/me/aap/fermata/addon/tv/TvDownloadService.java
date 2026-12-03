package me.aap.fermata.addon.tv;

import static me.aap.fermata.util.Utils.dynCtx;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.IBinder;
import android.provider.MediaStore;

import androidx.annotation.Keep;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.ServiceCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import me.aap.fermata.addon.tv.TvDownloadManager.ContentRange;
import me.aap.fermata.addon.tv.TvDownloadManager.DownloadTask;
import me.aap.utils.io.IoUtils;
import me.aap.utils.log.Log;

/**
 * Foreground service downloading M3U / Xtream VOD files sequentially via {@link HttpURLConnection}.
 * Supports HTTP 200 OK as well as HTTP 206 Partial Content (both full-length and bounded chunks),
 * cross-protocol redirects, and automatic Range-based retries.
 */
@Keep
public class TvDownloadService extends Service {
	static final String ACTION_CANCEL = "me.aap.fermata.addon.tv.ACTION_CANCEL";
	static final String EXTRA_TASK_ID = "task_id";
	private static final String CHANNEL_ID = "me.aap.fermata.tv.download";
	private static final int PROGRESS_NOTIF_ID = 7301;
	private static final AtomicInteger RESULT_NOTIF_ID = new AtomicInteger(7310);

	private static final int CONNECT_TIMEOUT_MS = 20_000;
	private static final int READ_TIMEOUT_MS = 30_000;
	private static final int MAX_REDIRECTS = 10;
	private static final int MAX_RETRIES = 4;
	private static final int BUFFER_SIZE = 64 * 1024;
	private static final long PROGRESS_THROTTLE_MS = 500L;

	private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "TvVodDownload");
		t.setDaemon(true);
		return t;
	});
	private volatile DownloadTask currentTask;
	private volatile boolean draining;

	@Override
	public void onCreate() {
		super.onCreate();
		ensureChannel();
	}

	@Override
	public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
		if ((intent != null) && ACTION_CANCEL.equals(intent.getAction())) {
			long id = intent.getLongExtra(EXTRA_TASK_ID, -1L);
			TvDownloadManager.cancelById(this, id);
			DownloadTask cur = currentTask;
			if (((cur == null) || cur.cancelled) && TvDownloadManager.QUEUE.isEmpty()) {
				stopForegroundAndSelf();
			}
			return START_NOT_STICKY;
		}

		DownloadTask cur = currentTask;
		DownloadTask notifTask = (cur != null) ? cur : TvDownloadManager.QUEUE.peek();
		String title = (notifTask != null) ? notifTask.displayName : getString(me.aap.fermata.R.string.app_name);
		long taskId = (notifTask != null) ? notifTask.id : -1L;
		startForegroundCompat(buildProgressNotification(title, -1L, -1L, taskId));

		scheduleDrain();
		return START_NOT_STICKY;
	}

	@Override
	public void onTimeout(int startId, int fgsType) {
		Log.w("TvDownloadService timed out; cancelling active downloads");
		cancelAll();
		stopForegroundAndSelf(startId);
	}

	@Override
	public void onDestroy() {
		cancelAll();
		executor.shutdownNow();
		super.onDestroy();
	}

	@Nullable
	@Override
	public IBinder onBind(Intent intent) {
		return null;
	}

	private void cancelAll() {
		TvDownloadManager.DownloadTask q;
		while ((q = TvDownloadManager.QUEUE.poll()) != null) {
			TvDownloadManager.cancelById(this, q.id);
		}
		DownloadTask cur = currentTask;
		if (cur != null) {
			TvDownloadManager.cancelById(this, cur.id);
		}
	}

	private synchronized void scheduleDrain() {
		if (draining) return;
		draining = true;
		executor.execute(this::drainQueue);
	}

	private void drainQueue() {
		try {
			for (; ; ) {
				DownloadTask task = TvDownloadManager.QUEUE.poll();
				if (task == null) {
					synchronized (this) {
						task = TvDownloadManager.QUEUE.poll();
						if (task == null) {
							draining = false;
							stopForegroundAndSelf();
							return;
						}
					}
				}
				if (task.cancelled) {
					TvDownloadManager.finishTask(task);
					continue;
				}
				currentTask = task;
				try {
					runDownload(task);
				} finally {
					currentTask = null;
					TvDownloadManager.finishTask(task);
				}
			}
		} catch (Throwable ex) {
			Log.e(ex, "Unexpected failure in TvDownloadService loop");
			synchronized (this) {
				draining = false;
			}
			stopForegroundAndSelf();
		}
	}

	private void runDownload(DownloadTask task) {
		Context dctx = dynCtx(this);
		updateProgressNotification(task.displayName, 0L, -1L, task.id);

		OutputTarget target = null;
		boolean completed = false;
		try {
			target = createOutputTarget(task);
			downloadLoop(task, target);
			if (!task.cancelled) {
				target.commit();
				completed = true;
				String okMsg = dctx.getString(R.string.tv_download_complete, task.displayName);
				notifyResult(task.displayName, okMsg);
				TvDownloadManager.showToast(dctx, okMsg);
			}
		} catch (Exception ex) {
			if (!task.cancelled) {
				Log.e(ex, "VOD download failed for ", task.displayName);
				String reason = formatFailureReason(ex);
				String failMsg = dctx.getString(R.string.tv_download_failed, task.displayName, reason);
				notifyResult(task.displayName, failMsg);
				TvDownloadManager.showToast(dctx, failMsg);
			}
		} finally {
			if (target != null) {
				if (!completed) target.abort();
				else IoUtils.close(target);
			}
		}
	}

	private void downloadLoop(DownloadTask task, OutputTarget target) throws IOException {
		long bytesWritten = 0L;
		long totalBytes = -1L;
		int retries = 0;
		String currentUrl = task.url;
		byte[] buf = new byte[BUFFER_SIZE];
		long lastNotifMs = 0L;

		for (; ; ) {
			if (task.cancelled) return;
			HttpURLConnection conn = null;
			long chunkBytes = 0L;
			try {
				OpenedConnection opened = openConnection(currentUrl, task.userAgent, bytesWritten);
				conn = opened.conn;
				currentUrl = opened.finalUrl;
				task.activeConn = conn;

				int code = conn.getResponseCode();
				if ((code != HttpURLConnection.HTTP_OK) && (code != HttpURLConnection.HTTP_PARTIAL)) {
					if (!currentUrl.equals(task.url) && (retries < MAX_RETRIES)) {
						retries++;
						currentUrl = task.url;
						closeQuietly(conn);
						task.activeConn = null;
						sleepBackoff(retries);
						continue;
					}
					throw new HttpStatusException(code);
				}

				if (TvDownloadManager.isHlsContentType(conn.getContentType())) {
					throw new IOException("HLS playlist is not a downloadable file");
				}

				if (code == HttpURLConnection.HTTP_PARTIAL) {
					ContentRange cr = TvDownloadManager.parseContentRange(conn.getHeaderField("Content-Range"));
					if (cr != null) {
						if (cr.total > 0) totalBytes = cr.total;
						if (bytesWritten > 0) {
							if (cr.start == 0L) {
								target.resetToStart();
								bytesWritten = 0L;
							} else if (cr.start != bytesWritten) {
								throw new IOException("Unexpected Content-Range start: " + cr.start);
							}
						}
					} else if (bytesWritten == 0L) {
						long cl = conn.getContentLengthLong();
						if (cl > 0) totalBytes = cl;
					} else {
						throw new IOException("HTTP 206 missing Content-Range on resume");
					}
				} else {
					if (bytesWritten > 0) {
						target.resetToStart();
						bytesWritten = 0L;
					}
					long cl = conn.getContentLengthLong();
					if (cl > 0) totalBytes = cl;
				}

				try (InputStream in = conn.getInputStream()) {
					int n;
					while (!task.cancelled && ((n = in.read(buf)) != -1)) {
						if (n == 0) continue;
						target.out.write(buf, 0, n);
						bytesWritten += n;
						chunkBytes += n;

						long now = System.currentTimeMillis();
						if ((now - lastNotifMs) >= PROGRESS_THROTTLE_MS) {
							lastNotifMs = now;
							updateProgressNotification(task.displayName, bytesWritten, totalBytes, task.id);
						}
					}
				}

				if (task.cancelled) return;

				if ((totalBytes > 0) && (bytesWritten < totalBytes)) {
					if (chunkBytes > 0) {
						retries = 0;
						continue;
					}
					if (retries < MAX_RETRIES) {
						retries++;
						currentUrl = task.url;
						sleepBackoff(retries);
						continue;
					}
					throw new IOException("Incomplete download (" + bytesWritten + "/" + totalBytes + ")");
				}

				if (bytesWritten == 0L) {
					throw new IOException("Empty response");
				}

				updateProgressNotification(task.displayName, bytesWritten, totalBytes, task.id);
				return;
			} catch (IOException ex) {
				if (task.cancelled) return;
				if (ex instanceof HttpStatusException) {
					int sc = ((HttpStatusException) ex).statusCode;
					if ((sc >= 400) && (sc < 500) && (sc != 408) && (sc != 429)) throw ex;
				}
				if (retries >= MAX_RETRIES) throw ex;
				retries++;
				currentUrl = task.url;
				Log.w(ex, "Retrying VOD download (", retries, "/", MAX_RETRIES, ") at byte ", bytesWritten);
				sleepBackoff(retries);
			} finally {
				task.activeConn = null;
				closeQuietly(conn);
			}
		}
	}

	private OpenedConnection openConnection(String startUrl, @Nullable String userAgent, long offset)
			throws IOException {
		String url = startUrl;
		for (int i = 0; i <= MAX_REDIRECTS; i++) {
			URL u = new URL(url);
			HttpURLConnection conn = (HttpURLConnection) u.openConnection();
			conn.setInstanceFollowRedirects(false);
			conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
			conn.setReadTimeout(READ_TIMEOUT_MS);
			conn.setRequestProperty("Accept", "*/*");
			conn.setRequestProperty("Accept-Encoding", "identity");
			if ((userAgent != null) && !userAgent.isEmpty()) {
				conn.setRequestProperty("User-Agent", userAgent);
			}
			if (offset > 0) {
				conn.setRequestProperty("Range", "bytes=" + offset + "-");
			}

			int code = conn.getResponseCode();
			if ((code == HttpURLConnection.HTTP_MOVED_PERM)
					|| (code == HttpURLConnection.HTTP_MOVED_TEMP)
					|| (code == HttpURLConnection.HTTP_SEE_OTHER)
					|| (code == 307)
					|| (code == 308)) {
				String loc = conn.getHeaderField("Location");
				closeQuietly(conn);
				if ((loc == null) || loc.trim().isEmpty()) {
					throw new IOException("Redirect without Location header");
				}
				url = new URL(u, loc.trim()).toString();
				continue;
			}
			return new OpenedConnection(conn, url);
		}
		throw new IOException("Too many redirects");
	}

	private OutputTarget createOutputTarget(DownloadTask task) throws IOException {
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
			return new MediaStoreTarget(getContentResolver(), task.fileName);
		}
		File dir = getApplicationContext().getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
		if ((dir == null) || (!dir.isDirectory() && !dir.mkdirs())) {
			throw new IOException("Download directory unavailable");
		}
		return new FileTarget(dir, task.fileName);
	}

	private void ensureChannel() {
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
		NotificationManager nm = getSystemService(NotificationManager.class);
		if (nm == null) return;
		Context dctx = dynCtx(this);
		NotificationChannel ch = new NotificationChannel(
				CHANNEL_ID,
				dctx.getString(R.string.tv_download_channel_name),
				NotificationManager.IMPORTANCE_LOW
		);
		nm.createNotificationChannel(ch);
	}

	private void startForegroundCompat(Notification notif) {
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
			startForeground(PROGRESS_NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
		} else {
			startForeground(PROGRESS_NOTIF_ID, notif);
		}
	}

	private void stopForegroundAndSelf() {
		ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
		stopSelf();
	}

	private void stopForegroundAndSelf(int startId) {
		ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
		stopSelf(startId);
	}

	private void updateProgressNotification(String title, long bytesWritten, long totalBytes, long taskId) {
		notifySafe(PROGRESS_NOTIF_ID, buildProgressNotification(title, bytesWritten, totalBytes, taskId));
	}

	private Notification buildProgressNotification(String title, long bytesWritten, long totalBytes, long taskId) {
		Context dctx = dynCtx(this);
		NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL_ID)
				.setSmallIcon(me.aap.fermata.R.drawable.notification)
				.setContentTitle(title)
				.setOnlyAlertOnce(true)
				.setOngoing(true)
				.setSilent(true);

		if (bytesWritten <= 0L) {
			b.setContentText(dctx.getString(R.string.tv_download_connecting));
			b.setProgress(0, 0, true);
		} else if (totalBytes > 0L) {
			int pct = (int) Math.min(100L, (bytesWritten * 100L) / totalBytes);
			b.setContentText(TvDownloadManager.formatBytes(bytesWritten) + " / "
					+ TvDownloadManager.formatBytes(totalBytes) + " (" + pct + "%)");
			b.setProgress(100, pct, false);
		} else {
			b.setContentText(TvDownloadManager.formatBytes(bytesWritten));
			b.setProgress(0, 0, true);
		}

		if (taskId > 0L) {
			Intent cancelIntent = new Intent(this, TvDownloadService.class)
					.setAction(ACTION_CANCEL)
					.putExtra(EXTRA_TASK_ID, taskId);
			PendingIntent pi = PendingIntent.getService(
					this,
					(int) (taskId & 0x7FFFFFFFL),
					cancelIntent,
					PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
			);
			b.addAction(0, dctx.getString(R.string.tv_download_cancel_action), pi);
		}

		return b.build();
	}

	private void notifyResult(String title, String message) {
		Notification n = new NotificationCompat.Builder(this, CHANNEL_ID)
				.setSmallIcon(me.aap.fermata.R.drawable.notification)
				.setContentTitle(title)
				.setContentText(message)
				.setAutoCancel(true)
				.build();
		notifySafe(RESULT_NOTIF_ID.getAndIncrement(), n);
	}

	private void notifySafe(int id, Notification n) {
		try {
			NotificationManagerCompat.from(this).notify(id, n);
		} catch (SecurityException ex) {
			Log.d(ex, "POST_NOTIFICATIONS denied");
		}
	}

	private static String formatFailureReason(Exception ex) {
		if (ex instanceof HttpStatusException) {
			return "HTTP " + ((HttpStatusException) ex).statusCode;
		}
		String msg = ex.getMessage();
		if ((msg != null) && !msg.isEmpty() && !msg.contains("http://") && !msg.contains("https://")) {
			return msg;
		}
		return ex.getClass().getSimpleName();
	}

	private static void sleepBackoff(int retry) {
		try {
			Thread.sleep(1500L * retry);
		} catch (InterruptedException ignored) {
			Thread.currentThread().interrupt();
		}
	}

	private static void closeQuietly(@Nullable HttpURLConnection conn) {
		if (conn != null) {
			try {
				conn.disconnect();
			} catch (Throwable ignored) {
			}
		}
	}

	private static final class OpenedConnection {
		final HttpURLConnection conn;
		final String finalUrl;

		OpenedConnection(HttpURLConnection conn, String finalUrl) {
			this.conn = conn;
			this.finalUrl = finalUrl;
		}
	}

	private static final class HttpStatusException extends IOException {
		final int statusCode;

		HttpStatusException(int statusCode) {
			super("HTTP " + statusCode);
			this.statusCode = statusCode;
		}
	}

	private abstract static class OutputTarget implements AutoCloseable {
		OutputStream out;

		abstract void resetToStart() throws IOException;

		abstract void commit() throws IOException;

		abstract void abort();

		@Override
		public void close() {
			IoUtils.close(out);
			out = null;
		}
	}

	private static final class MediaStoreTarget extends OutputTarget {
		private final ContentResolver resolver;
		private final String fileName;
		private Uri uri;

		MediaStoreTarget(ContentResolver resolver, String fileName) throws IOException {
			this.resolver = resolver;
			this.fileName = fileName;
			this.uri = insertPending(resolver, fileName);
			this.out = openStream(uri, "w");
		}

		private static Uri insertPending(ContentResolver resolver, String fileName) throws IOException {
			ContentValues cv = new ContentValues();
			cv.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
			cv.put(MediaStore.MediaColumns.MIME_TYPE, TvDownloadManager.resolveMimeType(fileName));
			cv.put(MediaStore.MediaColumns.RELATIVE_PATH,
					Environment.DIRECTORY_DOWNLOADS + "/" + TvDownloadManager.SUBFOLDER);
			cv.put(MediaStore.MediaColumns.IS_PENDING, 1);

			Uri inserted = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
			if (inserted == null) {
				throw new IOException("Failed to create MediaStore entry");
			}
			return inserted;
		}

		private OutputStream openStream(Uri u, String mode) throws IOException {
			OutputStream os = resolver.openOutputStream(u, mode);
			if (os == null) throw new IOException("Failed to open output stream");
			return os;
		}

		@Override
		void resetToStart() throws IOException {
			IoUtils.close(out);
			out = null;
			try {
				out = openStream(uri, "wt");
			} catch (Exception ex) {
				deleteUri(uri);
				uri = insertPending(resolver, fileName);
				out = openStream(uri, "w");
			}
		}

		@Override
		void commit() throws IOException {
			if (out != null) {
				out.flush();
				out.close();
				out = null;
			}
			ContentValues cv = new ContentValues();
			cv.put(MediaStore.MediaColumns.IS_PENDING, 0);
			resolver.update(uri, cv, null, null);
		}

		@Override
		void abort() {
			close();
			deleteUri(uri);
		}

		private void deleteUri(@Nullable Uri u) {
			if (u == null) return;
			try {
				resolver.delete(u, null, null);
			} catch (Exception ignored) {
			}
		}
	}

	private static final class FileTarget extends OutputTarget {
		private final File dir;
		private final String fileName;
		private final File tmpFile;

		FileTarget(File dir, String fileName) throws IOException {
			this.dir = dir;
			this.fileName = fileName;
			this.tmpFile = new File(dir, fileName + ".incomplete");
			this.out = new FileOutputStream(tmpFile, false);
		}

		@Override
		void resetToStart() throws IOException {
			IoUtils.close(out);
			out = new FileOutputStream(tmpFile, false);
		}

		@Override
		void commit() throws IOException {
			if (out != null) {
				out.flush();
				out.close();
				out = null;
			}
			File dst = uniqueFile(dir, fileName);
			if (!tmpFile.renameTo(dst)) {
				throw new IOException("Failed to rename downloaded file");
			}
		}

		@Override
		void abort() {
			close();
			//noinspection ResultOfMethodCallIgnored
			tmpFile.delete();
		}

		private static File uniqueFile(File dir, String fileName) {
			File f = new File(dir, fileName);
			if (!f.exists()) return f;
			int dot = fileName.lastIndexOf('.');
			String base = (dot > 0) ? fileName.substring(0, dot) : fileName;
			String ext = (dot > 0) ? fileName.substring(dot) : "";
			for (int i = 1; i < 1000; i++) {
				File cand = new File(dir, base + " (" + i + ")" + ext);
				if (!cand.exists()) return cand;
			}
			return new File(dir, System.currentTimeMillis() + "_" + fileName);
		}
	}
}
