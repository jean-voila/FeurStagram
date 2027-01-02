package com.feurstagram.extension;

import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * What FeurStagram redoes each time Instagram lays a window out: one listener per
 * window running a list of steps in order, rather than a listener per feature. A
 * step that fails is reported once and does not keep the next ones from running.
 */
final class LayoutPasses {

    interface Step {
        void run() throws Exception;
    }

    private final List<String> names = new ArrayList<>();
    private final List<Step> steps = new ArrayList<>();

    LayoutPasses then(String name, Step step) {
        names.add(name);
        steps.add(step);
        return this;
    }

    /** Run the steps on every layout pass of {@code view}'s window. */
    void installOn(View view) {
        view.getViewTreeObserver().addOnGlobalLayoutListener(this::runAll);
    }

    private void runAll() {
        for (int i = 0; i < steps.size(); i++) {
            try {
                steps.get(i).run();
            } catch (Throwable t) {
                Failures.report(names.get(i), t);
            }
        }
    }
}
