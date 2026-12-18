package pl.kamtv;

import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Test event log (debug builds only): what the user did, which channel was tuned, how the server answered,
 * player states, errors with their causes, decoder and display changes. Kept in the app's own storage
 * (files/kamlog.txt, about 2 MB, then rotated to kamlog.1.txt) and read with `adb shell run-as pl.kamtv`.
 * Never contains passwords, tickets or URL parameters.
 */
final class KamLog {
    private static final long MAX = 2_000_000;
    private static final ExecutorService W = Executors.newSingleThreadExecutor();
    private static final SimpleDateFormat F = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT);
    private static volatile File file;
    private static volatile boolean on;

    private KamLog() {}

    static boolean available() { return BuildConfig.DEBUG; }

    static boolean enabled(Context c) { return available() && ProfileStore.prefs(c).getBoolean("kamlog", true); }

    static void setEnabled(Context c, boolean v) {
        ProfileStore.prefs(c).edit().putBoolean("kamlog", v).apply();
        on = enabled(c);
    }

    static void init(Context c) {
        file = new File(c.getFilesDir(), "kamlog.txt");
        boolean was = on;
        on = enabled(c);
        if (on && !was) i("app", "KamTV " + BuildConfig.VERSION_NAME + " on " + Build.MANUFACTURER + " " + Build.MODEL
                + " (Android " + Build.VERSION.RELEASE + ")");
    }

    static void clear(Context c) {
        W.execute(() -> {
            new File(c.getFilesDir(), "kamlog.txt").delete();
            new File(c.getFilesDir(), "kamlog.1.txt").delete();
        });
    }

    static void i(String tag, String msg) {
        if (!on || file == null) return;
        final String line = F.format(new Date()) + "  [" + tag + "] " + msg + "\n";
        W.execute(() -> {
            try {
                File f = file;
                if (f.length() > MAX) {
                    File old = new File(f.getParentFile(), "kamlog.1.txt");
                    old.delete();
                    f.renameTo(old);
                }
                try (FileOutputStream o = new FileOutputStream(f, true)) {
                    o.write(line.getBytes(StandardCharsets.UTF_8));
                }
            } catch (Exception e) {
                Log.w("KamLog", "write failed", e);
            }
        });
    }

    /** An error with its whole cause chain (class, message, HTTP code). */
    static void e(String tag, String what, Throwable t) {
        if (!on) return;
        StringBuilder b = new StringBuilder(what);
        int depth = 0;
        for (Throwable x = t; x != null && depth < 8; x = x.getCause(), depth++) {
            b.append("\n      ").append(depth == 0 ? "error: " : "cause: ").append(x.getClass().getName());
            if (x.getMessage() != null) b.append(": ").append(safeText(x.getMessage()));
            if (x instanceof androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
                androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException r =
                        (androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) x;
                b.append(" [HTTP ").append(r.responseCode).append(" ").append(r.responseMessage).append("]");
            }
            if (x instanceof androidx.media3.datasource.HttpDataSource.HttpDataSourceException) {
                androidx.media3.datasource.HttpDataSource.HttpDataSourceException h =
                        (androidx.media3.datasource.HttpDataSource.HttpDataSourceException) x;
                b.append(" [type ").append(h.type).append(", ").append(safeUrl(String.valueOf(h.dataSpec.uri))).append("]");
            }
            if (depth == 0 && x.getStackTrace().length > 0) b.append(" @ ").append(x.getStackTrace()[0]);
        }
        i(tag, b.toString());
    }

    /** Address without user info, query (TVHeadend tickets) and Xtream credentials. */
    static String safeUrl(String u) {
        if (u == null) return "null";
        try {
            Uri x = Uri.parse(u);
            String path = x.getPath() == null ? "" : x.getPath();
            if (path.startsWith("/live/") || path.startsWith("/movie/") || path.startsWith("/series/")) {
                path = path.substring(0, path.indexOf('/', 1)) + "/***/***/" + x.getLastPathSegment();
            }
            return x.getScheme() + "://" + x.getHost() + (x.getPort() > 0 ? ":" + x.getPort() : "") + path
                    + (x.getQuery() != null ? "?…" : "");
        } catch (Exception e) {
            return "(adres)";
        }
    }

    /** Messages may contain an address: those are cleaned too. */
    static String safeText(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(https?|rtsp)://\\S+").matcher(s);
        StringBuffer b = new StringBuffer();
        while (m.find()) m.appendReplacement(b, java.util.regex.Matcher.quoteReplacement(safeUrl(m.group())));
        m.appendTail(b);
        return b.toString();
    }
}
