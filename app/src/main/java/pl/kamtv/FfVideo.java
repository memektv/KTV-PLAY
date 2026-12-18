package pl.kamtv;

import android.content.Context;
import android.os.Build;
import android.content.SharedPreferences;
import android.util.Log;
import android.view.Surface;

import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.container.NalUnitUtil;
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo;
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * My own FFmpeg video decoder (H.264, HEVC, MPEG-2) and the rule for when I use it instead of the box's
 * hardware decoder. Automatic (default): hardware first; software for formats the device has no hardware
 * decoder for, for H.264/MPEG-2 on MediaTek and Realtek, and on any box where the picture once failed to start.
 * Settings can force hardware or software.
 */
final class FfVideo {
    private static final String TAG = "KamVideo";

    /** Never: the hardware decoder is used for everything. */
    static final int SW_AUTO = 0;
    /** Software for interlaced video (set after interlaced video failed in hardware). */
    static final int SW_INTERLACED = 1;
    /** Software for all video (set after progressive video failed in hardware). */
    static final int SW_ALL = 2;

    private static final boolean LOADED;
    static {
        boolean ok;
        try {
            System.loadLibrary("kamvideo");
            ok = true;
        } catch (Throwable t) {
            Log.e(TAG, "native library missing", t);
            ok = false;
        }
        LOADED = ok;
    }

    /** User choice in Settings. AUTO = I decide (default). */
    static final int MODE_AUTO = 0, MODE_HW = 1, MODE_SW = 2;
    static final String[] MODE_NAMES = {"Automatyczne", "Sprzętowe", "Programowe"};

    private static volatile int policy = SW_AUTO;
    private static volatile int mode = MODE_AUTO;
    /** "Sprzętowe": a failed picture switches to software only until the app is closed (nothing is remembered). */
    private static volatile int sessionPolicy = SW_AUTO;
    private static final Map<String, Boolean> HW_UNRELIABLE = new HashMap<>();
    private static final Map<String, Boolean> NO_HW = new HashMap<>();

    private FfVideo() { }

    static boolean available() { return LOADED; }

    /**
     * Android 9 and older: there my software decoder cannot hand pictures over with their display time
     * (no smooth motion, measured on a Mi Box), so "Automatyczne" uses the device decoder and, after a
     * failed picture, software only until the app is closed (nothing is remembered).
     */
    static final boolean OLD_ANDROID = Build.VERSION.SDK_INT < 29;

    /** Whether a switch to software lasts only until the app is closed. */
    private static boolean sessionOnly() { return mode == MODE_HW || (mode == MODE_AUTO && OLD_ANDROID); }

    static void load(Context c) {
        // I drop a choice remembered by older versions: it means nothing on old Android any more.
        if (OLD_ANDROID) prefs(c).edit().remove("sw").apply();
        policy = prefs(c).getInt("sw", SW_AUTO);
        mode = prefs(c).getInt("mode", MODE_AUTO);
        if (BuildConfig.DEBUG) {
            fakeRealtek = prefs(c).getBoolean("fake_realtek", false);
            simStall = prefs(c).getInt("sim_stall", 0);
        }
        if (newRules()) {
            // A choice remembered the old way (one level for all video) becomes a choice per codec;
            // HEVC is never moved to software by a stall, so it goes back to hardware.
            SharedPreferences.Editor e = prefs(c).edit();
            if (policy != SW_AUTO) {
                if (prefs(c).getInt("sw" + H264, SW_AUTO) == SW_AUTO) e.putInt("sw" + H264, policy);
                if (prefs(c).getInt("sw" + MPEG2, SW_AUTO) == SW_AUTO) e.putInt("sw" + MPEG2, policy);
                e.remove("sw");
                policy = SW_AUTO;
            }
            e.apply();
            for (int i = 0; i < 3; i++) {
                level[i] = OLD_ANDROID ? SW_AUTO : prefs(c).getInt("sw" + i, SW_AUTO);
            }
        }
    }

    // ---------------------------------------------------------------- per-codec rules

    static final int H264 = 0, HEVC = 1, MPEG2 = 2;
    /** Software level per codec (SW_AUTO / SW_INTERLACED / SW_ALL), remembered like the old policy. */
    private static final int[] level = new int[3];
    /** The same until the app is closed ("Sprzętowe", Android 9 and older). */
    private static final int[] sessionLevel = new int[3];
    /** This session: my software decoder could not keep the picture going for this codec. */
    private static final boolean[] swFailed = new boolean[3];
    /** This session: the hardware decoder threw an error (not just a stall) for this codec. */
    private static final boolean[] hwError = new boolean[3];

    /** Test builds only: behave as if this were a Realtek box. */
    static volatile boolean fakeRealtek;
    /** Test builds only: 0 off, 1 the hardware decoder "stalls", 2 every decoder "stalls". */
    static volatile int simStall;
    static final String[] SIM_NAMES = {"wyłączone", "sprzętowy", "każdy dekoder"};

    private static Boolean realtek;

    /**
     * Realtek boxes (e.g. Strong Leap S3 Pro, RTD1325): their hardware H.264 stutters with live satellite TV
     * after a few seconds, HEVC plays well, and my software decoder plays H.264 smoothly but is too slow for HEVC.
     */
    static synchronized boolean realtek() {
        if (fakeRealtek) return true;
        if (realtek == null) {
            boolean b = Build.VERSION.SDK_INT >= 31 && "realtek".equalsIgnoreCase(Build.SOC_MANUFACTURER);
            String hw = Build.HARDWARE == null ? "" : Build.HARDWARE.toLowerCase(Locale.ROOT);
            b |= hw.contains("realtek") || hw.startsWith("rtd");
            try {
                for (MediaCodecInfo i : MediaCodecUtil.getDecoderInfos(MimeTypes.VIDEO_H264, false, false)) {
                    if (i.softwareOnly) continue;
                    String n = i.name.toLowerCase(Locale.ROOT);
                    b |= n.contains("realtek") || n.contains(".rtk.") || n.startsWith("omx.rtk");
                    break;
                }
            } catch (Exception ignored) { }
            realtek = b;
            Log.i(TAG, "realtek box: " + b);
        }
        return realtek;
    }

    /**
     * Whether the per-codec rules are used on this device: on every device since 0.6.13-test2 (first only on
     * Realtek). They change only what happens after the picture stalled or a decoder failed.
     */
    static boolean newRules() { return true; }

    /** Test builds: the watchdog treats the picture of this decoder as standing still. */
    static boolean simulatedStall(String decoderName) {
        if (!BuildConfig.DEBUG || simStall == 0 || decoderName == null) return false;
        return simStall == 2 || !isSoftware(decoderName);
    }

    static void setTestFlags(Context c, boolean fake, int sim) {
        fakeRealtek = fake;
        simStall = sim;
        synchronized (FfVideo.class) { realtek = null; HW_UNRELIABLE.clear(); }
        prefs(c).edit().putBoolean("fake_realtek", fake).putInt("sim_stall", sim).apply();
        load(c);
    }

    private static int lvl(int i) { return sessionOnly() ? sessionLevel[i] : level[i]; }

    /**
     * A stall or error of this format's decoder: can switching this codec to my software decoder help?
     * After a mere stall HEVC never goes to software (too heavy for a TV box), and a codec my decoder
     * already failed on this session does not go there again.
     */
    static boolean canEscalate(Format f, boolean stall) {
        if (!newRules()) return canEscalate();
        int i = codecIndex(f == null ? null : f.sampleMimeType);
        if (!LOADED || mode == MODE_SW || i < 0 || swFailed[i]) return false;
        if (stall && i == HEVC) return false;
        return lvl(i) != SW_ALL;
    }

    /**
     * My software decoder stalled too. I give the hardware decoder back this codec (until the app is closed)
     * and tell whether that is worth a try: not if the hardware decoder itself threw an error.
     */
    static boolean softwareFailed(Context c, Format f) {
        int i = codecIndex(f == null ? null : f.sampleMimeType);
        if (i < 0 || mode == MODE_SW || swFailed[i]) return false;
        swFailed[i] = true;
        sessionLevel[i] = SW_AUTO;
        if (level[i] != SW_AUTO) {
            level[i] = SW_AUTO;
            prefs(c).edit().remove("sw" + i).apply();
        }
        Log.w(TAG, "software decoder failed too, hardware again for codec " + i);
        return !hwError[i];
    }

    static int policy() { return policy; }

    static int mode(Context c) { return prefs(c).getInt("mode", MODE_AUTO); }

    static void setMode(Context c, int m) {
        mode = m;
        sessionPolicy = SW_AUTO;
        java.util.Arrays.fill(sessionLevel, SW_AUTO);
        java.util.Arrays.fill(swFailed, false);
        java.util.Arrays.fill(hwError, false);
        prefs(c).edit().putInt("mode", m).apply();
    }

    /** Whether the app has remembered to use software after a failed picture ("Zapomnij wybór" clears it). */
    static boolean remembered(Context c) {
        SharedPreferences p = prefs(c);
        return p.getInt("sw", SW_AUTO) != SW_AUTO || p.getInt("sw" + H264, SW_AUTO) != SW_AUTO
                || p.getInt("sw" + HEVC, SW_AUTO) != SW_AUTO || p.getInt("sw" + MPEG2, SW_AUTO) != SW_AUTO;
    }

    static void forget(Context c) {
        policy = SW_AUTO;
        sessionPolicy = SW_AUTO;
        java.util.Arrays.fill(level, SW_AUTO);
        java.util.Arrays.fill(sessionLevel, SW_AUTO);
        java.util.Arrays.fill(swFailed, false);
        java.util.Arrays.fill(hwError, false);
        prefs(c).edit().remove("sw").remove("sw" + H264).remove("sw" + HEVC).remove("sw" + MPEG2).apply();
    }

    /** Whether a failed picture can still be helped by switching (more) video to software. */
    static boolean canEscalate() {
        if (!LOADED || mode == MODE_SW) return false;
        return (sessionOnly() ? sessionPolicy : policy) != SW_ALL;
    }

    /** Called when the picture did not start: from now on this device decodes such video in software. */
    static void escalate(Context c, Format f, boolean stall) {
        if (newRules()) {
            int i = codecIndex(f == null ? null : f.sampleMimeType);
            if (i < 0) return;
            if (!stall) hwError[i] = true;
            int l = isInterlaced(f) && lvl(i) < SW_INTERLACED ? SW_INTERLACED : SW_ALL;
            if (sessionOnly()) {
                sessionLevel[i] = l;
                Log.w(TAG, "software video for codec " + i + " until the app is closed, level " + l);
            } else {
                level[i] = l;
                prefs(c).edit().putInt("sw" + i, l).apply();
                Log.w(TAG, "software video for codec " + i + " from now on, level " + l);
            }
            return;
        }
        if (sessionOnly()) {
            sessionPolicy = f != null && isInterlaced(f) && sessionPolicy < SW_INTERLACED ? SW_INTERLACED : SW_ALL;
            Log.w(TAG, "software video until the app is closed, level " + sessionPolicy);
            return;
        }
        int p = f != null && isInterlaced(f) && policy < SW_INTERLACED ? SW_INTERLACED : SW_ALL;
        policy = p;
        prefs(c).edit().putInt("sw", p).apply();
        Log.w(TAG, "software video from now on, level " + p);
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("kamvideo", Context.MODE_PRIVATE);
    }

    /** Codec index for the native side, or -1. */
    static int codecIndex(@androidx.annotation.Nullable String mime) {
        if (mime == null) return -1;
        if (MimeTypes.VIDEO_H264.equals(mime)) return 0;
        if (MimeTypes.VIDEO_H265.equals(mime)) return 1;
        if (MimeTypes.VIDEO_MPEG2.equals(mime)) return 2;
        return -1;
    }

    /** Whether this format should go to the software decoder on this device. */
    static boolean wants(Format f) {
        if (!LOADED || codecIndex(f.sampleMimeType) < 0) return false;
        if (mode == MODE_SW) return true;
        // The device has no hardware decoder for this format at all (e.g. MPEG-2 on many phones).
        if (noHardware(f.sampleMimeType)) return true;
        if (newRules()) {
            int i = codecIndex(f.sampleMimeType);
            if (swFailed[i]) return false;
            int l = lvl(i);
            if (l == SW_ALL || (l == SW_INTERLACED && isInterlaced(f))) return true;
            return !sessionOnly() && i != HEVC && hwUnreliable(f.sampleMimeType);
        }
        if (sessionOnly()) return sessionPolicy == SW_ALL || (sessionPolicy == SW_INTERLACED && isInterlaced(f));
        if (policy == SW_ALL) return true;
        // MediaTek (and Realtek) TV decoders are unreliable for broadcast H.264 / MPEG-2: no picture for interlaced video and,
        // now and then, a frozen first frame or a decoder error for progressive 720p (Google TV Streamer).
        // Software handles these sizes easily; HEVC (4K) stays in hardware.
        if (!MimeTypes.VIDEO_H265.equals(f.sampleMimeType) && hwUnreliable(f.sampleMimeType)) return true;
        return policy == SW_INTERLACED && isInterlaced(f);
    }

    static boolean isSoftware(String decoderName) { return decoderName != null && decoderName.startsWith("ffmpeg-kam"); }

    private static synchronized boolean hwUnreliable(String mime) {
        Boolean b = HW_UNRELIABLE.get(mime);
        if (b == null) {
            b = false;
            try {
                List<MediaCodecInfo> l = MediaCodecUtil.getDecoderInfos(mime, false, false);
                if (!l.isEmpty()) {
                    String n = l.get(0).name.toLowerCase(Locale.ROOT);
                    b = n.startsWith("c2.mtk.") || n.startsWith("omx.mtk.");
                }
            } catch (Exception ignored) { }
            b |= realtek();
            HW_UNRELIABLE.put(mime, b);
        }
        return b;
    }

    private static synchronized boolean noHardware(String mime) {
        Boolean b = NO_HW.get(mime);
        if (b == null) {
            b = true;
            try {
                for (MediaCodecInfo i : MediaCodecUtil.getDecoderInfos(mime, false, false)) {
                    if (!i.softwareOnly) { b = false; break; }
                }
            } catch (Exception ignored) { b = false; }
            NO_HW.put(mime, b);
        }
        return b;
    }

    static boolean isInterlaced(Format f) {
        try {
            if (MimeTypes.VIDEO_H264.equals(f.sampleMimeType)) {
                for (byte[] d : f.initializationData) {
                    for (int i = 0; i + 3 < d.length; i++) {
                        if (d[i] == 0 && d[i + 1] == 0 && d[i + 2] == 1 && (d[i + 3] & 0x1f) == 7) {
                            return !NalUnitUtil.parseSpsNalUnit(d, i + 3, d.length).frameMbsOnlyFlag;
                        }
                    }
                }
            } else if (MimeTypes.VIDEO_MPEG2.equals(f.sampleMimeType)) {
                for (byte[] d : f.initializationData) {
                    for (int i = 0; i + 5 < d.length; i++) {
                        // sequence_extension: id 1, then progressive_sequence after profile_and_level
                        if (d[i] == 0 && d[i + 1] == 0 && d[i + 2] == 1 && (d[i + 3] & 0xff) == 0xb5
                                && ((d[i + 4] >> 4) & 0xf) == 1) {
                            return ((d[i + 5] >> 3) & 1) == 0;
                        }
                    }
                }
            }
        } catch (RuntimeException ignored) { }
        return false;
    }

    static native long nInit(int codec, byte[] extradata, int threads);
    static native int nSend(long ctx, ByteBuffer data, int size, long timeUs);
    static native int nReceive(long ctx, long[] info);
    static native int nCopy(long ctx, ByteBuffer out, int strideY, int strideUV, int fields);
    static native int nToPlanes(ByteBuffer data, int pic, int w, int h, int strideY, int strideUV,
                                ByteBuffer y, int yStride, ByteBuffer u, ByteBuffer v, int uvStride, int uvPixelStride);
    static native int nGeometry(Surface surface, int w, int h);
    static native void nDrop(long ctx);
    static native void nFlush(long ctx);
    static native int nRender(long ctx, Surface surface, ByteBuffer data, int w, int h, int strideY, int strideUV);
    static native void nRelease(long ctx);
}
