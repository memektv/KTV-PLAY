package pl.kamtv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Small, cached channel logos: decoded at display size, kept on disk and in memory. */
public class PiconLoader {
    private final LruCache<String, Bitmap> mem = new LruCache<String, Bitmap>(6 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private final ExecutorService ex = Executors.newFixedThreadPool(3);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final File dir;

    /** Raised by "refresh": every loader forgets the logos it holds in memory. */
    private static volatile int generation;
    private int seenGeneration;

    /** Deletes all stored logos, so they are downloaded again (new picons on the box). */
    static void clearAll(Context c) {
        File[] fs = new File(c.getCacheDir(), "picons").listFiles();
        if (fs != null) for (File f : fs) f.delete();
        generation++;
    }

    private void checkGeneration() {
        if (seenGeneration != generation) { seenGeneration = generation; mem.evictAll(); }
    }

    public PiconLoader(Context c) {
        dir = new File(c.getCacheDir(), "picons");
        dir.mkdirs();
    }

    public void load(ImageView iv, String url, Net.Auth auth, int targetH) { load(iv, url, auth, targetH, null); }

    /** As above; shown (main thread) tells whether a picon is on screen (false: none or it failed to load). */
    public void load(ImageView iv, String url, Net.Auth auth, int targetH, @androidx.annotation.Nullable java.util.function.Consumer<Boolean> shown) {
        if (url == null) {
            iv.setTag(null);
            iv.setImageDrawable(null);
            if (shown != null) shown.accept(false);
            return;
        }
        checkGeneration();
        final String key = url + "@" + targetH;
        iv.setTag(key);
        Bitmap b = mem.get(key);
        if (b != null) {
            iv.setImageBitmap(b);
            if (shown != null) shown.accept(true);
            return;
        }
        iv.setImageDrawable(null);
        if (shown != null) shown.accept(false);
        ex.execute(() -> {
            Bitmap bmp = decode(url, auth, targetH);
            if (bmp == null) return;
            mem.put(key, bmp);
            main.post(() -> {
                if (!key.equals(iv.getTag())) return;
                iv.setImageBitmap(bmp);
                if (shown != null) shown.accept(true);
            });
        });
    }

    private final java.util.Set<String> pending = new java.util.HashSet<>();

    /** Cached bitmap or null; when missing it is loaded in the background and onReady runs on the main thread. */
    public Bitmap get(String url, Net.Auth auth, int targetH, Runnable onReady) {
        if (url == null) return null;
        checkGeneration();
        final String key = url + "@" + targetH;
        Bitmap b = mem.get(key);
        if (b != null || !pending.add(key)) return b;
        ex.execute(() -> {
            Bitmap bmp = decode(url, auth, targetH);
            main.post(() -> {
                if (bmp != null) mem.put(key, bmp);
                else main.postDelayed(() -> pending.remove(key), 60_000); // retry later, not on every frame
                if (bmp != null) { pending.remove(key); onReady.run(); }
            });
        });
        return null;
    }

    /** The whole file at once. java.nio.file.Files exists only since Android 8 and closed the app on Android 7. */
    private static byte[] read(File f) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            byte[] b = new byte[(int) r.length()];
            r.readFully(b);
            return b;
        }
    }

    private Bitmap decode(String url, Net.Auth auth, int targetH) {
        try {
            File f = new File(dir, Integer.toHexString(url.hashCode()) + ".png");
            byte[] data;
            if (f.exists() && System.currentTimeMillis() - f.lastModified() < 7L * 24 * 3600 * 1000) {
                data = read(f);
            } else {
                data = Net.bytes(url, auth, 8000);
                try (FileOutputStream o = new FileOutputStream(f)) { o.write(data); }
            }
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, o);
            int s = 1;
            while (o.outHeight / (s * 2) >= targetH) s *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = s;
            return BitmapFactory.decodeByteArray(data, 0, data.length, o);
        } catch (Exception e) {
            return null;
        }
    }
}
