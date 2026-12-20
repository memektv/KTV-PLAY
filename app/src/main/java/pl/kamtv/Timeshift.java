package pl.kamtv;

import android.content.Context;
import android.provider.Settings;

/**
 * The "Timeshift" setting (Enigma2 only). On: the box records the channel on screen to its own disk and
 * ◀ ▶ move back and forth in that recording; nothing is stored on this device. Off: ◀ ▶ change channels.
 */
final class Timeshift {
    private static final String PREF = "timeshift";

    private Timeshift() { }

    static boolean enabled(Context c) { return ProfileStore.prefs(c).getBoolean(PREF, false); }

    static void setEnabled(Context c, boolean on) { ProfileStore.prefs(c).edit().putBoolean(PREF, on).apply(); }

    /** A short name of this device for the box's timer, so each device removes only its own recordings. */
    static String device(Context c) {
        String id = null;
        try { id = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ANDROID_ID); } catch (Exception ignored) { }
        if (id == null || id.length() < 6) id = "000000";
        return id.substring(0, 6).toUpperCase(java.util.Locale.ROOT);
    }
}
