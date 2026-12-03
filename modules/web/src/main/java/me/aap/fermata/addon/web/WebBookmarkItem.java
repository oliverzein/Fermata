package me.aap.fermata.addon.web;

import static me.aap.utils.async.Completed.completed;

import android.support.v4.media.MediaMetadataCompat;

import androidx.annotation.NonNull;

import me.aap.fermata.media.lib.ExtPlayable;
import me.aap.fermata.media.lib.ExtRoot;
import me.aap.fermata.media.lib.MediaLib;
import me.aap.fermata.media.pref.BrowsableItemPrefs;
import me.aap.utils.async.FutureSupplier;
import me.aap.utils.text.SharedTextBuilder;
import me.aap.utils.vfs.generic.GenericFileSystem;

/**
 * Playable wrapper for web URLs stored in Fermata Favorites.
 */
class WebBookmarkItem extends ExtPlayable {
	static final String SCHEME = "webfav";
	private final String url;
	private final String title;

	WebBookmarkItem(@NonNull MediaLib lib, @NonNull String url, @NonNull String title) {
		super(idForUrl(url), new ExtRoot(SCHEME, lib), GenericFileSystem.getInstance().create(url));
		this.url = url;
		this.title = title;
	}

	static String idForUrl(@NonNull String url) {
		return SCHEME + ':' + url;
	}

	@NonNull
	String getUrl() {
		return url;
	}

	@Override
	protected FutureSupplier<String> buildTitle(int seqNum, BrowsableItemPrefs parentPrefs) {
		return completed(title);
	}

	@Override
	protected String buildSubtitle(MediaMetadataCompat md, SharedTextBuilder tb) {
		return url;
	}

	@Override
	public int getIcon() {
		return me.aap.fermata.R.drawable.bookmark_filled;
	}
}
