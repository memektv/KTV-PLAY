package pl.kamtv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Updates from the project's GitHub releases. At start I ask GitHub (in the background) for the newest
 * release; when it is newer than what is installed, the start menu offers "Zainstaluj / Anuluj".
 * Every release APK is the whole app, so it installs over any older version (skipped ones too) and the
 * settings stay. Android itself checks that the file is signed with the same key as the installed app.
 *
 * Only an ordinary request to api.github.com goes out: no addresses, passwords or anything about the user.
 * Release builds see only normal releases; my test builds also see pre-releases.
 */
final class Updater {
    static final String REPO = "memektv/KTV-PLAY";
    static final String PAGE = "github.com/" + REPO;

    private static final ExecutorService io = Executors.newSingleThreadExecutor();
    private static final Handler main = new Handler(Looper.getMainLooper());

    /** A release newer than this app. */
    static final class Release {
        String version, notes, apkUrl;
        long size;
    }

    interface Result { void done(Release newer, String error); }

    private Updater() { }

    /** Asks GitHub in the background; the answer comes on the main thread (newer == null: nothing newer). */
    static void check(Result r) {
        io.execute(() -> {
            Release best = null;
            String err = null;
            try {
                String json = get("https://api.github.com/repos/" + REPO + "/releases?per_page=15");
                JSONArray a = new JSONArray(json);
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.getJSONObject(i);
                    if (o.optBoolean("draft")) continue;
                    if (o.optBoolean("prerelease") && !BuildConfig.DEBUG) continue;
                    String v = o.optString("tag_name").replaceFirst("^[vV]", "").trim();
                    String apk = null;
                    long size = 0;
                    JSONArray as = o.optJSONArray("assets");
                    for (int j = 0; as != null && j < as.length(); j++) {
                        JSONObject f = as.getJSONObject(j);
                        if (f.optString("name").toLowerCase().endsWith(".apk")) {
                            apk = f.optString("browser_download_url");
                            size = f.optLong("size");
                            break;
                        }
                    }
                    if (v.isEmpty() || apk == null || apk.isEmpty()) continue;
                    if (!newer(v, BuildConfig.VERSION_NAME)) continue;
                    if (best != null && !newer(v, best.version)) continue;
                    best = new Release();
                    best.version = v;
                    best.notes = o.optString("body").trim();
                    best.apkUrl = apk;
                    best.size = size;
                }
            } catch (Exception e) {
                err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                KamLog.i("update", "check failed: " + err);
            }
            final Release b = best;
            final String er = err;
            main.post(() -> r.done(b, er));
        });
    }

    /**
     * true when version a is newer than b. Numbers are compared part by part (0.10 > 0.9); with equal
     * numbers a version without a suffix is newer than a test one (0.7.0 > 0.7.0-test2).
     */
    static boolean newer(String a, String b) {
        List<Integer> x = nums(a), y = nums(b);
        for (int i = 0; i < Math.max(x.size(), y.size()); i++) {
            int p = i < x.size() ? x.get(i) : 0, q = i < y.size() ? y.get(i) : 0;
            if (p != q) return p > q;
        }
        boolean ta = a.contains("-"), tb = b.contains("-");
        if (ta != tb) return tb;          // the one without "-test…" wins
        if (ta) return suffixNum(a) > suffixNum(b);
        return false;
    }

    private static List<Integer> nums(String v) {
        List<Integer> r = new ArrayList<>();
        String base = v.split("-", 2)[0];
        for (String p : base.split("\\.")) {
            try { r.add(Integer.parseInt(p.replaceAll("\\D", ""))); } catch (NumberFormatException e) { r.add(0); }
        }
        return r;
    }

    private static int suffixNum(String v) {
        String s = v.contains("-") ? v.substring(v.indexOf('-') + 1).replaceAll("\\D", "") : "";
        try { return s.isEmpty() ? 0 : Integer.parseInt(s); } catch (NumberFormatException e) { return 0; }
    }

    /** "Dostępna nowa wersja" with Zainstaluj / Anuluj. */
    static void offer(Activity a, Release r) {
        if (a.isFinishing()) return;
        String notes = r.notes.isEmpty() ? "" : "\n\n" + (r.notes.length() > 1500 ? r.notes.substring(0, 1500) + "…" : r.notes);
        new AlertDialog.Builder(a)
                .setTitle("Dostępna nowa wersja " + r.version)
                .setMessage("Masz wersję " + BuildConfig.VERSION_NAME + ". Ustawienia zostaną." + notes)
                .setPositiveButton("Zainstaluj", (d, w) -> download(a, r))
                .setNegativeButton("Anuluj", null)
                .show();
    }

    /** Downloads the APK (with progress) and hands it to Android's installer. */
    static void download(Activity a, Release r) {
        final boolean[] cancelled = {false};
        AlertDialog dlg = new AlertDialog.Builder(a)
                .setTitle("Pobieranie wersji " + r.version)
                .setMessage("Łączenie…")
                .setNegativeButton("Anuluj", (d, w) -> cancelled[0] = true)
                .setCancelable(false)
                .show();
        io.execute(() -> {
            File dir = new File(a.getCacheDir(), "update");
            File apk = new File(dir, "KTV-PLAY.apk");
            String err = null;
            try {
                if (!dir.isDirectory() && !dir.mkdirs()) throw new Exception("brak miejsca na pobranie");
                HttpURLConnection c = (HttpURLConnection) new URL(r.apkUrl).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(20000);
                c.setInstanceFollowRedirects(true);
                c.setRequestProperty("User-Agent", "KTV-PLAY");
                if (c.getResponseCode() / 100 != 2) throw new Exception("serwer odpowiedział " + c.getResponseCode());
                long total = c.getContentLengthLong() > 0 ? c.getContentLengthLong() : r.size;
                long got = 0, shown = -1;
                try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(apk)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (cancelled[0]) throw new Exception("anulowano");
                        out.write(buf, 0, n);
                        got += n;
                        long pct = total > 0 ? got * 100 / total : -1;
                        if (pct != shown) {
                            shown = pct;
                            final String t = pct >= 0 ? pct + "%  (" + got / 1048576 + " z " + total / 1048576 + " MB)" : got / 1048576 + " MB";
                            main.post(() -> dlg.setMessage(t));
                        }
                    }
                } finally {
                    c.disconnect();
                }
                // Only our own app, and the version promised: anything else is not installed.
                PackageInfo pi = a.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
                if (pi == null || !a.getPackageName().equals(pi.packageName)) throw new Exception("pobrany plik nie jest aplikacją KTV PLAY");
                if (pi.versionName != null && !pi.versionName.equals(r.version)) throw new Exception("pobrany plik ma inną wersję (" + pi.versionName + ")");
            } catch (Exception e) {
                err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                KamLog.i("update", "download failed: " + err);
                //noinspection ResultOfMethodCallIgnored
                apk.delete();
            }
            final String er = err;
            main.post(() -> {
                try { dlg.dismiss(); } catch (Exception ignored) { }
                if (cancelled[0] || a.isFinishing()) return;
                if (er != null) {
                    new AlertDialog.Builder(a).setTitle("Nie udało się pobrać aktualizacji")
                            .setMessage(er + "\n\nSpróbuj później albo pobierz plik ze strony " + PAGE + ".")
                            .setPositiveButton("OK", null).show();
                    return;
                }
                install(a, apk);
            });
        });
    }

    /**
     * Android's own installer takes over. The first time, Android asks to allow installing from KTV PLAY
     * (it opens that setting itself and continues after it).
     */
    private static void install(Context a, File apk) {
        Uri uri = androidx.core.content.FileProvider.getUriForFile(a, a.getPackageName() + ".update", apk);
        Intent i = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            a.startActivity(i);
        } catch (Exception e) {
            KamLog.i("update", "installer not started: " + e);
            new AlertDialog.Builder(a).setTitle("Nie można otworzyć instalatora")
                    .setMessage("Pobierz plik ze strony " + PAGE + " i zainstaluj go ręcznie.")
                    .setPositiveButton("OK", null).show();
        }
    }

    /** Leftover download from an earlier update: not needed once the new version runs. */
    static void cleanup(Context c) {
        File apk = new File(new File(c.getCacheDir(), "update"), "KTV-PLAY.apk");
        //noinspection ResultOfMethodCallIgnored
        apk.delete();
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(10000);
        c.setRequestProperty("User-Agent", "KTV-PLAY");
        c.setRequestProperty("Accept", "application/vnd.github+json");
        try {
            if (c.getResponseCode() != 200) throw new Exception("GitHub odpowiedział " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) {
                java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[16 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
                return b.toString("UTF-8");
            }
        } finally {
            c.disconnect();
        }
    }
}
