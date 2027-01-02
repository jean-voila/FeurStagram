package com.feurstagram.extension;

import android.util.Log;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Where a hook ends up when Instagram is not shaped as it expects. A hook never
 * takes Instagram down, but it must not fail in silence either: each place is
 * logged once per run, so a bug report's logcat names the feature that broke
 * ({@code adb logcat -s FeurStagram}).
 */
final class Failures {

    static final String TAG = "FeurStagram";

    private static final Set<String> SEEN = Collections.synchronizedSet(new HashSet<String>());

    private Failures() {}

    static void report(String where, Throwable cause) {
        if (SEEN.add(where)) Log.w(TAG, where + " failed", cause);
    }
}
