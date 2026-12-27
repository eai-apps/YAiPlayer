package app.yaiplayer.navi;

/** Effective layout rules, independent of Android for regression testing. */
public final class LayoutPolicy {
    private LayoutPolicy() {}

    public static boolean isTvDevice(boolean televisionMode, boolean leanback, boolean touchscreen) {
        return televisionMode || (leanback && !touchscreen);
    }

    /**
     * A cheap TV box: it says neither "television" nor "leanback" and often claims a touch screen.
     * It has no telephony, a box-sized screen, and no real touch panel or no battery.
     */
    public static boolean isTvBox(boolean telephony, boolean touchPanel, boolean battery, int smallestWidthDp) {
        return !telephony && smallestWidthDp >= 480 && (!touchPanel || !battery);
    }

    public static boolean useTvLayout(String mode, boolean tvDevice, int windowWidthDp) {
        if (!tvDevice && windowWidthDp > 0 && windowWidthDp <= 640) return false;
        if ("TOUCH".equals(mode)) return false;
        if ("TV".equals(mode)) return true;
        return tvDevice;
    }
}
