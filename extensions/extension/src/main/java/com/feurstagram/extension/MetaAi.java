package com.feurstagram.extension;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * "AI" under Blocked surfaces (on by default): takes Meta AI out of search. The
 * Muse button of the profile header goes with the other header buttons
 * ({@link Hiders}). Every hook leaves Instagram's value alone while the block is off.
 *
 * <ul>
 *   <li>Search tab: the answer above the results, and its mention in the box's hint.</li>
 *   <li>Messages search: its AI sections, before and after typing, the hint, and the bar's Meta AI
 *   button, which becomes the plain search glyph.</li>
 * </ul>
 */
public final class MetaAi {

    private MetaAi() {}

    /**
     * Whether a row of a list is Meta AI's answer above the search results. Its
     * list model is obfuscated, so the Meta AI patch rewrites this body with a
     * check for it.
     */
    static boolean isAnswerRow(Object row) {
        return false;
    }

    /** The Messages search's sections that are about AI, by Instagram's own names. */
    private static final List<String> SECTIONS = Arrays.asList(
            "AI_AGENTS", "SUGGESTED_UGC_AI_AGENTS", "META_AI_PROMPTS");

    /**
     * The section a row of the Messages search opens (it is that section's header),
     * or null for any other row. Body written by the patch.
     */
    static String sectionOpenedBy(Object row) {
        return null;
    }

    /**
     * Called with every list update an {@code IgRecyclerViewAdapter} applies, so that
     * the list never makes room for what goes: the answer above the results, and the
     * AI sections the Messages search offers before anything is typed (issue #174),
     * each from its header to the next one.
     */
    public static void onListUpdate(Object update) {
        if (!Config.isAiBlocked()) return;
        boolean[] inAiSection = new boolean[1];
        Hiders.removeRows(update, row -> {
            String section = sectionOpenedBy(row);
            if (section != null) inAiSection[0] = SECTIONS.contains(section);
            return inAiSection[0] || isAnswerRow(row);
        });
    }

    /**
     * Called with the results of a Messages search before they are sorted into
     * sections: without Meta AI's answer and prompts, its section, which only shows
     * when it has rows, is left out.
     */
    public static List<?> withoutSearchResults(List<?> results) {
        try {
            if (results == null || !Config.isAiBlocked()) return results;
            List<Object> kept = new ArrayList<>(results.size());
            for (Object result : results) {
                String type = result == null ? "" : result.getClass().getName();
                if (!type.equals("com.instagram.model.direct.DirectSearchMetaAIResponse")
                        && !type.equals("com.instagram.model.direct.DirectSearchPrompt")) {
                    kept.add(result);
                }
            }
            return kept.size() == results.size() ? results : kept;
        } catch (Throwable t) {
            Failures.report("Meta AI search results", t);
            return results;
        }
    }

    /** Called with each hint of the Messages search bar ("Search or ask Meta AI"). */
    public static String searchBarHint(String hint) {
        try {
            Context context = Config.getAppContext();
            return Config.isAiBlocked() && context != null ? search(context) : hint;
        } catch (Throwable t) {
            Failures.report("Meta AI search hint", t);
            return hint;
        }
    }

    /**
     * Called with a search bar as Instagram's search controller adds it to the
     * screen. A bar showing the Meta AI button is a Meta AI search bar: its hint
     * becomes the box's own label ("Search"), the button sending the query to Meta
     * AI is left as empty room, and the Meta AI button, which stands where the bar's
     * hidden search glyph would be, gets the glyph's icon and no longer opens Meta
     * AI, so the bar keeps its layout.
     */
    public static void plainSearchIcon(View bar) {
        try {
            if (bar == null || !Config.isAiBlocked()) return;
            View button = Ids.find(bar, "meta_ai_search_btn");
            if (!(button instanceof ImageView) || button.getVisibility() != View.VISIBLE) return;
            View box = Ids.find(bar, "search_bar_real_field");
            if (box instanceof TextView) ((TextView) box).setHint(plainHint((TextView) box));
            View send = Ids.find(bar, "meta_ai_share_button");
            if (send != null && send.getVisibility() == View.VISIBLE) send.setVisibility(View.INVISIBLE);

            View glyph = Ids.find(bar, "search_bar_glyph");
            if (!(glyph instanceof ImageView)) return;
            ImageView ai = (ImageView) button;
            ImageView plain = (ImageView) glyph;
            Drawable icon = plain.getDrawable();
            if (icon == null || icon.getConstantState() == null) return;
            ai.setImageDrawable(icon.getConstantState().newDrawable(bar.getResources()).mutate());
            ai.setImageTintList(plain.getImageTintList());
            ai.setColorFilter(plain.getColorFilter());
            ai.setOnClickListener(null);
            ai.setClickable(false);
            ai.setContentDescription(null);
            ai.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        } catch (Throwable t) {
            Failures.report("Meta AI search button", t);
        }
    }

    /** Keep the Search tab's box on a plain hint instead of "Search with Meta AI". */
    static void addSteps(LayoutPasses passes, ViewGroup root) {
        // Only hints changed here are put back.
        Map<TextView, CharSequence> changed = new WeakHashMap<>();
        passes.then("Search tab hint", () -> {
            if (!Config.isAiBlocked()) {
                for (Map.Entry<TextView, CharSequence> entry : changed.entrySet()) {
                    entry.getKey().setHint(entry.getValue());
                }
                changed.clear();
                return;
            }
            // Only the Search tab's box: it sits in the layout of the hints shown in
            // turn, while other screens reuse the box's id with hints of their own.
            View scope = Ids.find(root.getRootView(), "action_bar_search_hints_text_layout");
            View found = Ids.find(scope, "action_bar_search_edit_text");
            if (!(found instanceof TextView)) return;
            TextView box = (TextView) found;
            CharSequence hint = box.getHint();
            if (hint == null) return;
            String plain = plainHint(box);
            if (hint.toString().equals(plain)) return;
            if (!changed.containsKey(box)) changed.put(box, hint);
            box.setHint(plain);
        });
    }

    /**
     * A search box's own accessibility label, which Instagram translates with the
     * rest of the app, or Android's "Search" when it has none of its own.
     */
    private static String plainHint(TextView box) {
        CharSequence label = box.getContentDescription();
        CharSequence hint = box.getHint();
        boolean own = label != null && label.length() > 0
                && !(hint != null && label.toString().equals(hint.toString()));
        return own ? label.toString() : search(box.getContext());
    }

    private static String search(Context context) {
        return context.getString(android.R.string.search_go);
    }
}
