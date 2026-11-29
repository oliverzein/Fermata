package me.aap.fermata.ui.view;

import static me.aap.utils.text.TextUtils.isNullOrBlank;

import android.content.Context;
import android.support.v4.media.MediaDescriptionCompat;
import android.support.v4.media.MediaMetadataCompat;
import android.util.AttributeSet;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.constraintlayout.widget.ConstraintLayout;

import com.google.android.material.textview.MaterialTextView;

import me.aap.fermata.R;
import me.aap.fermata.media.engine.MediaEngine;
import me.aap.fermata.media.engine.StreamEngine;
import me.aap.fermata.media.lib.MediaLib.PlayableItem;
import me.aap.fermata.media.lib.MediaLib.StreamItem;
import me.aap.fermata.media.service.FermataServiceUiBinder;
import me.aap.fermata.ui.activity.MainActivityDelegate;
import me.aap.fermata.ui.activity.MainActivityListener;
import me.aap.utils.async.FutureSupplier;

/**
 * @author Andrey Pavlenko
 */
public class VideoInfoView extends ConstraintLayout
		implements MainActivityListener, FermataServiceUiBinder.Listener {
	public static final int OVERLAY_BG_COLOR = 0x99000000;

	public VideoInfoView(@NonNull Context context, @Nullable AttributeSet attrs) {
		this(context, attrs, 0);
	}

	public VideoInfoView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
		super(context, attrs, defStyleAttr);
		inflate(context, R.layout.video_info_layout, this);
		getActivity().onSuccess(a -> {
			a.addBroadcastListener(this, ACTIVITY_DESTROY);
			a.getMediaServiceBinder().addBroadcastListener(this);
			setBackgroundColor(OVERLAY_BG_COLOR);
			onPlayableChanged(null, a.getCurrentPlayable());
		});
	}

	@Override
	public void setVisibility(int visibility) {
		if (visibility == VISIBLE) {
			getTitleView().setSelected(true);
			getActivity().onSuccess(a -> {
				MediaEngine eng = a.getMediaServiceBinder().getCurrentEngine();
				if (eng == null) return;
				PlayableItem i = eng.getSource();
				if ((i instanceof StreamItem) && !(eng instanceof StreamEngine)) onPlayableChanged(i, i);
			});
		}

		super.setVisibility(visibility);
	}

	@Override
	public void onActivityEvent(MainActivityDelegate a, long e) {
		if (handleActivityDestroyEvent(a, e)) a.getMediaServiceBinder().removeBroadcastListener(this);
	}

	@Override
	public void onPlayableChanged(PlayableItem oldItem, PlayableItem newItem) {
		if ((newItem == null) || !newItem.isVideo()) {
			setVisibility(GONE);
			return;
		}

		FutureSupplier<MediaDescriptionCompat> getDsc = newItem.getMediaDescription();
		FutureSupplier<MediaMetadataCompat> getMd = newItem.getMediaData();
		setData(newItem, getDsc, getMd);
	}

	public void setData(PlayableItem item, FutureSupplier<MediaDescriptionCompat> getDsc,
											FutureSupplier<MediaMetadataCompat> getMd) {
		if (getDsc.isDone() && !getDsc.isFailed()) {
			MediaDescriptionCompat dsc = getDsc.getOrThrow();

			if (getMd.isDone() && !getMd.isFailed()) {
				setTitle(resolveTitle(item, dsc, getMd.getOrThrow()));
			} else {
				setTitle(resolveTitle(item, dsc, null));
				getMd.main().onSuccess(md -> getActivity().onSuccess(a -> {
					if (isCurrent(a, item)) setTitle(resolveTitle(item, dsc, md));
				}));
			}
		} else {
			setTitle(resolveTitle(item, null, null));

			getDsc.main().onSuccess(dsc -> getActivity().onSuccess(a -> {
				if (isCurrent(a, item)) {
					setTitle(resolveTitle(item, dsc, null));
					getMd.main().onSuccess(md -> {
						if (isCurrent(a, item)) setTitle(resolveTitle(item, dsc, md));
					});
				}
			}));
		}
	}

	public void setDescription(PlayableItem item, MediaDescriptionCompat md) {
		if (md == null) return;
		setTitle(resolveTitle(item, md, null));
	}

	public void setMetadata(PlayableItem item, MediaMetadataCompat md) {
		if (md == null) return;
		String title = resolveTitle(null, null, md);
		if (!isNullOrBlank(title)) {
			setTitle(title);
		} else if (isNullOrBlank(getTitleView().getText())) {
			setTitle(resolveTitle(item, null, md));
		}
	}

	static String resolveTitle(@Nullable PlayableItem item, @Nullable MediaDescriptionCompat dsc,
														 @Nullable MediaMetadataCompat md) {
		String itemName = (item != null) ? item.getName() : null;
		CharSequence dscTitle = (dsc != null) ? dsc.getTitle() : null;
		String mdTitle = (md != null) ? md.getString(MediaMetadataCompat.METADATA_KEY_TITLE) : null;
		String mdDisplayTitle = (md != null)
				? md.getString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE) : null;
		return resolveTitle(itemName, dscTitle, mdTitle, mdDisplayTitle);
	}

	static String resolveTitle(@Nullable String itemName, @Nullable CharSequence dscTitle,
														 @Nullable String mdTitle, @Nullable String mdDisplayTitle) {
		if (!isNullOrBlank(mdDisplayTitle)) return mdDisplayTitle;
		if (!isNullOrBlank(mdTitle)) return mdTitle;
		if (!isNullOrBlank(dscTitle)) return dscTitle.toString();
		if (!isNullOrBlank(itemName)) return itemName;
		return "";
	}

	private void setTitle(String title) {
		MaterialTextView tv = getTitleView();
		tv.setText(title);
		tv.setSelected(true);
	}

	private boolean isCurrent(MainActivityDelegate a, PlayableItem i) {
		return (a.getCurrentPlayable() == i);
	}

	private MaterialTextView getTitleView() {
		return findViewById(R.id.media_item_title);
	}

	private FutureSupplier<MainActivityDelegate> getActivity() {
		return MainActivityDelegate.getActivityDelegate(getContext());
	}
}
