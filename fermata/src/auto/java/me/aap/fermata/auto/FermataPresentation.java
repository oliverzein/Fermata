package me.aap.fermata.auto;

import static me.aap.utils.async.Completed.completed;
import static me.aap.utils.async.Completed.failed;
import static me.aap.utils.ui.UiUtils.showAlert;

import android.app.Presentation;
import android.content.Context;
import android.content.Intent;
import android.content.res.Resources.Theme;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Display;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.FragmentController;
import androidx.fragment.app.FragmentHostCallback;
import androidx.fragment.app.FragmentManager;

import me.aap.fermata.media.service.FermataMediaServiceConnection;
import me.aap.fermata.ui.activity.FermataActivity;
import me.aap.fermata.ui.activity.MainActivityDelegate;
import me.aap.utils.async.FutureSupplier;
import me.aap.utils.function.Function;
import me.aap.utils.function.Supplier;
import me.aap.utils.log.Log;
import me.aap.utils.ui.activity.ActivityDelegate;
import me.aap.utils.ui.activity.ActivityDestroyedException;

/**
 * Presentation hosting the native Fermata Auto UI on a virtual display for {@link CarAppFSService}.
 */
public class FermataPresentation extends Presentation implements FermataActivity {
	private final CarAppFSService service;
	private final Handler mainHandler;
	@SuppressWarnings("unchecked")
	@NonNull
	private FutureSupplier<MainActivityDelegate> delegate =
			(FutureSupplier<MainActivityDelegate>) NO_DELEGATE;
	private FragmentController fragmentController;
	private Function<Context, ActivityDelegate> ctxToDelegate;
	private boolean delegateCreated;
	private boolean hostStarted;
	private boolean hostResumed;
	private boolean destroyed;

	public FermataPresentation(@NonNull Context outerContext, @NonNull Display display,
														 @NonNull CarAppFSService service) {
		super(MainActivityDelegate.attachBaseContext(outerContext), display,
				MainActivityDelegate.getThemeResId(outerContext, true));
		this.service = service;
		this.mainHandler = new Handler(Looper.getMainLooper());
	}

	@Override
	public void show() {
		try {
			super.show();
		} catch (WindowManager.BadTokenException err) {
			Log.e(err, "Presentation.show() failed with BadTokenException; attempting overlay fallback");
			Window w = getWindow();
			if ((w != null) && Settings.canDrawOverlays(getContext())) {
				w.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
				super.show();
			} else {
				throw err;
			}
		}
	}

	@Override
	protected void onCreate(Bundle savedInstanceState) {
		requestWindowFeature(Window.FEATURE_NO_TITLE);
		super.onCreate(savedInstanceState);
		Window w = getWindow();
		if (w != null) {
			w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
		}
		fragmentController = FragmentController.createController(new HostCallback());
		fragmentController.attachHost(null);
		fragmentController.dispatchCreate();

		delegate = service.getOrConnectMediaService(this)
				.onFailure(err -> {
					if (!destroyed) {
						Log.e(err, "Failed to connect FermataMediaService");
						showAlert(getContext(), String.valueOf(err));
					}
				})
				.then(c -> initDelegate(savedInstanceState, c));
	}

	private FutureSupplier<MainActivityDelegate> initDelegate(
			@Nullable Bundle savedInstanceState, FermataMediaServiceConnection s) {
		if (destroyed) return failed(new ActivityDestroyedException());
		MainActivityDelegate d = new MainActivityDelegate(this, s.createBinder());
		ctxToDelegate = ctx -> d;
		ActivityDelegate.setContextToDelegate(ctxToDelegate);
		delegate = completed(d);
		d.onActivityCreate(savedInstanceState);
		delegateCreated = true;

		if (fragmentController != null) {
			fragmentController.dispatchActivityCreated();
			if (hostStarted) fragmentController.dispatchStart();
			if (hostResumed) {
				fragmentController.dispatchResume();
				d.onActivityResume();
			}
		}

		return completed(d);
	}

	public void onHostStart() {
		if (destroyed || hostStarted) return;
		hostStarted = true;
		if (delegateCreated && (fragmentController != null)) {
			fragmentController.dispatchStart();
		}
	}

	public void onHostResume() {
		if (destroyed) return;
		onHostStart();
		if (hostResumed) return;
		hostResumed = true;
		if (delegateCreated) {
			if (fragmentController != null) fragmentController.dispatchResume();
			getActivityDelegate().onSuccess(MainActivityDelegate::onActivityResume);
		}
	}

	public void onHostPause() {
		if (!hostResumed) return;
		hostResumed = false;
		if (delegateCreated && (fragmentController != null)) {
			fragmentController.dispatchPause();
		}
	}

	public void onHostStop() {
		onHostPause();
		if (!hostStarted) return;
		hostStarted = false;
		if (delegateCreated) {
			if (fragmentController != null) fragmentController.dispatchStop();
			getActivityDelegate().onSuccess(d -> d.getMediaSessionCallback().onCarScreenLeft());
		}
	}

	@SuppressWarnings("unchecked")
	public void onHostDestroy() {
		if (destroyed) return;
		destroyed = true;
		onHostStop();
		if (fragmentController != null) {
			fragmentController.dispatchDestroy();
			fragmentController = null;
		}
		Function<Context, ActivityDelegate> mapped = ctxToDelegate;
		ctxToDelegate = null;
		FutureSupplier<MainActivityDelegate> curDelegate = delegate;
		delegate = (FutureSupplier<MainActivityDelegate>) NO_DELEGATE;
		curDelegate.onSuccess(MainActivityDelegate::onActivityDestroy).thenRun(() -> {
			if ((mapped != null) && (ActivityDelegate.getContextToDelegate() == mapped)) {
				ActivityDelegate.setContextToDelegate(null);
			}
		});
	}

	public boolean dispatchTouch(@NonNull MotionEvent e) {
		if (destroyed) return false;
		Window w = getWindow();
		View decor = (w != null) ? w.peekDecorView() : null;
		return (decor != null) && decor.dispatchTouchEvent(e);
	}

	@Override
	public void onBackPressed() {
		getActivityDelegate().onSuccess(MainActivityDelegate::onBackPressed);
	}

	@NonNull
	@Override
	public FutureSupplier<MainActivityDelegate> getActivityDelegate() {
		return delegate;
	}

	@Override
	public Theme getTheme() {
		return getContext().getTheme();
	}

	@Override
	public void setTheme(int resid) {
		getContext().setTheme(resid);
	}

	@NonNull
	@Override
	public FragmentManager getSupportFragmentManager() {
		return fragmentController.getSupportFragmentManager();
	}

	@Override
	public boolean isCarActivity() {
		return true;
	}

	@Override
	public boolean isFinishing() {
		return destroyed;
	}

	@Override
	public void setRequestedOrientation(int requestedOrientation) {
	}

	@Override
	public void recreate() {
	}

	@Override
	public void finish() {
		getActivityDelegate().onSuccess(MainActivityDelegate::onActivityFinish);
	}

	@Override
	public Intent getIntent() {
		return new Intent(Intent.ACTION_MAIN);
	}

	@Override
	public void startActivity(Intent intent, @Nullable Bundle options) {
		if (intent == null) return;
		intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
		try {
			getContext().startActivity(intent, options);
		} catch (Exception err) {
			Log.e(err, "Failed to start activity from FermataPresentation: ", intent);
		}
	}

	@Override
	public FutureSupplier<Intent> startActivityForResult(Supplier<Intent> intent) {
		return failed(new UnsupportedOperationException());
	}

	@Override
	public FutureSupplier<int[]> checkPermissions(String... perms) {
		return failed(new UnsupportedOperationException());
	}

	private final class HostCallback extends FragmentHostCallback<FermataPresentation> {
		HostCallback() {
			super(FermataPresentation.this.getContext(), mainHandler, 0);
		}

		@NonNull
		@Override
		public FermataPresentation onGetHost() {
			return FermataPresentation.this;
		}

		@Nullable
		@Override
		public View onFindViewById(int id) {
			return FermataPresentation.this.findViewById(id);
		}

		@Override
		public boolean onHasView() {
			Window w = getWindow();
			return (w != null) && (w.peekDecorView() != null);
		}

		@NonNull
		@Override
		public LayoutInflater onGetLayoutInflater() {
			return FermataPresentation.this.getLayoutInflater()
					.cloneInContext(FermataPresentation.this.getContext());
		}
	}
}
