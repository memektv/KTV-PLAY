package pl.kamtv;

import android.content.Context;

import androidx.media3.exoplayer.DefaultLoadControl;

/**
 * Network buffer choice. Live TV arrives in real time, so I build the reserve by waiting a little longer
 * before the picture starts (and after a stall). Picture, sound and subtitles come from the same stream
 * with the same timestamps, so a longer buffer delays all of them together: subtitles stay in sync.
 * "Normalny" is the default.
 */
final class NetBuffer {
    private NetBuffer() {}

    static final String[] NAMES = {"Krótki", "Normalny", "Długi", "Bardzo długi"};
    private static final int NORMAL = 1;
    /** min buffer, max buffer, start after, restart after a stall (ms). */
    private static final int[][] MS = {
            {1500, 8000, 500, 1000},
            {2500, 12000, 800, 1500},
            {5000, 20000, 2000, 3000},
            {10000, 30000, 4000, 6000},
    };
    private static final String KEY = "net_buffer";

    static int get(Context c) {
        int i = ProfileStore.prefs(c).getInt(KEY, NORMAL);
        return i >= 0 && i < MS.length ? i : NORMAL;
    }

    static void set(Context c, int i) { ProfileStore.prefs(c).edit().putInt(KEY, i).apply(); }

    static String label(Context c) { return "Bufor sieciowy:  " + NAMES[get(c)]; }

    static DefaultLoadControl loadControl(Context c) {
        int[] m = MS[get(c)];
        return new DefaultLoadControl.Builder().setBufferDurationsMs(m[0], m[1], m[2], m[3]).build();
    }
}
