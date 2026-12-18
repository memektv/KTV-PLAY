package pl.kamtv;

import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Add or edit an IPTV tile: M3U playlist link or Xtream Codes account (live TV only). */
public class IptvEditActivity extends Screen {

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler h = new Handler(Looper.getMainLooper());
    private Profile p;
    private boolean isNew;
    private EditText name, url, server, user, pass, epg;
    private RadioButton kindM3u, kindXtream;
    private LinearLayout m3uBox, xtreamBox, groupBox;
    private TextView status;
    private final List<CheckBox> groupChecks = new ArrayList<>();
    private Ui.SelectAll selectAll;
    private final List<String[]> groupData = new ArrayList<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String id = getIntent().getStringExtra("id");
        p = id == null ? null : ProfileStore.find(this, id);
        isNew = p == null;
        if (p == null) {
            p = Profile.newOfType(Profile.TYPE_IPTV);
            p.name = freeName();
        }

        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 48), Ui.dp(this, 26), Ui.dp(this, 48), Ui.dp(this, 40));
        sv.addView(box);
        setContentView(sv);
        box.addView(Ui.text(this, "KTV PLAY  ›  Ustawienia  ›  " + (isNew ? "Nowy profil IPTV" : "Profil „" + p.name + "” (IPTV)"), 18, 0xFFF2F2F2, true));

        LinearLayout cols = new LinearLayout(this);
        box.addView(cols, Ui.fill());
        LinearLayout left = column(cols), right = column(cols);
        ((LinearLayout.LayoutParams) right.getLayoutParams()).leftMargin = Ui.dp(this, 24);

        left.addView(Ui.section(this, "ŹRÓDŁO"));
        left.addView(Ui.label(this, "Nazwa (napis na kafelku pod „Telewizja”)"));
        left.addView(name = Ui.field(this, p.name, false, false), Ui.fill());
        RadioGroup rg = new RadioGroup(this);
        kindM3u = radio("Lista M3U (link)");
        kindXtream = radio("Xtream Codes (tylko TV na żywo)");
        rg.addView(kindM3u, Ui.fill());
        rg.addView(kindXtream, Ui.fill());
        left.addView(rg, Ui.fill());

        m3uBox = new LinearLayout(this);
        m3uBox.setOrientation(LinearLayout.VERTICAL);
        m3uBox.addView(Ui.label(this, "Link do listy M3U / M3U8"));
        m3uBox.addView(url = Ui.field(this, p.url, false, false), Ui.fill());
        url.setHint("http://… lub https://…");
        if (TestExamples.IPTV_M3U != null) {             // test builds only
        Button example = Ui.button(this, TestExamples.IPTV_M3U_BUTTON);
        example.setOnClickListener(v -> {
            url.setText(TestExamples.IPTV_M3U);
            status(TestExamples.IPTV_M3U_NOTE, 0xFFA1A1A8);
        });
        addSpaced(m3uBox, example);
        }
        left.addView(m3uBox, Ui.fill());

        xtreamBox = new LinearLayout(this);
        xtreamBox.setOrientation(LinearLayout.VERTICAL);
        boolean xt = Profile.IPTV_XTREAM.equals(p.iptvKind);
        xtreamBox.addView(Ui.label(this, "Adres serwera (z portem)"));
        xtreamBox.addView(server = Ui.field(this, xt ? p.lan : "", false, false), Ui.fill());
        server.setHint("np. http://serwer:8080");
        xtreamBox.addView(Ui.label(this, "Użytkownik"));
        xtreamBox.addView(user = Ui.field(this, xt ? p.user : "", false, false), Ui.fill());
        xtreamBox.addView(Ui.label(this, "Hasło"));
        xtreamBox.addView(pass = Ui.field(this, xt ? p.pass : "", true, false), Ui.fill());
        xtreamBox.addView(Ui.text(this, "Tylko kanały na żywo – filmy i seriale (VOD) nie są obsługiwane.", 12, 0xFF8A8A92, false), Ui.fill());
        left.addView(xtreamBox, Ui.fill());

        left.addView(Ui.section(this, "PROGRAM TV (EPG)"));
        left.addView(Ui.label(this, "Link do programu XMLTV (.xml lub .xml.gz) – opcjonalnie"));
        left.addView(epg = Ui.field(this, p.epgUrl, false, false), Ui.fill());
        epg.setHint("puste = z listy M3U (url-tvg) albo z serwera Xtream");
        if (TestExamples.IPTV_EPG != null) {             // test builds only
        Button epgEx = Ui.button(this, TestExamples.IPTV_EPG_BUTTON);
        epgEx.setOnClickListener(v -> {
            epg.setText(TestExamples.IPTV_EPG);
            status(TestExamples.IPTV_EPG_NOTE, 0xFFA1A1A8);
        });
        addSpaced(left, epgEx);
        }

        (xt ? kindXtream : kindM3u).setChecked(true);
        showKind();
        rg.setOnCheckedChangeListener((g, c) -> showKind());

        right.addView(Ui.section(this, "GRUPY KANAŁÓW"));
        Button load = Ui.button(this, "Pobierz grupy kanałów");
        load.setOnClickListener(v -> loadGroups());
        right.addView(load, Ui.fill());
        selectAll = new Ui.SelectAll(this, groupChecks);
        LinearLayout.LayoutParams sap = Ui.fill();
        sap.topMargin = Ui.dp(this, 8);   // the same gap as between the other buttons
        right.addView(selectAll.row, sap);
        groupBox = new LinearLayout(this);
        groupBox.setOrientation(LinearLayout.VERTICAL);
        right.addView(groupBox, Ui.fill());
        for (String[] g : p.bouquets) addGroup(g, true);

        // Saving sits on the left, under the fields: a long group list on the right does not push it down.
        left.addView(Ui.section(this, "ZAPIS"));
        status = Ui.text(this, "Zapis jest możliwy po pobraniu listy i zaznaczeniu grup.", 13, 0xFFA1A1A8, false);
        left.addView(status, Ui.fill());
        Button save = Ui.button(this, "Testuj i zapisz");
        save.setOnClickListener(v -> testAndSave());
        addSpaced(left, save);
        Button cancel = Ui.button(this, "Anuluj");
        cancel.setOnClickListener(v -> onBack());
        addSpaced(left, cancel);
        if (!isNew) {
            Button reset = Ui.button(this, "Wyczyść domyślne audio i napisy");
            reset.setOnClickListener(v -> {
                p.prefAudio = "";
                p.prefText = "";
                p.prefTextRole = 0;
                ProfileStore.put(this, p);
                status("Domyślne audio i napisy wyczyszczone.", 0xFF3DDC84);
            });
            addSpaced(left, reset);
            Button del = Ui.button(this, "Usuń profil");
            del.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setTitle("Usunąć profil „" + p.name + "”?")
                    .setPositiveButton("Usuń", (d, w) -> { ProfileStore.remove(this, p.id); finish(); })
                    .setNegativeButton("Anuluj", null).show());
            addSpaced(left, del);
        }
        (isNew ? kindM3u : save).requestFocus();
        baseline = sig(fromForm(true));
    }

    /** The form as it was when the screen opened (a new profile has nothing saved to compare with). */
    private String baseline;

    /** The form as text without the audio/subtitle choice, which is not on the form; equal text = nothing changed. */
    private static String sig(Profile x) {
        try {
            org.json.JSONObject o = x.toJson();
            o.remove("prefAudio");
            o.remove("prefText");
            o.remove("prefTextRole");
            return o.toString();
        } catch (Exception e) { return ""; }
    }

    /** BACK or "Anuluj": with unsaved changes I ask first, so a stray press does not lose them. */
    @Override protected void onBack() {
        Profile saved = ProfileStore.find(this, p.id);
        String base = saved != null ? sig(saved) : baseline;
        if (base == null || base.equals(sig(fromForm(true)))) { finish(); return; }
        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle("Zapisać zmiany?")
                .setMessage("Zmiany w profilu „" + (saved != null ? saved.name : p.name) + "” nie są zapisane.")
                .setPositiveButton("Testuj i zapisz", (x, w) -> testAndSave())
                .setNeutralButton("Wyjdź bez zapisu", (x, w) -> finish())
                .setNegativeButton("Anuluj", null)
                .show();
        Button no = d.getButton(AlertDialog.BUTTON_NEGATIVE);   // a stray OK must not drop the changes
        if (no != null) no.requestFocus();
    }


    @Override
    protected void onResume() {
        super.onResume();
    }
    @Override
    protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    private String freeName() {
        Set<String> used = new HashSet<>();
        for (Profile x : ProfileStore.load(this)) used.add(x.name.trim().toLowerCase(Locale.ROOT));
        int n = 1;
        while (used.contains("tv" + n)) n++;
        return "TV" + n;
    }

    private void showKind() {
        boolean xt = kindXtream.isChecked();
        m3uBox.setVisibility(xt ? View.GONE : View.VISIBLE);
        xtreamBox.setVisibility(xt ? View.VISIBLE : View.GONE);
    }

    private LinearLayout column(LinearLayout parent) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        parent.addView(c, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return c;
    }

    private void addSpaced(LinearLayout parent, View v) {
        LinearLayout.LayoutParams lp = Ui.fill();
        lp.topMargin = Ui.dp(this, 8);
        parent.addView(v, lp);
    }

    private RadioButton radio(String s) {
        RadioButton r = new RadioButton(this, null, 0, R.style.Radio);
        r.setText(s);
        return r;
    }

    private void addGroup(String[] g, boolean checked) {
        String label = g.length > 2 ? g[1] + "   (" + g[2] + " kan.)" : g[1];
        CheckBox c = Ui.check(this, label, checked);
        groupChecks.add(c);
        groupData.add(new String[]{g[0], g[1]});
        groupBox.addView(c, Ui.fill());
        selectAll.track(c);
    }

    private void status(String s, int color) {
        status.setText(s);
        status.setTextColor(color);
    }

    private Profile fromForm(boolean withGroups) {
        Profile x = Profile.newOfType(Profile.TYPE_IPTV);
        x.id = p.id;
        x.name = name.getText().toString().trim();
        if (kindXtream.isChecked()) {
            x.iptvKind = Profile.IPTV_XTREAM;
            x.lan = server.getText().toString().trim();
            x.user = user.getText().toString().trim();
            x.pass = pass.getText().toString();
        } else {
            x.iptvKind = Profile.IPTV_M3U;
            x.url = url.getText().toString().trim();
        }
        x.epgUrl = epg.getText().toString().trim();
        x.prefAudio = p.prefAudio;
        x.prefText = p.prefText;
        x.prefTextRole = p.prefTextRole;
        if (withGroups) {
            List<String[]> ticked = new ArrayList<>();
            for (int i = 0; i < groupChecks.size(); i++) if (groupChecks.get(i).isChecked()) ticked.add(groupData.get(i));
            for (String[] old : p.bouquets) {
                for (int i = 0; i < ticked.size(); i++) if (ticked.get(i)[0].equals(old[0])) { x.bouquets.add(ticked.remove(i)); break; }
            }
            x.bouquets.addAll(ticked);
        }
        return x;
    }

    private String missing(Profile x) {
        if (Profile.IPTV_XTREAM.equals(x.iptvKind)) {
            if (x.lan.isEmpty()) return "Wpisz adres serwera Xtream.";
            if (x.user.isEmpty() || x.pass.isEmpty()) return "Wpisz użytkownika i hasło Xtream.";
        } else if (!x.url.startsWith("http://") && !x.url.startsWith("https://")) {
            return "Wpisz link do listy (http:// lub https://).";
        }
        return null;
    }

    private static String msg(Throwable e) {
        if (e instanceof OutOfMemoryError) return "lista jest za duża dla pamięci tego urządzenia";
        return e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
    }

    private void loadGroups() {
        Profile x = fromForm(true);
        String m = missing(x);
        if (m != null) { status(m, 0xFFFF6B6B); return; }
        status("Pobieram listę…", 0xFFA1A1A8);
        io.execute(() -> {
            try {
                Source src = Source.of(x);
                List<String[]> list = src.groups();
                int vod = src instanceof IptvSource ? ((IptvSource) src).skippedVod : 0;
                h.post(() -> {
                    Set<String> selected = new HashSet<>();
                    for (String[] s : x.bouquets) selected.add(s[0]);
                    // A new list: every group ticked (untick what you do not want).
                    boolean all = selected.isEmpty();
                    groupBox.removeAllViews();
                    groupChecks.clear(); selectAll.update();
                    groupData.clear();
                    for (String[] g : list) addGroup(g, all || selected.contains(g[0]));
                    if (list.isEmpty()) status("Lista nie ma kanałów.", 0xFFFF6B6B);
                    else status("Zaznacz grupy, które chcesz mieć na tym kafelku." + (vod > 0
                            ? " Pominięto " + vod + " filmów i seriali (aplikacja jest tylko do TV na żywo)." : ""), 0xFF3DDC84);
                    if (!groupChecks.isEmpty()) groupChecks.get(0).requestFocus();
                });
            } catch (Throwable e) {   // also OutOfMemoryError: a message, never a closed app
                KamLog.e("iptv", "groups failed", e);
                h.post(() -> status("Nie udało się pobrać listy: " + msg(e), 0xFFFF6B6B));
            }
        });
    }

    private void testAndSave() {
        Profile x = fromForm(true);
        if (x.name.isEmpty()) { status("Wpisz nazwę profilu.", 0xFFFF6B6B); return; }
        String m = missing(x);
        if (m != null) { status(m, 0xFFFF6B6B); return; }
        if (x.bouquets.isEmpty()) { status("Pobierz grupy i zaznacz co najmniej jedną.", 0xFFFF6B6B); return; }
        status("Sprawdzam listę…", 0xFFA1A1A8);
        io.execute(() -> {
            try {
                Source c = Source.of(x);
                String about = c.about();
                List<Channel> ch = c.channels();
                if (ch.isEmpty()) throw new Exception("Wybrane grupy nie mają kanałów");
                h.post(() -> {
                    ProfileStore.put(this, x);
                    ProfileStore.clearSortModes(this, x.id);
                    status("✓ " + about + ", wybrano " + ch.size() + " kanałów. Zapisano.", 0xFF3DDC84);
                    h.postDelayed(this::finish, 1500);
                });
            } catch (Throwable e) {
                KamLog.e("iptv", "test failed", e);
                h.post(() -> status("✗ Test nieudany: " + msg(e) + ". Nic nie zapisano.", 0xFFFF6B6B));
            }
        });
    }
}
