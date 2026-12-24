package app.yaiplayer.navi.ui;

import android.content.Context;

import app.yaiplayer.navi.Prefs;

/** Many TVs cut a few percent off every edge. Nothing that matters is drawn there. */
final class Edges {
    private Edges() {}

    static int horizontal(Context context) {
        return Math.round(context.getResources().getDisplayMetrics().widthPixels * share(context));
    }

    static int vertical(Context context) {
        return Math.round(context.getResources().getDisplayMetrics().heightPixels * share(context));
    }

    private static float share(Context context) {
        Prefs prefs = new Prefs(context);
        return prefs.useTvLayout(context) ? prefs.edgePercent() / 100f : 0f;
    }
}
