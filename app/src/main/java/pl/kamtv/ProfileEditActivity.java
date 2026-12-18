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
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Add or edit an Enigma2 or TVHeadend profile. Saving is only possible after a successful test. */
public class ProfileEditActivity extends Screen {
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler h = new Handler(Looper.getMainLooper());
    private Profile p;
    private boolean isNew, tvh;
    private EditText name, lan, remote, httpPort, streamPort, user, pass;
    private CheckBox zap;
    private RadioButton modePass, modeTrans;
    private RadioGroup tvhModes;
    private LinearLayout found, groupBox;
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
            String type = getIntent().getStringExtra("type");
            p = Profile.newOfType(type == null ? Profile.TYPE_E2 : type);
            p.name = freeName();
        }
        tvh = p.isTvh();
        String server = tvh ? "serwera TVHeadend" : "dekodera";

        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 48), Ui.dp(this, 26), Ui.dp(this, 48), Ui.dp(this, 40));
        sv.addView(box);
        setContentView(sv);

        box.addView(Ui.text(this, "KTV PLAY  ›  Ustawienia  ›  " + (isNew ? "Nowy profil " + p.typeName() : "Profil „" + p.name + "” (" + p.typeName() + ")"),
                18, 0xFFF2F2F2, true));

        LinearLayout cols = new LinearLayout(this);
        box.addView(cols, Ui.fill());
        LinearLayout left = column(cols, 1f), right = column(cols, 1f);
        ((LinearLayout.LayoutParams) right.getLayoutParams()).leftMargin = Ui.dp(this, 24);

        left.addView(Ui.section(this, "POŁĄCZENIE"));
        left.addView(Ui.label(this, "Nazwa (napis na kafelku pod „Telewizja”)"));
        left.addView(name = Ui.field(this, p.name, false, false), Ui.fill());
        left.addView(Ui.label(this, "Adres " + server + " w domu (LAN)"));
        left.addView(lan = Ui.field(this, p.lan, false, false), Ui.fill());
        lan.setHint("np. adres IP");
        Button scan = Ui.button(this, tvh ? "Szukaj TVHeadend w sieci" : "Szukaj dekodera w sieci");
        scan.setOnClickListener(v -> scan());
        addSpaced(left, scan);
        found = new LinearLayout(this);
        found.setOrientation(LinearLayout.VERTICAL);
        left.addView(found, Ui.fill());
        left.addView(Ui.label(this, "Adres poza domem (Tailscale) – używany, gdy domowy nie odpowiada"));
        left.addView(remote = Ui.field(this, p.remote, false, false), Ui.fill());
        remote.setHint("opcjonalnie");
        LinearLayout ports = new LinearLayout(this);
        LinearLayout pa = column(ports, 1f), pb = column(ports, 1f);
        ((LinearLayout.LayoutParams) pb.getLayoutParams()).leftMargin = Ui.dp(this, 12);
        pa.addView(Ui.label(this, tvh ? "Port HTTP" : "Port OpenWebif"));
        pa.addView(httpPort = Ui.field(this, String.valueOf(p.httpPort), false, true), Ui.fill());
        if (!tvh) {
            pb.addView(Ui.label(this, "Port streamu"));
            pb.addView(streamPort = Ui.field(this, String.valueOf(p.streamPort), false, true), Ui.fill());
        }
        left.addView(ports, Ui.fill());
        LinearLayout cred = new LinearLayout(this);
        LinearLayout ca = column(cred, 1f), cb = column(cred, 1f);
        ((LinearLayout.LayoutParams) cb.getLayoutParams()).leftMargin = Ui.dp(this, 12);
        ca.addView(Ui.label(this, "Użytkownik"));
        ca.addView(user = Ui.field(this, p.user, false, false), Ui.fill());
        cb.addView(Ui.label(this, "Hasło"));
        cb.addView(pass = Ui.field(this, p.pass, true, false), Ui.fill());
        left.addView(cred, Ui.fill());

        right.addView(Ui.section(this, "STREAM"));
        if (tvh) {
            tvhModes = new RadioGroup(this);
            right.addView(tvhModes, Ui.fill());
            setTvhModes(java.util.Collections.singletonList(p.streamProfile));
            right.addView(Ui.text(this, "Profile streamu pobiorą się razem z tagami. Pass = bez transkodowania (zalecane).",
                    12, 0xFF8A8A92, false), Ui.fill());
        } else {
            RadioGroup rg = new RadioGroup(this);
            modePass = radio("Pass – na żywo, bez zmian (zalecane)");
            modeTrans = radio("Transkodowanie – port i jakość wg ustawień dekodera");
            rg.addView(modePass, Ui.fill());
            rg.addView(modeTrans, Ui.fill());
            (p.transcode ? modeTrans : modePass).setChecked(true);
            right.addView(rg, Ui.fill());
            right.addView(Ui.text(this, "Jakość transkodowania (H.264/H.265, rozdzielczość, bitrate) ustawiasz w dekoderze: OpenWebif → Transcoding.",
                    12, 0xFF8A8A92, false), Ui.fill());
            zap = Ui.check(this, "Przełącz kanał na dekoderze przed streamem (bez wybudzania)", p.zap);
            addSpaced(right, zap);
        }

        right.addView(Ui.section(this, tvh ? "TAGI KANAŁÓW DO IMPORTU" : "BUKIETY DO IMPORTU"));
        Button load = Ui.button(this, tvh ? "Pobierz tagi i profile streamu" : "Pobierz listę bukietów z dekodera");
        load.setId(View.generateViewId());
        // From the password field RIGHT goes on to fetching the groups; DOWN reaches the saving buttons below.
        pass.setNextFocusRightId(load.getId());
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
        status = Ui.text(this, "Zapis jest możliwy po udanym teście połączenia i streamu.", 13, 0xFFA1A1A8, false);
        left.addView(status, Ui.fill());
        Button save = Ui.button(this, "Testuj i zapisz");
        save.setOnClickListener(v -> testAndSave());
        addSpaced(left, save);
        Button cancel = Ui.button(this, "Anuluj");
        cancel.setOnClickListener(v -> onBack());
        addSpaced(left, cancel);
        if (!isNew) {
            Button refresh = Ui.button(this, "Odśwież dane z " + (tvh ? "serwera" : "dekodera") + " (" + (tvh ? "tagi" : "bukiety") + " i picony)");
            refresh.setOnClickListener(v -> refresh());
            addSpaced(left, refresh);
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
        (isNew ? scan : save).requestFocus();
        baseline = sig(fromForm());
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
        if (base == null || base.equals(sig(fromForm()))) { finish(); return; }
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

    /** Finds the saved bouquets/tags again (by name, if the box got a new list) and forgets stored picons. */
    private void refresh() {
        status("Odświeżanie…", 0xFFA1A1A8);
        Profile saved = ProfileStore.find(this, p.id);
        if (saved == null) return;
        io.execute(() -> {
            String msg;
            int color = 0xFF3DDC84;
            try {
                List<String[]> live = Source.of(saved).groups();
                int[] st = new int[3];
                List<String[]> fixed = Source.remap(saved.bouquets, live, st);
                if (fixed != null) {
                    saved.bouquets.clear();
                    saved.bouquets.addAll(fixed);
                    ProfileStore.put(this, saved);
                }
                PiconLoader.clearAll(this);
                String w = tvh ? "Tagi" : "Bukiety";
                msg = w + ": " + st[0] + " bez zmian" + (st[1] > 0 ? ", " + st[1] + " znalezione po nazwie" : "")
                        + (st[2] > 0 ? ", " + st[2] + " nie ma już na " + (tvh ? "serwerze" : "dekoderze") + " – pobierz listę i wybierz" : "")
                        + ". Picony pobiorą się od nowa.";
                if (st[2] > 0) color = 0xFFF5C000;
                KamLog.i("refresh", "profile \"" + saved.name + "\": " + msg);
                h.post(() -> {
                    p.bouquets.clear();
                    p.bouquets.addAll(saved.bouquets);
                    groupBox.removeAllViews();
                    groupChecks.clear(); selectAll.update();
                    groupData.clear();
                    for (String[] g : p.bouquets) addGroup(g, true);
                });
            } catch (Exception e) {
                msg = "Nie udało się połączyć: " + e.getMessage();
                color = 0xFFFF6B6B;
            }
            final String m = msg;
            final int c = color;
            h.post(() -> status(m, c));
        });
    }

    /** Default name of a new tile: TV1, TV2, … (first one not used yet). */
    private String freeName() {
        java.util.Set<String> used = new java.util.HashSet<>();
        for (Profile x : ProfileStore.load(this)) used.add(x.name.trim().toLowerCase(java.util.Locale.ROOT));
        int n = 1;
        while (used.contains("tv" + n)) n++;
        return "TV" + n;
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

    private LinearLayout column(LinearLayout parent, float weight) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        parent.addView(c, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight));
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

    /** TVHeadend stream profiles as radio buttons; "pass" first and selected by default. */
    private void setTvhModes(List<String> names) {
        String want = selectedTvhProfile();
        if (want == null) want = p.streamProfile == null || p.streamProfile.isEmpty() ? "pass" : p.streamProfile;
        List<String> list = new ArrayList<>(names);
        list.remove("pass");
        list.add(0, "pass");
        tvhModes.removeAllViews();
        RadioButton sel = null;
        for (String n : list) {
            RadioButton r = radio("pass".equals(n) ? "pass – na żywo, bez zmian (zalecane)" : n + " – transkodowanie");
            r.setTag(n);
            tvhModes.addView(r, Ui.fill());
            if (n.equals(want)) sel = r;
        }
        if (sel == null) sel = (RadioButton) tvhModes.getChildAt(0);
        sel.setChecked(true);
    }

    private String selectedTvhProfile() {
        if (tvhModes == null) return null;
        for (int i = 0; i < tvhModes.getChildCount(); i++) {
            RadioButton r = (RadioButton) tvhModes.getChildAt(i);
            if (r.isChecked()) return (String) r.getTag();
        }
        return null;
    }

    private void addGroup(String[] g, boolean checked) {
        String label = g.length > 2 ? g[1] + "   (" + g[2] + " kan.)" : g[1];
        CheckBox c = Ui.check(this, label, checked);
        groupChecks.add(c);
        groupData.add(new String[]{g[0], g[1]});
        groupBox.addView(c, Ui.fill());
        selectAll.track(c);
    }

    /**
     * Without zapping the box could not tune the first channel. With one tuner that can never work for other
     * transponders, so I refuse to save; with more tuners it may be just a busy one, so I save and warn.
     * Runs on the io thread.
     */
    private void noTuner(Profile x, E2Source c, Channel first, String model, int count) {
        List<String> t;
        try { t = c.tuners(); } catch (Exception e) { t = new ArrayList<>(); }
        StringBuilder list = new StringBuilder();
        for (String s : t) list.append("\n• ").append(s);
        String why = "Dekoder (" + model + ") nie podał kanału „" + first.name + "” bez przełączania – nie ma wolnego tunera, który go odbierze."
                + (t.isEmpty() ? "" : "\nTunery:" + list);
        if (t.size() >= 2) {
            h.post(() -> {
                ProfileStore.put(this, x);
                status("⚠ Zapisano (" + count + " kanałów), ale: " + why
                        + "\nJeśli drugi tuner jest w pętli od pierwszego (loop-through) albo na innym satelicie,"
                        + " zaznacz „Przełącz kanał na dekoderze przed streamem”.", 0xFFFFC857);
            });
        } else {
            h.post(() -> status("✗ " + why + "\nPrzy jednym tunerze zaznacz „Przełącz kanał na dekoderze przed streamem”."
                    + " Nic nie zapisano.", 0xFFFF6B6B));
        }
    }

    private void status(String s, int color) {
        status.setText(s);
        status.setTextColor(color);
    }

    private int num(EditText e, int def) {
        if (e == null) return def;
        try { return Integer.parseInt(e.getText().toString().trim()); } catch (Exception ex) { return def; }
    }

    /** Copy of the profile with the values typed in the form. */
    private Profile fromForm() {
        Profile x = Profile.newOfType(p.type);
        x.id = p.id;
        x.name = name.getText().toString().trim();
        x.lan = lan.getText().toString().trim();
        x.remote = remote.getText().toString().trim();
        x.httpPort = num(httpPort, tvh ? 9981 : 80);
        x.streamPort = num(streamPort, 8001);
        x.user = user.getText().toString().trim();
        x.pass = pass.getText().toString();
        if (tvh) {
            String sp = selectedTvhProfile();
            x.streamProfile = sp == null ? "pass" : sp;
            x.zap = false;
            x.transcode = !"pass".equals(x.streamProfile);
        } else {
            x.zap = zap.isChecked();
            x.transcode = modeTrans.isChecked();
        }
        x.prefAudio = p.prefAudio;
        x.prefText = p.prefText;
        x.prefTextRole = p.prefTextRole;
        // Groups chosen before keep their order (first = first tab); newly ticked ones go after them.
        List<String[]> ticked = new ArrayList<>();
        for (int i = 0; i < groupChecks.size(); i++) if (groupChecks.get(i).isChecked()) ticked.add(groupData.get(i));
        for (String[] old : p.bouquets) {
            for (int i = 0; i < ticked.size(); i++) if (ticked.get(i)[0].equals(old[0])) { x.bouquets.add(ticked.remove(i)); break; }
        }
        x.bouquets.addAll(ticked);
        return x;
    }

    private void scan() {
        found.removeAllViews();
        status(tvh ? "Szukam TVHeadend w sieci lokalnej…" : "Szukam dekoderów w sieci lokalnej…", 0xFFA1A1A8);
        final int port = num(httpPort, tvh ? 9981 : 80);
        final Net.Auth auth = new Net.Auth(user.getText().toString().trim(), pass.getText().toString());
        io.execute(() -> {
            List<String[]> res = Discovery.scan(tvh, port, auth);
            h.post(() -> {
                if (res.isEmpty()) {
                    status("Nic nie znaleziono. Wpisz adres ręcznie.", 0xFFFF6B6B);
                    return;
                }
                status("Znaleziono: " + res.size() + ". Wybierz serwer.", 0xFF3DDC84);
                for (String[] r : res) {
                    Button b = Ui.button(this, r[0] + "   " + r[1]);
                    b.setOnClickListener(v -> {
                        lan.setText(r[0]);
                        found.removeAllViews();
                        status("Adres ustawiony: " + r[0], 0xFF3DDC84);
                        (user.getText().length() == 0 ? user : pass).requestFocus();
                    });
                    addSpaced(found, b);
                }
                found.getChildAt(0).requestFocus();
            });
        });
    }

    private void loadGroups() {
        Profile x = fromForm();
        if (x.lan.isEmpty() && x.remote.isEmpty()) { status("Najpierw wpisz adres serwera.", 0xFFFF6B6B); return; }
        status(tvh ? "Pobieram tagi i profile streamu…" : "Pobieram bukiety…", 0xFFA1A1A8);
        io.execute(() -> {
            try {
                Source src = Source.of(x);
                List<String[]> list = src.groups();
                List<String> modes = tvh ? ((TvhSource) src).streamProfiles() : null;
                h.post(() -> {
                    List<String> selected = new ArrayList<>();
                    for (String[] s : x.bouquets) selected.add(s[0]);
                    groupBox.removeAllViews();
                    groupChecks.clear(); selectAll.update();
                    groupData.clear();
                    for (String[] g : list) addGroup(g, selected.contains(g[0]));
                    if (modes != null) setTvhModes(modes);
                    if (list.isEmpty()) status(tvh ? "Serwer nie ma włączonych tagów z kanałami." : "Dekoder nie ma bukietów.", 0xFFFF6B6B);
                    else status(tvh ? "Zaznacz tagi, których kanały chcesz mieć w tym profilu." : "Zaznacz bukiety, które chcesz mieć w tym profilu.", 0xFF3DDC84);
                    if (!groupChecks.isEmpty()) groupChecks.get(0).requestFocus();
                });
            } catch (Exception e) {
                h.post(() -> status("Nie udało się pobrać listy: " + e.getMessage(), 0xFFFF6B6B));
            }
        });
    }

    private void testAndSave() {
        Profile x = fromForm();
        if (x.name.isEmpty()) { status("Wpisz nazwę profilu.", 0xFFFF6B6B); return; }
        if (x.lan.isEmpty() && x.remote.isEmpty()) { status("Wpisz adres serwera.", 0xFFFF6B6B); return; }
        if (x.bouquets.isEmpty()) { status(tvh ? "Pobierz listę i zaznacz co najmniej jeden tag." : "Pobierz listę i zaznacz co najmniej jeden bukiet.", 0xFFFF6B6B); return; }
        status("Testuję połączenie i stream…", 0xFFA1A1A8);
        io.execute(() -> {
            try {
                Source c = Source.of(x);
                String model = c.about();
                List<Channel> ch = c.channels();
                if (ch.isEmpty()) throw new Exception("Wybrane " + (tvh ? "tagi nie mają" : "bukiety nie mają") + " kanałów");
                try {
                    c.testStream(ch.get(0));
                } catch (Source.NoTunerException e) {
                    if (tvh || x.zap) throw e;
                    noTuner(x, (E2Source) c, ch.get(0), model, ch.size());
                    return;
                }
                boolean plain = x.transcode && c instanceof E2Source && ((E2Source) c).noTranscoding;
                h.post(() -> {
                    ProfileStore.put(this, x);
                    if (plain) {   // the box gave the normal link: it works, but without transcoding
                        status("⚠ Zapisano (" + model + ", " + ch.size() + " kanałów), ale dekoder nie ma transkodowania"
                                + " (albo jest wyłączone w OpenWebif → Transcoding) – gram zwykły stream.", 0xFFFFC857);
                        return;
                    }
                    status("✓ Działa: " + model + ", " + ch.size() + " kanałów, stream OK. Zapisano.", 0xFF3DDC84);
                    h.postDelayed(this::finish, 1500);
                });
            } catch (Exception e) {
                h.post(() -> status("✗ Test nieudany: " + e.getMessage() + ". Nic nie zapisano.", 0xFFFF6B6B));
            }
        });
    }
}
