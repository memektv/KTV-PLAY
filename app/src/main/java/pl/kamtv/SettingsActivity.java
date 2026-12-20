package pl.kamtv;

import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Settings as tiles in sections:
 * ŹRÓDŁA TV · OBRAZ I DŹWIĘK · NAPISY · POMOC · TESTY (test builds only).
 * The bottom line describes the focused tile, so the long explanations are still there.
 */
public class SettingsActivity extends Screen {
    private ScrollView sv;
    private LinearLayout box;
    private TextView hint;
    /** Key of the focused tile: focus comes back to it after the screen is rebuilt. */
    private String focusKey;
    private final Map<String, View> tiles = new HashMap<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0B0B0C);
        root.setPadding(Ui.dp(this, 48), Ui.dp(this, 24), Ui.dp(this, 48), Ui.dp(this, 14));
        root.addView(header(this, "Ustawienia"));

        sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), Ui.dp(this, 18));   // room for the 3 dp focus frame
        sv.addView(box);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        hint = Ui.text(this, "", 12, 0xFFA1A1A8, false);
        hint.setMaxLines(2);
        hint.setEllipsize(TextUtils.TruncateAt.END);
        hint.setPadding(0, Ui.dp(this, 8), 0, 0);
        root.addView(hint, Ui.fill());
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        build();
    }

    /** "KTV PLAY › Ustawienia › …" – the same title line on every settings screen. */
    static TextView header(android.content.Context c, String... path) {
        StringBuilder s = new StringBuilder("KTV PLAY");
        for (String p : path) s.append("  ›  ").append(p);
        TextView t = Ui.text(c, s.toString(), 18, 0xFFF2F2F2, true);
        t.setPadding(0, 0, 0, Ui.dp(c, 2));
        return t;
    }

    private void build() {
        box.removeAllViews();
        tiles.clear();

        // ---- ŹRÓDŁA TV
        TextView sec = section("ŹRÓDŁA TV");
        List<Profile> list = ProfileStore.load(this);
        if (list.isEmpty()) box.addView(Ui.text(this, "Brak źródeł. Dodaj dekoder Enigma2, serwer TVHeadend albo listę IPTV.", 13, 0xFFA1A1A8, false));
        LinearLayout row = null;
        for (int i = 0; i < list.size(); i++) {
            Profile pr = list.get(i);
            if (i % 3 == 0) row = row(136);
            String where = pr.isIptv() ? host(Profile.IPTV_XTREAM.equals(pr.iptvKind) ? pr.lan : pr.url)
                    : pr.lan.isEmpty() ? pr.remote : pr.lan;
            String sub = pr.typeName() + " · " + where + " · " + pr.bouquets.size()
                    + (pr.isIptv() ? " grup(y)" : pr.isTvh() ? " tag(i)" : " bukiet(y)") + " · " + pr.modeName();
            add(row, tile("p:" + pr.id, pr.isIptv() ? R.drawable.ic_s_globe : pr.isTvh() ? R.drawable.ic_s_server : R.drawable.ic_tv,
                    pr.name, sub, "", true, sec,
                    v -> startActivity(new Intent(this, pr.isIptv() ? IptvEditActivity.class : ProfileEditActivity.class).putExtra("id", pr.id))));
        }
        fill(row, list.size() % 3 == 0 ? 0 : 3 - list.size() % 3);
        row = row(84);
        add(row, tile("add", R.drawable.ic_s_plus, "Dodaj źródło", "Enigma2 · TVHeadend · IPTV",
                "", false, list.isEmpty() ? sec : null,
                v -> startActivity(new Intent(this, AddSourceActivity.class))));
        fill(row, 2);

        // ---- OBRAZ I DŹWIĘK
        sec = section("OBRAZ I DŹWIĘK");
        row = row(84);
        add(row, tile("rate", R.drawable.ic_s_monitor, "Dopasuj odświeżanie ekranu", rateValue(),
                "Przełącza wyjście HDMI na częstotliwość kanału, żeby obraz był płynny.",
                false, sec, v -> { DisplayRate.setEnabled(this, !DisplayRate.enabled(this)); value(v, rateValue()); }));
        add(row, tile("dec", R.drawable.ic_s_cpu, "Dekodowanie obrazu", FfVideo.MODE_NAMES[FfVideo.mode(this)],
                "Automatyczne (zalecane): dekoder urządzenia, a programowy tam, gdzie urządzenie sobie nie radzi (na Androidzie 9 i starszych programowy tylko do zamknięcia aplikacji). Sprzętowe: zawsze dekoder urządzenia. Programowe: zawsze dekoder aplikacji.",
                false, sec, v -> { FfVideo.setMode(this, (FfVideo.mode(this) + 1) % FfVideo.MODE_NAMES.length); value(v, FfVideo.MODE_NAMES[FfVideo.mode(this)]); }));
        add(row, tile("buf", R.drawable.ic_s_wifi, "Bufor sieciowy", NetBuffer.NAMES[NetBuffer.get(this)],
                "Dłuższy bufor = mniej zacięć przy słabym Wi-Fi, ale kanał startuje wolniej.",
                false, sec, v -> { NetBuffer.set(this, (NetBuffer.get(this) + 1) % NetBuffer.NAMES.length); value(v, NetBuffer.NAMES[NetBuffer.get(this)]); }));
        row = row(84);
        add(row, tile("forget", R.drawable.ic_s_reset, "Zapomnij wybór dekodera", forgetValue(),
                "Kasuje to, co aplikacja sama zapamiętała po problemach z obrazem (dekoder programowy zamiast sprzętowego).",
                false, null, v -> { FfVideo.forget(this); value(v, "✓ zapomniano"); }), 3);
        fill(row, 3);

        // ---- NAPISY
        sec = section("NAPISY");
        row = row(84);
        add(row, tile("subs", R.drawable.ic_s_cc, "Rozmiar napisów", SubStyle.NAMES[SubStyle.size(this)],
                "",
                false, sec, v -> { SubStyle.setSize(this, (SubStyle.size(this) + 1) % SubStyle.SCALES.length); value(v, SubStyle.NAMES[SubStyle.size(this)]); }));
        fill(row, 2);

        // ---- TIMESHIFT (Enigma2 only: the box records the channel to its own disk)
        sec = section("TIMESHIFT");
        row = row(84);
        add(row, tile("ts", R.drawable.ic_rec_pause, "Timeshift (Enigma2)", tsValue(),
                "Dekoder nagrywa oglądany kanał na swój dysk: ◀ cofa, ▶ przewija, pauza zatrzymuje obraz. Gdy wyłączone, ◀ ▶ przełączają kanały. Ustawienia timeshiftu (ścieżka zapisu, opóźnienie startu) ustaw w Enigmie: Menu → Ustawienia → Timeshift. Wymaga dysku w dekoderze.",
                false, sec, this::toggleTimeshift));
        fill(row, 2);

        // ---- POMOC
        sec = section("POMOC");
        row = row(84);
        add(row, tile("help", R.drawable.ic_s_remote, "Sterowanie pilotem", "wszystkie przyciski",
                "",
                false, sec, v -> startActivity(new Intent(this, HelpActivity.class))));
        add(row, tile("about", R.drawable.ic_s_info, "O aplikacji", "KTV PLAY " + BuildConfig.VERSION_NAME,
                "",
                false, sec, v -> startActivity(new Intent(this, HelpActivity.class).putExtra("about", true))));
        add(row, tile("update", R.drawable.ic_s_reset, "Sprawdź aktualizacje", "masz " + BuildConfig.VERSION_NAME,
                "", false, sec, this::checkUpdate));

        // ---- TESTY (test builds only)
        if (KamLog.available()) {
            sec = section("TESTY (TYLKO WERSJA TESTOWA)");
            row = row(84);
            add(row, tile("log", R.drawable.ic_s_list, "Dziennik zdarzeń", logValue(),
                    "Zapisuje przełączenia kanałów, błędy i stan odtwarzacza (bez haseł), żeby można było znaleźć przyczynę problemu.",
                    false, sec, v -> { KamLog.setEnabled(this, !KamLog.enabled(this)); value(v, logValue()); }));
            add(row, tile("logclear", R.drawable.ic_s_trash, "Wyczyść dziennik", "kasuje zapisany dziennik",
                    "Kasuje cały zapisany dziennik zdarzeń.", false, sec, v -> { KamLog.clear(this); value(v, "✓ wyczyszczony"); }));
            fill(row, 1);
            row = row(84);
            add(row, tile("fakertk", R.drawable.ic_s_cpu, "Udawaj Realteka", FfVideo.fakeRealtek ? "TAK" : "NIE",
                    "Aplikacja zachowuje się tak, jakby to było pudełko z Realtekiem (do testów).",
                    false, sec, v -> { FfVideo.setTestFlags(this, !FfVideo.fakeRealtek, FfVideo.simStall); value(v, FfVideo.fakeRealtek ? "TAK" : "NIE"); }));
            add(row, tile("simstall", R.drawable.ic_s_monitor, "Symuluj zacięcie obrazu", FfVideo.SIM_NAMES[FfVideo.simStall],
                    "Strażnik obrazu uznaje, że obraz stoi: tylko przy dekoderze sprzętowym albo przy każdym (do testów).",
                    false, sec, v -> { FfVideo.setTestFlags(this, FfVideo.fakeRealtek, (FfVideo.simStall + 1) % 3); value(v, FfVideo.SIM_NAMES[FfVideo.simStall]); }));
            fill(row, 1);
        }

        lockRows(box);

        View f = focusKey != null ? tiles.get(focusKey) : null;
        if (f == null) f = tiles.get(list.isEmpty() ? "add" : "p:" + list.get(0).id);
        if (f != null) {
            final View ff = f;
            ff.requestFocus();
            if (ff == tiles.get("add") || (list.size() > 0 && ff == tiles.get("p:" + list.get(0).id))) sv.post(() -> sv.scrollTo(0, 0));
        }
    }

    // ---------------------------------------------------------------- building blocks

    /**
     * ◀ ▶ never leave a row: Android would otherwise jump from the last tile of a short row to a tile
     * further right in another section (e.g. "Wyczyść dziennik" → "Bufor sieciowy").
     */
    static void lockRows(ViewGroup box) {
        for (int i = 0; i < box.getChildCount(); i++) {
            View c = box.getChildAt(i);
            if (!(c instanceof LinearLayout) || ((LinearLayout) c).getOrientation() != LinearLayout.HORIZONTAL) continue;
            LinearLayout row = (LinearLayout) c;
            View first = null, last = null;
            for (int j = 0; j < row.getChildCount(); j++) {
                View t = row.getChildAt(j);
                if (!t.isFocusable()) continue;
                if (t.getId() == View.NO_ID) t.setId(View.generateViewId());
                if (first == null) first = t;
                last = t;
            }
            if (first != null) { first.setNextFocusLeftId(first.getId()); last.setNextFocusRightId(last.getId()); }
        }
    }

    private TextView section(String s) {
        TextView t = Ui.text(this, s, 12, 0xFFA1A1A8, true);
        t.setLetterSpacing(0.08f);
        t.setPadding(Ui.dp(this, 2), Ui.dp(this, 16), 0, Ui.dp(this, 7));
        box.addView(t, Ui.fill());
        return t;
    }

    private LinearLayout row(int heightDp) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, heightDp));
        lp.bottomMargin = Ui.dp(this, 10);
        box.addView(r, lp);
        return r;
    }

    private void add(LinearLayout row, View tile) { add(row, tile, 2); }

    /** weight: 2 = one third of the row, 3 = half. */
    private void add(LinearLayout row, View tile, int weight) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight);
        lp.leftMargin = row.getChildCount() == 0 ? 0 : Ui.dp(this, 10);
        row.addView(tile, lp);
    }

    /** Empty, unfocusable places so tiles keep their width (weight units, 2 = one tile). */
    private void fill(LinearLayout row, int tilesOrHalf) {
        if (row == null || tilesOrHalf <= 0) return;
        int w = tilesOrHalf == 3 && row.getChildCount() == 1 && ((LinearLayout.LayoutParams) row.getChildAt(0).getLayoutParams()).weight == 3 ? 3 : tilesOrHalf * 2;
        View s = new View(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 1, w);
        lp.leftMargin = Ui.dp(this, 10);
        row.addView(s, lp);
    }

    /**
     * A tile: icon, bold label, value line (turns yellow with the focus). big = source tile (centred, large icon).
     * sectionTitle: when this tile gets the focus, the section title above it is scrolled into view too.
     */
    private View tile(String key, int icon, String label, String value, String desc, boolean big,
                      TextView sectionTitle, View.OnClickListener click) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(big ? Gravity.CENTER : Gravity.CENTER_VERTICAL | Gravity.START);
        t.setBackgroundResource(R.drawable.bg_tile);
        int p = Ui.dp(this, 14);
        t.setPadding(p, Ui.dp(this, 8), p, Ui.dp(this, 8));
        t.setFocusable(true);
        t.setClickable(true);
        t.setOnClickListener(click);

        ImageView iv = new ImageView(this);
        iv.setImageResource(icon);
        iv.setDuplicateParentStateEnabled(true);
        iv.setImageTintList(getColorStateList(R.color.tile_icon));
        int is = Ui.dp(this, big ? 44 : 24);
        t.addView(iv, new LinearLayout.LayoutParams(is, is));

        TextView l = Ui.text(this, label, big ? 19 : 15, 0xFFF2F2F2, true);
        l.setSingleLine(true);
        l.setEllipsize(TextUtils.TruncateAt.END);
        l.setPadding(0, Ui.dp(this, big ? 8 : 5), 0, 0);
        if (big) l.setGravity(Gravity.CENTER);
        t.addView(l, Ui.wrap());

        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(big ? 13 : 12);
        v.setMaxLines(big ? 2 : 1);
        v.setEllipsize(TextUtils.TruncateAt.END);
        v.setDuplicateParentStateEnabled(true);
        v.setTextColor(getColorStateList(R.color.tile_sub));
        v.setPadding(0, Ui.dp(this, 2), 0, 0);
        if (big) v.setGravity(Gravity.CENTER);
        t.addView(v, Ui.wrap());
        t.setTag(v);

        t.setOnFocusChangeListener((view, has) -> {
            if (!has) return;
            focusKey = key;
            // Only the tile's own description; tiles without one leave the line empty (its space stays, nothing jumps).
            hint.setText(desc);
            hint.setVisibility(desc.isEmpty() ? View.INVISIBLE : View.VISIBLE);
            if (sectionTitle != null) sv.post(() -> {
                int top = sectionTitle.getTop();
                if (top < sv.getScrollY()) sv.smoothScrollTo(0, Math.max(0, top - Ui.dp(this, 4)));
            });
        });
        tiles.put(key, t);
        return t;
    }

    /** "Sprawdź aktualizacje": asks GitHub now and offers the newer version, if there is one. */
    private void checkUpdate(View tile) {
        if (!(getBaseContext() instanceof android.app.Activity)) return;
        android.app.Activity host = (android.app.Activity) getBaseContext();
        value(tile, "sprawdzam…");
        Updater.check((r, err) -> {
            if (err != null) { value(tile, "brak połączenia z GitHubem"); return; }
            if (r == null) { value(tile, "✓ masz najnowszą (" + BuildConfig.VERSION_NAME + ")"); return; }
            value(tile, "jest wersja " + r.version);
            Updater.offer(host, r);
        });
    }

    private static void value(View tile, String s) {
        ((TextView) tile.getTag()).setText(s);
    }

    /** Only the server name of a link (passwords in IPTV links are not shown). */
    private static String host(String url) {
        try {
            String h = android.net.Uri.parse(url.contains("://") ? url : "http://" + url).getHost();
            return h == null ? "" : h;
        } catch (Exception e) {
            return "";
        }
    }

    private String tsValue() { return Timeshift.enabled(this) ? "WŁĄCZONY" : "WYŁĄCZONY"; }

    /** On only when an Enigma2 box has a disk to record on; off at once. */
    private void toggleTimeshift(View tile) {
        if (Timeshift.enabled(this)) {
            Timeshift.setEnabled(this, false);
            value(tile, tsValue());
            return;
        }
        List<Profile> e2 = new java.util.ArrayList<>();
        for (Profile p : ProfileStore.load(this)) if (!p.isIptv() && !p.isTvh()) e2.add(p);
        if (e2.isEmpty()) { value(tile, "tylko dla dekodera Enigma2"); return; }
        value(tile, "sprawdzam dysk dekodera…");
        new Thread(() -> {
            String err = null;
            for (Profile p : e2) {
                E2Source.TsConfig s = new E2Source(p).tsConfig();
                if (s.error == null) { err = null; break; }
                err = s.error;
            }
            final String why = err;
            tile.post(() -> {
                if (why != null) {
                    value(tile, "nie włączono – ustaw timeshift w Enigmie");
                    new android.app.AlertDialog.Builder(tile.getContext()).setTitle("Timeshift nie został włączony")
                            .setMessage(why).setPositiveButton("OK", null).show();
                    return;
                }
                Timeshift.setEnabled(this, true);
                value(tile, tsValue());
            });
        }).start();
    }

    private String rateValue() { return DisplayRate.enabled(this) ? "WŁĄCZONE" : "WYŁĄCZONE"; }
    private String logValue() { return KamLog.enabled(this) ? "WŁĄCZONY" : "WYŁĄCZONY"; }
    private String forgetValue() {
        return FfVideo.remembered(this) ? "zapamiętany: dekoder programowy" : "nic nie jest zapamiętane";
    }
}
