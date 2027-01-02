package com.feurstagram.extension;

import android.content.Context;
import android.content.res.Resources;
import android.view.View;
import android.view.ViewGroup;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Instagram's views by resource name. Names survive a version bump, the numbers
 * behind them do not. The lookup by name walks the resource table, and the hiders
 * ask for the same dozen names on every layout pass, so each answer is kept: ids
 * cannot change while the process lives.
 */
final class Ids {

    private static final Map<String, Integer> KNOWN = new ConcurrentHashMap<>();

    private Ids() {}

    /** The id named {@code name}, or 0 when this Instagram has none. */
    static int of(Context context, String name) {
        Integer known = KNOWN.get(name);
        if (known != null) return known;
        Resources resources = context.getResources();
        int id = resources.getIdentifier(name, "id", context.getPackageName());
        // The clone renames the package, not always the resource table's.
        if (id == 0) id = resources.getIdentifier(name, "id", "com.instagram.android");
        KNOWN.put(name, id);
        return id;
    }

    /** The view named {@code name} under {@code parent}, or null. */
    static View find(View parent, String name) {
        if (parent == null) return null;
        int id = of(parent.getContext(), name);
        return id == 0 ? null : parent.findViewById(id);
    }

    static ViewGroup findGroup(View parent, String name) {
        View view = find(parent, name);
        return view instanceof ViewGroup ? (ViewGroup) view : null;
    }
}
