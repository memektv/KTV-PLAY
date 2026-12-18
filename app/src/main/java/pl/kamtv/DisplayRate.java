package pl.kamtv;

import android.app.Activity;
import android.content.Context;
import android.util.Log;
import android.view.Display;
import android.view.WindowManager;

import java.util.Arrays;

/**
 * Matches the display refresh rate to the channel: European TV is 25/50 fps, and on a 60 Hz output
 * frames are shown for uneven times (judder). I measure the frame rate from the frame timestamps,
 * because MPEG-TS does not carry it.
 */
final class DisplayRate {
    private static final String TAG = "KamRate";
    private static final String PREF = "match_rate";

    /**
     * Display mode KamTV switched to (0 = system default). Shared by every KamTV window: each one applies it
     * in onResume, so moving between screens (menu, Settings, profile forms) never drops back to 60 Hz and blinks.
     */
    private static volatile int chosenMode;

    private final Activity a;
    private final long[] ts = new long[41];
    private int n;
    private volatile boolean measuring;

    DisplayRate(Activity a) { this.a = a; }

    static boolean enabled(Context c) { return ProfileStore.prefs(c).getBoolean(PREF, true); }

    static void setEnabled(Context c, boolean on) { ProfileStore.prefs(c).edit().putBoolean(PREF, on).apply(); }

    /** A new stream starts: measure again. */
    void restart() {
        n = 0;
        measuring = enabled(a);
    }

    /** Called on the playback thread for every frame about to be shown. */
    void onFrame(long presentationTimeUs) {
        if (!measuring) return;
        if (n > 0 && presentationTimeUs <= ts[n - 1]) { n = 0; return; }   // seek or discontinuity
        ts[n++] = presentationTimeUs;
        if (n < ts.length) return;
        measuring = false;
        long[] d = new long[ts.length - 1];
        for (int i = 0; i < d.length; i++) d[i] = ts[i + 1] - ts[i];
        Arrays.sort(d);
        long median = d[d.length / 2];
        if (median <= 0 || median > 200_000) return;
        float fps = 1_000_000f / median;
        a.runOnUiThread(() -> apply(fps));
    }

    private void apply(float fps) {
        if (!enabled(a) || a.isFinishing()) return;
        Display d = a.getWindowManager().getDefaultDisplay();
        Display.Mode cur = d.getMode();
        Display.Mode best = null;
        for (Display.Mode m : d.getSupportedModes()) {
            if (m.getPhysicalWidth() != cur.getPhysicalWidth() || m.getPhysicalHeight() != cur.getPhysicalHeight()) continue;
            float r = m.getRefreshRate();
            if (r > 61f) continue;
            float mult = r / fps;
            int k = Math.round(mult);
            // e.g. 25 fps -> 50 Hz, 23.976 -> 23.976 Hz, 29.97 -> 59.94 Hz; 50 vs 59.94 is not a match
            if (k < 1 || Math.abs(mult - k) > 0.003f * k) continue;
            if (best == null || r > best.getRefreshRate()) best = m;
        }
        Log.i(TAG, "content " + fps + " fps, display " + cur.getRefreshRate() + " Hz -> "
                + (best == null ? "no matching mode" : best.getRefreshRate() + " Hz (mode " + best.getModeId() + ")"));
        KamLog.i("display", "content " + fps + " fps, display " + cur.getRefreshRate() + " Hz -> "
                + (best == null ? "no matching mode" : best.getRefreshRate() + " Hz"));
        if (best == null) return;
        chosenMode = best.getModeId();
        applyTo(a);
    }

    /** Every KamTV screen calls this in onResume: keeps the rate already chosen (no blink between screens). */
    static void applyTo(Activity act) { applyTo(act.getWindow(), act.getClass().getSimpleName()); }

    static void applyTo(android.view.Window w, String who) {
        int m = enabled(w.getContext()) ? chosenMode : 0;
        WindowManager.LayoutParams lp = w.getAttributes();
        if (lp.preferredDisplayModeId == m) return;
        lp.preferredDisplayModeId = m;
        w.setAttributes(lp);
        if (m != 0) Log.i(TAG, who + " keeps display mode " + m);
    }

    /** Back to the system's own rate (setting switched off). */
    void reset() {
        measuring = false;
        chosenMode = 0;
        WindowManager.LayoutParams lp = a.getWindow().getAttributes();
        if (lp.preferredDisplayModeId == 0) return;
        lp.preferredDisplayModeId = 0;
        a.getWindow().setAttributes(lp);
    }
}
