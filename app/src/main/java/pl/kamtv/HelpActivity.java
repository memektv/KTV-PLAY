package pl.kamtv;

import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** "Sterowanie pilotem" (remote cheat sheet) or, with extra "about", "O aplikacji". */
public class HelpActivity extends Screen {
    private static final String[][] ROWS = {
            {"Menu startowe", "◀ ▶ wybór · OK wejdź · WSTECZ wyjście z aplikacji"},
            {"Lista kanałów", "▲ ▼ kanał · ◀ ▶ strona · OK oglądaj · przytrzymaj OK: przewodnik · WSTECZ menu startowe"},
            {"Grupy", "▲ na pierwszym kanale: zakładki grup · ◀ ▶ zmiana grupy · ▼ / OK powrót (IPTV: ◀ panel grup)"},
            {"Oglądanie", "▲ lista kanałów · ▼ przewodnik EPG · ◀ ▶ kanał −/+ · OK info · przytrzymaj OK: audio i napisy"},
            {"", "WSTECZ: chowa pasek info / zamyka opis / wraca do listy kanałów"},
            {"Timeshift (Enigma2)", "gdy włączony w Ustawieniach: ◀ cofa · ▶ przewija · pauza zatrzymuje · OK pasek · WSTECZ na żywo · kanał −/+ przyciskami CH lub z listy"},
            {"Przewodnik EPG", "▲ ▼ kanał · ◀ ▶ program · OK: wybór opcji · przytrzymaj OK: pełny opis"},
            {"Bezpieczeństwo", "Po 12 h bez użycia pilota pytanie „Czy nadal oglądasz?”, po minucie stop"},
            {"Telefon", "dotknij: pasek / lista (z timeshiftem: pasek z pauzą, przeciągnij, by cofnąć) · 2× dotknij: info · przytrzymaj: audio i napisy · przesuń w górę: lista · przesuń w dół: przewodnik"},
    };

    /** Licence notes shown under "O aplikacji" (full texts: LICENSE and THIRD_PARTY_NOTICES.md in the source). */
    private static final String LICENSES =
            "LICENCJA\n"
            + "KTV PLAY © 2026 me me\n"
            + "KTV PLAY jest wolnym oprogramowaniem na licencji GNU GPL v3: możesz go rozpowszechniać i zmieniać "
            + "na jej warunkach. Program jest dostarczany BEZ JAKIEJKOLWIEK GWARANCJI. Pełny tekst licencji "
            + "i kod źródłowy są w repozytorium projektu: " + Updater.PAGE + "\n\n"
            + "UŻYTE BIBLIOTEKI\n"
            + "AndroidX Media3, AndroidX RecyclerView (Google) – Apache License 2.0\n"
            + "FFmpeg 7.1.1, dekoder obrazu (ffmpeg.org) – GNU LGPL 2.1 lub nowsza\n"
            + "media3-ffmpeg-decoder, dekoder dźwięku (Jellyfin, zawiera FFmpeg) – GNU GPL v3";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        boolean about = getIntent().getBooleanExtra("about", false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0B0B0C);
        root.setPadding(Ui.dp(this, 48), Ui.dp(this, 24), Ui.dp(this, 48), Ui.dp(this, 14));
        root.addView(SettingsActivity.header(this, "Ustawienia", about ? "O aplikacji" : "Sterowanie pilotem"));

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, Ui.dp(this, 16), 0, Ui.dp(this, 8));
        sv.addView(box);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        if (about) {
            LinearLayout r = new LinearLayout(this);
            r.setGravity(android.view.Gravity.CENTER_VERTICAL);
            ImageView logo = new ImageView(this);
            logo.setImageResource(R.drawable.logo_wide);
            logo.setAdjustViewBounds(true);
            r.addView(logo, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 52)));
            TextView t = Ui.text(this, "KTV PLAY " + BuildConfig.VERSION_NAME + " (beta)\nAdresy i hasła są zapisane tylko na tym urządzeniu.\nKod źródłowy i nowe wersje: " + Updater.PAGE, 14, 0xFFA1A1A8, false);
            t.setLineSpacing(0, 1.3f);
            t.setPadding(Ui.dp(this, 24), 0, 0, 0);
            r.addView(t);
            box.addView(r);
            TextView lic = Ui.text(this, LICENSES, 12, 0xFFA1A1A8, false);
            lic.setLineSpacing(0, 1.25f);
            lic.setPadding(0, Ui.dp(this, 18), 0, 0);
            box.addView(lic);
        } else {
            for (String[] row : ROWS) {
                LinearLayout r = new LinearLayout(this);
                r.addView(Ui.text(this, row[0], 13, 0xFFF2F2F2, true), new LinearLayout.LayoutParams(Ui.dp(this, 190), ViewGroup.LayoutParams.WRAP_CONTENT));
                r.addView(Ui.text(this, row[1], 13, 0xFFC8C8CD, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                r.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
                box.addView(r);
            }
        }
        Button close = Ui.button(this, "OK – zamknij");
        close.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 200), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 10);
        root.addView(close, lp);
        setContentView(root);
        close.requestFocus();
    }
}
