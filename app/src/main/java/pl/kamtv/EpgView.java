package pl.kamtv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * I draw the programme guide grid directly on a canvas (one view, no per-cell views: fast on weak TV boxes).
 * Rows = channels, x axis = time. I always highlight the selected programme in the accent colour.
 */
public class EpgView extends View {
    public interface Host {
        void needEvents(int row);
        void onSelected(int row, Channel.Epg e);
        void onPick(int row, Channel.Epg e);
        void onLongPick(int row, Channel.Epg e);
        String piconUrl(Channel c);
        Net.Auth auth();
    }

    private static final int SLOT = 30 * 60;          // grid step: 30 min
    private static final int MARGIN_ROWS = 2;         // scroll margin like on the channel list
    private static final long HORIZON = 7L * 24 * 3600;

    private List<Channel> ch;
    private Host host;
    private PiconLoader picons;
    private int row, firstRow, playing = -1;
    private long viewStart, cursor;
    private Channel.Epg sel;

    private final float colW, rowH, headH, pxPerSec, pad, radius, piconW, piconH;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG), small = new TextPaint(Paint.ANTI_ALIAS_FLAG),
            bold = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rf = new RectF();
    private final Rect src = new Rect();
    private final SimpleDateFormat hm = new SimpleDateFormat("HH:mm", new Locale("pl", "PL"));
    private final SimpleDateFormat day = new SimpleDateFormat("EEE d.MM", new Locale("pl", "PL"));
    private final GestureDetector gd;
    private final Runnable redraw = this::invalidate;

    static final int ACCENT = 0xFFF5C000, PANEL = 0xFF141416, LINE = 0xFF222226, CELL = 0xFF1C1C1F,
            CELL_NOW = 0xFF2A2A2F, MUTED = 0xFFA1A1A8, TEXT = 0xFFE4E4E7;

    public EpgView(Context c, AttributeSet a) {
        super(c, a);
        colW = dp(200);
        rowH = dp(38);
        headH = dp(26);
        pxPerSec = dp(5.6f) / 60f;
        pad = dp(8);
        radius = dp(5);
        piconW = dp(44);
        piconH = dp(26);
        text.setTextSize(sp(12.5f));
        text.setColor(TEXT);
        bold.setTextSize(sp(12.5f));
        bold.setTypeface(Typeface.DEFAULT_BOLD);
        bold.setColor(TEXT);
        small.setTextSize(sp(11f));
        small.setColor(MUTED);
        setFocusable(false);
        gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }

            @Override public boolean onSingleTapUp(MotionEvent e) {
                int r = rowAt(e.getY());
                long t = timeAt(e.getX());
                if (r < 0 || t < 0) return true;
                Channel.Epg hit = eventAt(r, t);
                if (r == row && hit == sel) { host.onPick(row, sel); return true; }   // also an empty slot: switch to the channel
                row = r;
                cursor = Math.max(t, minStart());
                select(hit);
                return true;
            }

            @Override public void onLongPress(MotionEvent e) {
                int r = rowAt(e.getY());
                long t = timeAt(e.getX());
                if (r < 0 || t < 0) return;
                row = r;
                cursor = Math.max(t, minStart());
                select(eventAt(r, t));
                host.onLongPick(row, sel);
            }

            private float accX, accY;

            @Override public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                if (ch == null || ch.isEmpty()) return true;
                accX += dx;
                accY += dy;
                int rows = (int) (accY / rowH);
                if (rows != 0) {
                    accY -= rows * rowH;
                    firstRow = clamp(firstRow + rows, 0, Math.max(0, ch.size() - visibleRows()));
                }
                long secs = (long) (accX / pxPerSec);
                if (Math.abs(secs) >= 60) {
                    accX -= secs * pxPerSec;
                    viewStart = Math.max(minStart(), Math.min(viewStart + secs, minStart() + HORIZON));
                }
                requestNeeded();
                invalidate();
                return true;
            }
        });
    }

    private float dp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private float sp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, getResources().getDisplayMetrics());
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    private static long now() { return System.currentTimeMillis() / 1000; }

    /** The guide starts at the beginning of the current half hour. */
    private static long minStart() { return now() / SLOT * SLOT; }

    private int visibleRows() { return Math.max(1, (int) ((getHeight() - headH) / rowH)); }

    private float gridW() { return getWidth() - colW; }

    private long viewEnd() { return viewStart + (long) (gridW() / pxPerSec); }

    public void setup(Host host, PiconLoader picons) {
        this.host = host;
        this.picons = picons;
    }

    public void show(List<Channel> channels, int startRow, int playingRow) {
        ch = channels;
        playing = playingRow;
        row = clamp(startRow, 0, Math.max(0, ch.size() - 1));
        viewStart = minStart();
        cursor = now();
        firstRow = -1;
        if (getHeight() == 0) post(() -> { ensureRowVisible(); requestNeeded(); invalidate(); });
        else ensureRowVisible();
        select(eventAt(row, cursor));
        requestNeeded();
    }

    public int row() { return row; }

    public Channel.Epg selected() { return sel; }

    /** Called by the host when events of a row were loaded. */
    public void eventsLoaded(int r) {
        if (r == row && sel == null) select(eventAt(row, Math.max(cursor, viewStart)));
        invalidate();
    }

    private void select(Channel.Epg e) {
        sel = e;
        ensureRowVisible();
        if (e != null) {
            if (e.begin >= viewEnd() - SLOT / 2) viewStart = Math.max(minStart(), e.begin / SLOT * SLOT - SLOT);
            else if (e.end() <= viewStart || (e.begin < viewStart && e.begin >= minStart())) viewStart = Math.max(minStart(), e.begin / SLOT * SLOT);
        } else if (cursor < viewStart || cursor >= viewEnd()) {
            viewStart = Math.max(minStart(), cursor / SLOT * SLOT - SLOT);
        }
        requestNeeded();
        if (host != null && ch != null && !ch.isEmpty()) host.onSelected(row, sel);
        invalidate();
    }

    private void ensureRowVisible() {
        if (ch == null || getHeight() == 0) return;
        int vis = visibleRows(), max = Math.max(0, ch.size() - vis);
        if (firstRow < 0) firstRow = row - vis / 3;
        int m = Math.min(MARGIN_ROWS, (vis - 1) / 2);
        if (row < firstRow + m) firstRow = row - m;
        if (row > firstRow + vis - 1 - m) firstRow = row - vis + 1 + m;
        firstRow = clamp(firstRow, 0, max);
    }

    private void requestNeeded() {
        if (ch == null || host == null || getHeight() == 0) return;
        long until = viewEnd() + 3600;
        int from = Math.max(0, firstRow - 3), to = Math.min(ch.size() - 1, firstRow + visibleRows() + 3);
        // Selected row first, then the visible ones.
        need(row, until);
        for (int i = from; i <= to; i++) need(i, until);
    }

    private void need(int i, long until) {
        Channel c = ch.get(i);
        if (!c.eventsLoading && c.eventsUntil < until && c.eventsUntil < now() + HORIZON) host.needEvents(i);
    }

    Channel.Epg eventAt(int r, long t) {
        if (ch == null || r < 0 || r >= ch.size()) return null;
        for (Channel.Epg e : evs(ch.get(r))) if (e.begin <= t && t < e.end()) return e;
        return null;
    }

    /**
     * The programmes of a channel. When the box gave the guide nothing for it (it often learns a channel's
     * programme only once its tuner was on that transponder), I show at least "now" and "next" that the
     * channel list already has, so the list and the guide never disagree.
     */
    private static List<Channel.Epg> evs(Channel c) {
        if (!c.events.isEmpty() || (c.now == null && c.next == null)) return c.events;
        List<Channel.Epg> l = new java.util.ArrayList<>(2);
        if (c.now != null) l.add(c.now);
        if (c.next != null && (c.now == null || c.next.begin >= c.now.end())) l.add(c.next);
        return l;
    }

    /** The host changed what a row knows (asked again, a fallback appeared): ask and draw anew. */
    public void refresh() {
        requestNeeded();
        if (row >= 0 && sel == null && ch != null && row < ch.size()) select(eventAt(row, Math.max(cursor, viewStart)));
        invalidate();
    }

    private int rowAt(float y) {
        if (ch == null || y < headH) return -1;
        int r = firstRow + (int) ((y - headH) / rowH);
        return r < ch.size() ? r : -1;
    }

    private long timeAt(float x) {
        if (x < colW) return viewStart;
        return viewStart + (long) ((x - colW) / pxPerSec);
    }

    // ------------------------------------------------------------------ keys

    /** D-pad and channel keys; OK is handled by the activity (short = pick, long = details). */
    public boolean key(int k) {
        if (ch == null || ch.isEmpty()) return false;
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_UP: moveRow(-1); return true;
            case KeyEvent.KEYCODE_DPAD_DOWN: moveRow(1); return true;
            case KeyEvent.KEYCODE_CHANNEL_UP:
            case KeyEvent.KEYCODE_PAGE_UP: moveRow(-visibleRows()); return true;
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
            case KeyEvent.KEYCODE_PAGE_DOWN: moveRow(visibleRows()); return true;
            case KeyEvent.KEYCODE_DPAD_LEFT: moveTime(-1); return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT: moveTime(1); return true;
        }
        return false;
    }

    private void moveRow(int d) {
        int n = clamp(row + d, 0, ch.size() - 1);
        if (n == row) return;
        row = n;
        select(eventAt(row, Math.max(cursor, viewStart)));
    }

    private void moveTime(int d) {
        List<Channel.Epg> ev = evs(ch.get(row));
        int idx = sel == null ? -1 : ev.indexOf(sel);
        if (idx >= 0) {
            int ti = idx + d;
            if (ti >= 0 && ti < ev.size() && ev.get(ti).end() > minStart()) {
                Channel.Epg t = ev.get(ti);
                cursor = Math.max(t.begin, minStart());
                select(t);
                return;
            }
            if (d < 0) return;
        }
        // No programme there (yet): move the cursor by half an hour.
        long c = Math.max(minStart(), Math.min(cursor + d * (long) SLOT, minStart() + HORIZON));
        if (c == cursor) return;
        cursor = c;
        select(eventAt(row, cursor));
    }

    // ------------------------------------------------------------------ drawing

    @Override public boolean onTouchEvent(MotionEvent e) {
        return gd.onTouchEvent(e) || super.onTouchEvent(e);
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        ensureRowVisible();
        requestNeeded();
    }

    @Override protected void onDraw(Canvas cv) {
        cv.drawColor(PANEL);
        if (ch == null || ch.isEmpty()) return;
        long t0 = viewStart, t1 = viewEnd(), nowS = now();
        float gx = colW;

        // Time header.
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(t0 * 1000);
        int today = cal.get(Calendar.DAY_OF_YEAR);
        Calendar nowCal = Calendar.getInstance();
        String dayLabel = cal.get(Calendar.DAY_OF_YEAR) == nowCal.get(Calendar.DAY_OF_YEAR) ? "Dzisiaj" : day.format(new Date(t0 * 1000));
        bold.setColor(TEXT);
        cv.drawText(dayLabel, pad * 1.5f, headH * 0.68f, bold);
        fill.setColor(LINE);
        for (long t = (t0 + SLOT - 1) / SLOT * SLOT; t < t1; t += SLOT) {
            float x = gx + (t - t0) * pxPerSec;
            cv.drawRect(x, 0, x + 1, headH, fill);
            cal.setTimeInMillis(t * 1000);
            String lab = hm.format(new Date(t * 1000));
            if (cal.get(Calendar.DAY_OF_YEAR) != today && cal.get(Calendar.HOUR_OF_DAY) == 0 && cal.get(Calendar.MINUTE) == 0)
                lab = day.format(new Date(t * 1000));
            cv.drawText(lab, x + dp(5), headH * 0.68f, small);
        }
        cv.drawRect(0, headH - 1, getWidth(), headH, fill);

        int vis = visibleRows();
        for (int i = 0; i <= vis && firstRow + i < ch.size(); i++) {
            int r = firstRow + i;
            Channel c = ch.get(r);
            float top = headH + i * rowH, bot = top + rowH;
            if (bot > getHeight()) break;

            // Channel column.
            if (r == row) {
                fill.setColor(0xFF232327);
                cv.drawRect(0, top, colW, bot, fill);
                fill.setColor(ACCENT);
                cv.drawRect(0, top + dp(4), dp(3), bot - dp(4), fill);
            }
            small.setColor(MUTED);
            String num = String.valueOf(c.num);
            cv.drawText(num, pad + dp(26) - small.measureText(num), top + rowH * 0.62f, small);
            float px = pad + dp(32);
            Bitmap b = picons == null ? null : picons.get(host.piconUrl(c), host.auth(), (int) piconH, redraw);
            if (b != null) {
                float s = Math.min(piconW / b.getWidth(), piconH / b.getHeight());
                float w = b.getWidth() * s, h = b.getHeight() * s;
                rf.set(px + (piconW - w) / 2, top + (rowH - h) / 2, px + (piconW + w) / 2, top + (rowH + h) / 2);
                src.set(0, 0, b.getWidth(), b.getHeight());
                cv.drawBitmap(b, src, rf, null);
            }
            float nx = px + piconW + dp(8);
            bold.setColor(r == playing ? ACCENT : TEXT);
            cv.drawText(TextUtils.ellipsize(c.name, bold, colW - nx - pad, TextUtils.TruncateAt.END).toString(),
                    nx, top + rowH * 0.62f, bold);

            // Programmes.
            boolean any = false;
            for (Channel.Epg e : evs(c)) {
                if (e.end() <= t0 || e.begin >= t1) continue;
                any = true;
                float x1 = gx + Math.max(0, e.begin - t0) * pxPerSec + dp(2);
                float x2 = gx + Math.min(t1 - t0, e.end() - t0) * pxPerSec - dp(2);
                if (x2 - x1 < dp(3)) continue;
                boolean isSel = r == row && e == sel, running = e.begin <= nowS && nowS < e.end();
                fill.setColor(isSel ? ACCENT : running ? CELL_NOW : CELL);
                rf.set(x1, top + dp(3), x2, bot - dp(3));
                cv.drawRoundRect(rf, radius, radius, fill);
                TextPaint tp = isSel ? bold : text;
                tp.setColor(isSel ? 0xFF111111 : TEXT);
                float tx = x1 + dp(7);
                if (e.timer != 0 && x2 - x1 > dp(16)) {   // a timer on the box: red dot = recording, light = planned watching
                    fill.setColor(e.timer == 1 ? 0xFFE53935 : isSel ? 0xFF1565C0 : 0xFF64B5F6);
                    cv.drawCircle(tx + dp(4), (top + bot) / 2f, dp(4), fill);
                    tx += dp(13);
                }
                float avail = x2 - tx - dp(7);
                if (avail > dp(10)) {
                    CharSequence s = TextUtils.ellipsize(e.title, tp, avail, TextUtils.TruncateAt.END);
                    cv.drawText(s, 0, s.length(), tx, top + rowH * 0.62f, tp);
                }
            }
            if (!any) {
                small.setColor(0xFF6B6B72);
                String m = c.eventsLoading || c.eventsUntil == 0 ? "…" : "Brak danych EPG";
                cv.drawText(m, gx + dp(10), top + rowH * 0.62f, small);
            }
            // Focus without a programme: outline the half-hour slot under the cursor.
            if (r == row && sel == null) {
                long s = Math.max(t0, cursor / SLOT * SLOT);
                float x1 = gx + (s - t0) * pxPerSec + dp(2), x2 = x1 + SLOT * pxPerSec - dp(4);
                fill.setColor(ACCENT);
                fill.setStyle(Paint.Style.STROKE);
                fill.setStrokeWidth(dp(2));
                rf.set(x1, top + dp(3), x2, bot - dp(3));
                cv.drawRoundRect(rf, radius, radius, fill);
                fill.setStyle(Paint.Style.FILL);
            }
            fill.setColor(LINE);
            cv.drawRect(0, bot - 1, getWidth(), bot, fill);
        }

        // "Now" line.
        if (nowS >= t0 && nowS < t1) {
            float x = gx + (nowS - t0) * pxPerSec;
            fill.setColor(ACCENT);
            fill.setAlpha(200);
            cv.drawRect(x - dp(1), 0, x + dp(1), getHeight(), fill);
            fill.setAlpha(255);
        }
        fill.setColor(LINE);
        cv.drawRect(gx - 1, 0, gx, getHeight(), fill);
    }
}
