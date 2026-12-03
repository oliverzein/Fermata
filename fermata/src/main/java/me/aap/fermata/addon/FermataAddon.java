package me.aap.fermata.addon;

import android.content.Context;
import android.content.Intent;

import androidx.annotation.IdRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import me.aap.fermata.BuildConfig;
import me.aap.fermata.media.lib.DefaultMediaLib;
import me.aap.fermata.media.lib.MediaLib.Item;
import me.aap.fermata.ui.activity.MainActivityDelegate;
import me.aap.utils.async.FutureSupplier;
import me.aap.utils.misc.ChangeableCondition;
import me.aap.utils.pref.PreferenceSet;
import me.aap.utils.pref.PreferenceStore;

/**
 * @author Andrey Pavlenko
 */
public interface FermataAddon {

	@IdRes
	int getAddonId();

	@NonNull
	AddonInfo getInfo();

	default void contributeSettings(Context ctx, PreferenceStore store, PreferenceSet set,
																	ChangeableCondition visibility) {
	}

	default void install() {
	}

	default void uninstall() {
		stop();
	}

	default void start() {
	}

	default void stop() {
	}

	default boolean handleIntent(MainActivityDelegate a, Intent intent) {
		return false;
	}

	@Nullable
	default FutureSupplier<? extends Item> getItem(DefaultMediaLib lib, @Nullable String scheme, String id) {
		return null;
	}

	default boolean openItem(MainActivityDelegate a, Item i) {
		return false;
	}

	@NonNull
	static AddonInfo findAddonInfo(String name) {
		boolean cn = name.indexOf('.') > 0;
		for (AddonInfo ai : BuildConfig.ADDONS) {
			if (name.equals(cn ? ai.className : ai.moduleName)) return ai;
		}
		throw new RuntimeException("Addon not found: " + name);
	}
}
