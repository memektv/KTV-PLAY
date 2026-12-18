package pl.kamtv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/** A thin progress bar drawn in one pass (cheaper than ProgressBar). */
public class ProgressLine extends View {
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private int pct;
    private boolean onAccent;

    public ProgressLine(Context c) { this(c, null); }

    public ProgressLine(Context c, AttributeSet a) {
        super(c, a);
        setLook(false);
    }

    public void setProgress(int p) {
        if (p != pct) { pct = p; invalidate(); }
    }

    /** true = drawn on the yellow focus background. */
    public void setLook(boolean onAccentBg) {
        onAccent = onAccentBg;
        track.setColor(onAccent ? 0x33000000 : 0xFF2E2E33);
        fill.setColor(onAccent ? 0xFF111111 : 0xFFF5C000);
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        float h = getHeight(), w = getWidth(), rad = h / 2f;
        r.set(0, 0, w, h);
        c.drawRoundRect(r, rad, rad, track);
        if (pct > 0) {
            r.set(0, 0, w * pct / 100f, h);
            c.drawRoundRect(r, rad, rad, fill);
        }
    }
}
