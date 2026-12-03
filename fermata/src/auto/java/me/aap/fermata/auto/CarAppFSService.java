package me.aap.fermata.auto;

import static android.os.SystemClock.uptimeMillis;
import static android.view.MotionEvent.ACTION_CANCEL;
import static android.view.MotionEvent.ACTION_DOWN;
import static android.view.MotionEvent.ACTION_MOVE;
import static android.view.MotionEvent.ACTION_UP;
import static me.aap.utils.async.Completed.completed;

import android.content.Context;
import android.content.Intent;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.Surface;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.car.app.AppManager;
import androidx.car.app.CarAppService;
import androidx.car.app.CarContext;
import androidx.car.app.Screen;
import androidx.car.app.Session;
import androidx.car.app.SessionInfo;
import androidx.car.app.SurfaceCallback;
import androidx.car.app.SurfaceContainer;
import androidx.car.app.model.Action;
import androidx.car.app.model.ActionStrip;
import androidx.car.app.model.Template;
import androidx.car.app.navigation.model.NavigationTemplate;
import androidx.car.app.validation.HostValidator;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

import me.aap.fermata.FermataApplication;
import me.aap.fermata.media.service.FermataMediaServiceConnection;
import me.aap.fermata.media.service.MediaSessionCallback;
import me.aap.utils.async.FutureSupplier;
import me.aap.utils.concurrent.HandlerExecutor;
import me.aap.utils.function.Cancellable;
import me.aap.utils.log.Log;
import me.aap.utils.ui.activity.AppActivity;

/**
 * Android Auto {@link CarAppService} (navigation category) rendering Fermata's native UI via
 * {@link FermataPresentation} on a private {@link VirtualDisplay}.
 */
public class CarAppFSService extends CarAppService {
	private static final long SCROLL_UP_DELAY_MS = 250;
	private FermataMediaServiceConnection mediaService;

	FutureSupplier<FermataMediaServiceConnection> getOrConnectMediaService(AppActivity a) {
		FermataMediaServiceConnection s = mediaService;
		if ((s != null) && s.isConnected()) return completed(s);
		return FermataMediaServiceConnection.connect(a).main().map(c -> {
			mediaService = c;
			return c;
		});
	}

	@Override
	public void onDestroy() {
		Log.d("Destroying CarAppFSService: " + this);
		FermataMediaServiceConnection s = mediaService;
		mediaService = null;
		if (s != null) {
			MediaSessionCallback cb = s.getMediaSessionCallback();
			if ((cb != null) && cb.isPlaying()) cb.onPause();
			s.disconnect();
		}
		super.onDestroy();
	}

	@NonNull
	@Override
	public HostValidator createHostValidator() {
		return HostValidator.ALLOW_ALL_HOSTS_VALIDATOR;
	}

	@NonNull
	@Override
	public Session onCreateSession(@NonNull SessionInfo sessionInfo) {
		return new Session() {
			@NonNull
			@Override
			public Screen onCreateScreen(@NonNull Intent intent) {
				return new AutoFSScreen(getCarContext());
			}
		};
	}

	private final class AutoFSScreen extends Screen
			implements SurfaceCallback, DefaultLifecycleObserver {
		private final HandlerExecutor handler = FermataApplication.get().getHandler();
		private VirtualDisplay virtualDisplay;
		private FermataPresentation presentation;
		private int vdWidth;
		private int vdHeight;
		private int vdDpi;
		private boolean screenStarted;
		private boolean screenResumed;
		private float scrollStartX;
		private float scrollStartY;
		private float scrollX;
		private float scrollY;
		private long scrollDownTime;
		private long scrollMoveTime;
		private Cancellable scrollUp;

		AutoFSScreen(@NonNull CarContext ctx) {
			super(ctx);
			getLifecycle().addObserver(this);
			ctx.getCarService(AppManager.class).setSurfaceCallback(this);
			ctx.getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
				@Override
				public void handleOnBackPressed() {
					if (presentation != null) presentation.onBackPressed();
				}
			});
			Log.i("AutoFSScreen created. API level: ", ctx.getCarAppApiLevel());
		}

		@NonNull
		@Override
		public Template onGetTemplate() {
			return new NavigationTemplate.Builder()
					.setActionStrip(new ActionStrip.Builder().addAction(Action.PAN).build())
					.build();
		}

		@Override
		public void onSurfaceAvailable(@NonNull SurfaceContainer sc) {
			Surface surface = sc.getSurface();
			int w = sc.getWidth();
			int h = sc.getHeight();
			if ((surface == null) || (w <= 0) || (h <= 0)) return;
			int dpi = (sc.getDpi() > 0) ? sc.getDpi() :
					getCarContext().getResources().getDisplayMetrics().densityDpi;
			scrollStartX = w / 2f;
			scrollStartY = h / 2f;

			if (virtualDisplay == null) {
				DisplayManager dm =
						(DisplayManager) getCarContext().getSystemService(Context.DISPLAY_SERVICE);
				if (dm == null) {
					Log.e("DisplayManager unavailable in CarContext");
					return;
				}
				virtualDisplay = dm.createVirtualDisplay("FermataAutoFS", w, h, dpi, surface,
						DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY |
								DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION);
				if (virtualDisplay == null) {
					Log.e("Failed to create FermataAutoFS VirtualDisplay");
					return;
				}
				vdWidth = w;
				vdHeight = h;
				vdDpi = dpi;
				presentation = new FermataPresentation(getCarContext(), virtualDisplay.getDisplay(),
						CarAppFSService.this);
				presentation.show();
				if (screenResumed) presentation.onHostResume();
				else if (screenStarted) presentation.onHostStart();
			} else {
				if ((w != vdWidth) || (h != vdHeight) || (dpi != vdDpi)) {
					virtualDisplay.resize(w, h, dpi);
					vdWidth = w;
					vdHeight = h;
					vdDpi = dpi;
				}
				virtualDisplay.setSurface(surface);
				if (presentation != null) {
					if (!presentation.isShowing()) presentation.show();
					if (screenResumed) presentation.onHostResume();
				}
			}
		}

		@Override
		public void onSurfaceDestroyed(@NonNull SurfaceContainer sc) {
			cancelActiveScroll(true);
			if (virtualDisplay != null) virtualDisplay.setSurface(null);
			if (presentation != null) presentation.onHostPause();
		}

		@Override
		public void onStart(@NonNull LifecycleOwner owner) {
			screenStarted = true;
			if (presentation != null) presentation.onHostStart();
		}

		@Override
		public void onResume(@NonNull LifecycleOwner owner) {
			screenStarted = true;
			screenResumed = true;
			if (presentation != null) presentation.onHostResume();
		}

		@Override
		public void onPause(@NonNull LifecycleOwner owner) {
			screenResumed = false;
			cancelActiveScroll(true);
			if (presentation != null) presentation.onHostPause();
		}

		@Override
		public void onStop(@NonNull LifecycleOwner owner) {
			screenResumed = false;
			screenStarted = false;
			if (presentation != null) presentation.onHostStop();
		}

		@Override
		public void onDestroy(@NonNull LifecycleOwner owner) {
			cancelActiveScroll(true);
			getCarContext().getCarService(AppManager.class).setSurfaceCallback(null);
			if (presentation != null) {
				presentation.onHostDestroy();
				try {
					presentation.dismiss();
				} catch (Exception err) {
					Log.d(err);
				}
				presentation = null;
			}
			if (virtualDisplay != null) {
				virtualDisplay.release();
				virtualDisplay = null;
			}
		}

		@Override
		public void onClick(float x, float y) {
			cancelActiveScroll(true);
			long now = uptimeMillis();
			dispatchMotion(now, now, ACTION_DOWN, x, y);
			dispatchMotion(now, now + 10, ACTION_UP, x, y);
		}

		@Override
		public void onScroll(float distanceX, float distanceY) {
			long time = uptimeMillis();
			scrollMoveTime = time;
			if (scrollUp == null) {
				scrollX = scrollStartX;
				scrollY = scrollStartY;
				scrollDownTime = time;
				if (!dispatchMotion(time, time, ACTION_DOWN, scrollX, scrollY)) return;
				scheduleScrollUp(SCROLL_UP_DELAY_MS);
			}
			scrollX -= distanceX;
			scrollY -= distanceY;
			dispatchMotion(scrollDownTime, time, ACTION_MOVE, scrollX, scrollY);
		}

		@Override
		public void onFling(float velocityX, float velocityY) {
			if (scrollUp != null) {
				scrollUp.cancel();
				scrollUp = null;
				dispatchMotion(scrollDownTime, uptimeMillis(), ACTION_UP, scrollX, scrollY);
			}
		}

		@Override
		public void onScale(float focusX, float focusY, float scaleFactor) {
			scrollStartX = focusX;
			scrollStartY = focusY;
		}

		private void scheduleScrollUp(long delay) {
			scrollUp = handler.schedule(() -> {
				if (scrollUp == null) return;
				long time = uptimeMillis();
				long end = scrollMoveTime + SCROLL_UP_DELAY_MS;
				if (end > time) {
					scheduleScrollUp(end - time);
				} else {
					scrollUp = null;
					dispatchMotion(scrollDownTime, time, ACTION_UP, scrollX, scrollY);
				}
			}, delay);
		}

		private void cancelActiveScroll(boolean sendCancel) {
			if (scrollUp != null) {
				scrollUp.cancel();
				scrollUp = null;
				if (sendCancel) {
					dispatchMotion(scrollDownTime, uptimeMillis(), ACTION_CANCEL, scrollX, scrollY);
				}
			}
		}

		private boolean dispatchMotion(long downTime, long eventTime, int action, float x, float y) {
			if (presentation == null) return false;
			MotionEvent e = MotionEvent.obtain(downTime, eventTime, action, x, y, 0);
			try {
				e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
				return presentation.dispatchTouch(e);
			} finally {
				e.recycle();
			}
		}
	}
}
