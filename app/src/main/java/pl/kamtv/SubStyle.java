package pl.kamtv;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;

import androidx.media3.ui.CaptionStyleCompat;
import androidx.media3.ui.SubtitleView;

/**
 * One subtitle look for every subtitle I draw (teletext and DVB): white text on an opaque black box,
 * independent of the system caption settings. Only the size is a user choice. Subtitles burned into
 * the picture are not touched.
 */
final class SubStyle {
    private SubStyle() {}

    static final String[] NAMES = {"Mały", "Średni", "Duży", "Bardzo duży"};
    static final float[] SCALES = {0.85f, 1.0f, 1.2f, 1.45f};
    private static final String KEY = "sub_size";

    static int size(Context c) {
        int i = ProfileStore.prefs(c).getInt(KEY, 1);
        return i >= 0 && i < SCALES.length ? i : 1;
    }

    static void setSize(Context c, int i) {
        ProfileStore.prefs(c).edit().putInt(KEY, i).apply();
    }

    static String label(Context c) {
        return "Rozmiar napisów:  " + NAMES[size(c)];
    }

    /** Applies the style to the player's subtitle view; also tells the DVB restyler the size. */
    static void apply(Context c, SubtitleView v) {
        float scale = SCALES[size(c)];
        Teletext.sizeScale = scale;
        if (v == null) return;
        v.setApplyEmbeddedStyles(false);
        v.setApplyEmbeddedFontSizes(false);
        v.setStyle(new CaptionStyleCompat(Color.WHITE, Color.BLACK, Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_NONE, Color.BLACK, Typeface.SANS_SERIF));
        v.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * scale);
    }
}
