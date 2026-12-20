package pl.kamtv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.media3.common.C;
import androidx.media3.common.Player;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Controls for a recording from the box's disk: title at the top, a progress bar, and below it
 * pause, subtitles, audio and picture size, with the end time and the length on the right.
 * TV: the remote moves between the bar (◀ ▶ seek) and the buttons. Phone: no pause button – a tap on the
 * picture pauses and resumes, the bar is dragged with a finger.
 */
class RecUi {
    interface Host {
        Player player();
        void tracks();        // the audio / subtitles menu
        void zoom();          // next picture size
        void exit();          // back to the list of recordings
        String tech();        // codec, size and decoder of the picture ("" before it is known)
    }

    /** Timeshift: the time line is the box's recording of the channel, its end is "live". */
    interface Ts {
        long pos();                // where I am, ms from the start of the recording
        long total();              // how much the box has recorded so far, ms
        void seek(long ms);        // go there (near the end = live)
        boolean paused();
        void pause(boolean on);
    }

    private Ts ts;

    private static final int BAR = -1, PAUSE = 0, SUBS = 1, AUDIO = 2, ZOOM = 3;
    private static final String[] TIPS = {"Wstrzymaj", "Napisy", "Dźwięk", "Rozmiar obrazu"};

    private final Context ctx;
    private final Host host;
    private final boolean touch;
    private final float d;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.getDefault());

    final FrameLayout root;
    private final TextView title, sub, tech, endAt, length, tip;
    private final Bar bar;
    private final ImageView[] buttons = new ImageView[4];
    private final View[] cells = new View[4];
    private int focus = PAUSE;
    private long fallbackMs;
    private int seekRepeat;

    RecUi(Context ctx, Host host, boolean touch) {
        this.ctx = ctx;
        this.host = host;
        this.touch = touch;
        d = ctx.getResources().getDisplayMetrics().density;

        root = new FrameLayout(ctx);
        root.setVisibility(View.GONE);
        root.setClickable(true);

        // top: dark fade with the title
        View topShade = new View(ctx);
        topShade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xCC000000, 0x00000000}));
        root.addView(topShade, new FrameLayout.LayoutParams(-1, dp(150), Gravity.TOP));
        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setPadding(dp(40), dp(26), dp(40), 0);
        title = text(26, true, Color.WHITE);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sub = text(14, false, 0xFFD0D0D6);
        sub.setSingleLine(true);
        tech = text(12, false, 0xFFA1A1A8);
        tech.setSingleLine(true);
        top.addView(title);
        top.addView(sub);
        top.addView(tech);
        root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // bottom: fade, bar, buttons, end time and length
        View shade = new View(ctx);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xE6000000, 0x00000000}));
        root.addView(shade, new FrameLayout.LayoutParams(-1, dp(210), Gravity.BOTTOM));
        LinearLayout bottom = new LinearLayout(ctx);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setPadding(dp(40), 0, dp(40), dp(touch ? 18 : 26));
        root.addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        tip = text(12, true, Color.WHITE);
        GradientDrawable tb = new GradientDrawable();
        tb.setCornerRadius(dp(6));
        tb.setStroke(dp(1), 0xB3FFFFFF);
        tb.setColor(0x99000000);
        tip.setBackground(tb);
        tip.setPadding(dp(9), dp(3), dp(9), dp(4));
        FrameLayout tipRow = new FrameLayout(ctx);
        tipRow.addView(tip, new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.BOTTOM));
        bottom.addView(tipRow, new LinearLayout.LayoutParams(-1, dp(28)));

        bar = new Bar(ctx);
        bottom.addView(bar, new LinearLayout.LayoutParams(-1, dp(touch ? 40 : 36)));

        LinearLayout row = new LinearLayout(ctx);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int[] icons = {R.drawable.ic_rec_pause, R.drawable.ic_rec_subs, R.drawable.ic_rec_note, R.drawable.ic_rec_zoom};
        for (int i = 0; i < 4; i++) {
            final int b = i;
            ImageView iv = new ImageView(ctx);
            iv.setImageResource(icons[i]);
            iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            int size = i == PAUSE ? dp(52) : dp(40);
            int pad = i == PAUSE ? dp(13) : dp(8);
            iv.setPadding(pad, pad, pad, pad);
            iv.setOnClickListener(v -> { focus = b; press(b); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            lp.rightMargin = dp(i == PAUSE ? 18 : 22);
            buttons[i] = iv;
            cells[i] = iv;
            if (touch && i == PAUSE) iv.setVisibility(View.GONE);   // phone: a tap on the picture pauses
            row.addView(iv, lp);
        }
        View gap = new View(ctx);
        row.addView(gap, new LinearLayout.LayoutParams(0, 1, 1));
        LinearLayout right = new LinearLayout(ctx);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.END);
        endAt = text(15, true, Color.WHITE);
        length = text(15, true, 0xFFE6E6EA);
        right.addView(endAt);
        right.addView(length);
        row.addView(right, new LinearLayout.LayoutParams(-2, -2));
        bottom.addView(row, new LinearLayout.LayoutParams(-1, -2));

        root.setOnClickListener(v -> { if (touch && ts == null) togglePause(); else hide(); });
        if (touch) focus = SUBS;
    }

    private TextView text(float sp, boolean bold, int color) {
        TextView t = new TextView(ctx);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setShadowLayer(dp(3), 0, dp(1), 0xCC000000);
        return t;
    }

    private int dp(float v) { return Math.round(v * d); }

    // ---------------------------------------------------------------- showing

    /** A new recording: its title and the channel line; the length from the box until the player knows it. */
    void start(String t, String s, int seconds) {
        ts = null;
        if (touch) buttons[PAUSE].setVisibility(View.GONE);
        title.setText(t);
        sub.setText(s);
        fallbackMs = seconds * 1000L;
        focus = touch ? SUBS : PAUSE;
        show();
    }

    /** Timeshift controls for the channel on screen (also while it is still live). */
    void startTs(String t, String s, Ts timeshift, boolean onBar) {
        ts = timeshift;
        title.setText(t);
        sub.setText(s);
        fallbackMs = 0;
        focus = onBar && !touch ? BAR : PAUSE;
        if (touch) buttons[PAUSE].setVisibility(View.VISIBLE);   // a phone needs a pause button here
        show();
    }

    boolean timeshift() { return ts != null; }

    boolean visible() { return root.getVisibility() == View.VISIBLE; }

    void show() {
        root.setVisibility(View.VISIBLE);
        refresh();
        h.removeCallbacks(ticker);
        h.post(ticker);
        autoHide();
    }

    void hide() {
        root.setVisibility(View.GONE);
        h.removeCallbacks(ticker);
        h.removeCallbacks(hider);
    }

    void stop() {
        hide();
        seekRepeat = 0;
    }

    private final Runnable hider = this::hide;

    /** Hidden 5 s after the last key while it plays; a paused recording keeps its controls. */
    private void autoHide() {
        h.removeCallbacks(hider);
        Player p = host.player();
        boolean playing = ts != null ? !ts.paused() : p != null && p.getPlayWhenReady();
        if (playing) h.postDelayed(hider, 5000);
    }

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            refresh();
            h.postDelayed(this, 500);
        }
    };

    private long duration() {
        if (ts != null) return ts.total();
        Player p = host.player();
        long dur = p == null ? C.TIME_UNSET : p.getDuration();
        return dur == C.TIME_UNSET || dur <= 0 ? fallbackMs : dur;
    }

    private void refresh() {
        Player p = host.player();
        long pos = ts != null ? ts.pos() : p == null ? 0 : Math.max(0, p.getCurrentPosition());
        long dur = duration();
        boolean playing = ts != null ? !ts.paused() : p != null && p.getPlayWhenReady();
        buttons[PAUSE].setImageResource(playing ? R.drawable.ic_rec_pause : R.drawable.ic_rec_play);
        TIPS[PAUSE] = playing ? "Wstrzymaj" : "Odtwórz";
        if (ts != null) {
            long behind = Math.max(0, dur - pos);
            endAt.setText(behind < 5000 && playing ? "NA ŻYWO" : "−" + time(behind));
            length.setText("od " + hm.format(new Date(System.currentTimeMillis() - dur)));
        } else {
            endAt.setText(dur > 0 ? "Koniec o " + hm.format(new Date(System.currentTimeMillis() + Math.max(0, dur - pos))) : "");
            length.setText(dur > 0 ? time(dur) : "");
        }
        bar.set(pos, dur);
        tech.setText(host.tech());
        for (int i = 0; i < 4; i++) {
            boolean f = !touch && focus == i;
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            if (i == PAUSE) {
                g.setStroke(dp(f ? 3 : 2), f ? Color.WHITE : 0xB3FFFFFF);
                g.setColor(f ? 0x40FFFFFF : 0x26000000);
            } else g.setColor(f ? 0x40FFFFFF : 0);
            buttons[i].setBackground(g);
            buttons[i].setAlpha(f || i == PAUSE ? 1f : 0.85f);
        }
        if (!touch && focus >= 0) {
            tip.setVisibility(View.VISIBLE);
            tip.setText(TIPS[focus]);
            View b = buttons[focus];
            float x = b.getLeft() + (b.getWidth() - tip.getWidth()) / 2f;
            View row = (View) tip.getParent();
            tip.setTranslationX(Math.max(0, Math.min(row.getWidth() - tip.getWidth(), x)));
            if (tip.getWidth() == 0) tip.post(this::refresh);   // first time: measured only after layout
        } else tip.setVisibility(View.INVISIBLE);
    }

    /** Always h:mm:ss, so 13 minutes never looks like 13 hours. */
    static String time(long ms) {
        long s = ms / 1000;
        return String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60);
    }

    // ---------------------------------------------------------------- actions

    void togglePause() {
        if (ts != null) { ts.pause(!ts.paused()); show(); return; }
        Player p = host.player();
        if (p == null) return;
        if (p.getPlaybackState() == Player.STATE_ENDED) p.seekTo(0);
        p.setPlayWhenReady(!p.getPlayWhenReady());
        show();
    }

    private void seekBy(long ms) {
        if (ts != null) { ts.seek(Math.max(0, Math.min(ts.total(), ts.pos() + ms))); show(); return; }
        Player p = host.player();
        if (p == null) return;
        long dur = duration();
        long to = Math.max(0, p.getCurrentPosition() + ms);
        if (dur > 0) to = Math.min(to, dur - 1000);
        p.seekTo(to);
        show();
    }

    void seekTo(long ms) {
        if (ts != null) { ts.seek(Math.max(0, ms)); show(); return; }
        Player p = host.player();
        if (p != null) p.seekTo(Math.max(0, ms));
        show();
    }

    private void press(int b) {
        switch (b) {
            case PAUSE: togglePause(); break;
            case SUBS:
            case AUDIO: hide(); host.tracks(); return;
            case ZOOM: host.zoom(); show(); break;
        }
    }

    /** Remote keys while a recording plays. Returns false for keys left to the app (volume, home). */
    boolean key(KeyEvent e) {
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        boolean first = down && e.getRepeatCount() == 0;
        if (k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_VOLUME_MUTE
                || k == KeyEvent.KEYCODE_HOME) return false;
        boolean ok = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER;
        boolean lr = k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT;
        if (!down) {
            if (lr) seekRepeat = 0;
            return true;
        }
        switch (k) {
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                if (first) togglePause();
                return true;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                seekBy(30_000);
                return true;
            case KeyEvent.KEYCODE_MEDIA_REWIND:
                seekBy(-30_000);
                return true;
            case KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK:
            case KeyEvent.KEYCODE_CAPTIONS:
                if (first) { hide(); host.tracks(); }
                return true;
            case KeyEvent.KEYCODE_BACK:
                if (!first) return true;
                if (visible()) hide(); else host.exit();
                return true;
        }
        if (!visible()) {
            // bare picture: OK and ▼ ▲ bring the controls, ◀ ▶ seek at once
            if (lr) { focus = BAR; seek(k, e); return true; }
            if (first && (ok || k == KeyEvent.KEYCODE_DPAD_DOWN)) { focus = PAUSE; show(); return true; }
            if (first && k == KeyEvent.KEYCODE_DPAD_UP) { focus = BAR; show(); return true; }
            return true;
        }
        if (focus == BAR) {
            if (lr) { seek(k, e); return true; }
            if (first && (k == KeyEvent.KEYCODE_DPAD_DOWN)) { focus = PAUSE; show(); return true; }
            if (first && ok) { togglePause(); return true; }
            if (k == KeyEvent.KEYCODE_DPAD_UP) { show(); return true; }
            return true;
        }
        if (lr) {
            if (first || e.getRepeatCount() % 3 == 0) focus = Math.max(PAUSE, Math.min(ZOOM, focus + (k == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1)));
            show();
            return true;
        }
        if (first && k == KeyEvent.KEYCODE_DPAD_UP) { focus = BAR; show(); return true; }
        if (first && ok) { press(focus); return true; }
        if (k == KeyEvent.KEYCODE_DPAD_DOWN) { show(); return true; }
        return true;
    }

    /** ◀ ▶ on the bar: 10 s a press; held down the steps grow (30 s, then 1 min). */
    private void seek(int k, KeyEvent e) {
        seekRepeat = e.getRepeatCount();
        long step = seekRepeat < 6 ? 10_000 : seekRepeat < 20 ? 30_000 : 60_000;
        seekBy(k == KeyEvent.KEYCODE_DPAD_RIGHT ? step : -step);
    }

    // ---------------------------------------------------------------- the bar

    /** Progress bar: the watched part in the app's yellow, a round thumb, drag with a finger on a phone. */
    private class Bar extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
                knob = new Paint(Paint.ANTI_ALIAS_FLAG), label = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private long pos, dur;
        private boolean dragging;

        Bar(Context c) {
            super(c);
            track.setColor(0x59FFFFFF);
            fill.setColor(c.getColor(R.color.accent));
            knob.setColor(0xFFFFF4C2);
            label.setColor(Color.WHITE);
            label.setTextSize(12 * d);
            label.setTypeface(Typeface.DEFAULT_BOLD);
            label.setShadowLayer(3 * d, 0, d, 0xCC000000);
        }

        void set(long p, long du) {
            if (dragging) return;
            pos = p;
            dur = du;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float cy = getHeight() * 0.72f, th = (focus == BAR || dragging ? 5 : 4) * d;
            float x0 = 8 * d, x1 = getWidth() - 8 * d;
            float f = dur > 0 ? Math.max(0, Math.min(1, pos / (float) dur)) : 0;
            float xf = x0 + (x1 - x0) * f;
            r.set(x0, cy - th / 2, x1, cy + th / 2);
            c.drawRoundRect(r, th, th, track);
            r.set(x0, cy - th / 2, xf, cy + th / 2);
            c.drawRoundRect(r, th, th, fill);
            boolean big = (!touch && focus == BAR) || dragging;
            c.drawCircle(xf, cy, (big ? 9 : 7) * d, knob);
            if (big && dur > 0) {
                String s = time(pos);
                float w = label.measureText(s);
                c.drawText(s, Math.max(0, Math.min(getWidth() - w, xf - w / 2)), cy - 12 * d, label);
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (!touch || dur <= 0) return false;
            float x0 = 8 * d, x1 = getWidth() - 8 * d;
            float f = Math.max(0, Math.min(1, (e.getX() - x0) / (x1 - x0)));
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dragging = true;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    h.removeCallbacks(hider);
                    // fall through
                case MotionEvent.ACTION_MOVE:
                    pos = (long) (f * dur);
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                    dragging = false;
                    seekTo((long) (f * dur));
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    autoHide();
                    return true;
            }
            return true;
        }
    }
}
