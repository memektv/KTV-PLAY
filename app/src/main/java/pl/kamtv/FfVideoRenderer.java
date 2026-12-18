package pl.kamtv;

import android.content.Context;
import android.graphics.ImageFormat;
import android.hardware.display.DisplayManager;
import android.media.Image;
import android.media.ImageWriter;
import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;
import android.view.Surface;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.decoder.CryptoConfig;
import androidx.media3.decoder.DecoderException;
import androidx.media3.decoder.DecoderInputBuffer;
import androidx.media3.decoder.SimpleDecoder;
import androidx.media3.decoder.VideoDecoderOutputBuffer;
import androidx.media3.exoplayer.DecoderReuseEvaluation;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.RendererCapabilities;
import androidx.media3.exoplayer.video.DecoderVideoRenderer;
import androidx.media3.exoplayer.video.VideoFrameReleaseHelper;
import androidx.media3.exoplayer.video.VideoRendererEventListener;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;

/**
 * Video renderer on top of {@link FfVideo}; it only takes formats {@link FfVideo#wants} gives it.
 * On Android 10+ I queue every picture with its display time (like hardware decoders do), so the
 * picture stays in sync with the sound, and I show interlaced video as 50 pictures per second.
 */
final class FfVideoRenderer extends DecoderVideoRenderer {
    private static final String TAG = "KamVideo";
    /** Timed output (ImageWriter with timestamps) needs Android 10. */
    static final boolean TIMED = Build.VERSION.SDK_INT >= 29;

    private final Context context;
    @Nullable private Dec decoder;
    private long posUs, posElapsedUs;
    @Nullable private ImageWriter writer;
    @Nullable private Surface writerSurface;
    private int writerW, writerH;
    private long vsyncNs = 20_000_000;
    private int framesSinceRate;

    FfVideoRenderer(Context context, long joiningMs, @Nullable Handler handler, @Nullable VideoRendererEventListener listener) {
        super(joiningMs, handler, listener, 50);
        this.context = context.getApplicationContext();
        release = new VideoFrameReleaseHelper(this.context);
        release.setChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF);   // DisplayRate switches the mode
    }

    /** Smooths the display times and snaps them to the vsync grid, like the hardware path does. */
    private final VideoFrameReleaseHelper release;
    @Nullable private Surface releaseSurface;

    @Override protected void onStarted() {
        super.onStarted();
        release.onStarted();
    }

    @Override protected void onStopped() {
        release.onStopped();
        super.onStopped();
    }

    @Override public String getName() { return "KamFfVideo"; }

    @Override public int supportsFormat(Format format) {
        if (FfVideo.codecIndex(format.sampleMimeType) < 0 || !FfVideo.available()) {
            return RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE);
        }
        if (!FfVideo.wants(format)) return RendererCapabilities.create(C.FORMAT_UNSUPPORTED_SUBTYPE);
        return RendererCapabilities.create(C.FORMAT_HANDLED, ADAPTIVE_SEAMLESS, TUNNELING_NOT_SUPPORTED);
    }

    @Override public void render(long positionUs, long elapsedRealtimeUs) throws ExoPlaybackException {
        posUs = positionUs;
        posElapsedUs = elapsedRealtimeUs;
        flushPending();
        super.render(positionUs, elapsedRealtimeUs);
        flushPending();
    }

    @Override protected Dec createDecoder(Format format, @Nullable CryptoConfig crypto) throws DecoderException {
        decoder = new Dec(format);
        return decoder;
    }

    @Override protected void renderOutputBufferToSurface(VideoDecoderOutputBuffer b, Surface surface) throws DecoderException {
        Dec d = decoder;
        if (d == null) throw new DecoderException("decoder not ready");
        if (TIMED) {
            schedule(b, surface);
            flushPending();
        } else {
            int r = FfVideo.nRender(d.ctx, surface, b.data, b.width, b.height, b.yStride, b.uvStride);
            b.release();
            if (r < 0) throw new DecoderException("render failed " + r);
        }
    }

    /** One picture waiting for its time; a frame of interlaced video gives two (one per field). */
    private static final class Pic {
        final VideoDecoderOutputBuffer b; final Surface surface; final int k; final long due; final boolean last;
        Pic(VideoDecoderOutputBuffer b, Surface surface, int k, long due, boolean last) {
            this.b = b; this.surface = surface; this.k = k; this.due = due; this.last = last;
        }
    }

    private final ArrayDeque<Pic> pending = new ArrayDeque<>();

    /** Works out when each picture of the frame must appear (from the playback clock, like hardware decoders). */
    private void schedule(VideoDecoderOutputBuffer b, Surface surface) {
        int pics = Math.max(1, (int) (b.decoderPrivate & 0xff));
        long fieldUs = b.decoderPrivate >>> 8;
        if (++framesSinceRate > 100 || framesSinceRate == 1) updateVsync();
        long nowNs = System.nanoTime();
        long elapsedUs = SystemClock.elapsedRealtimeNanos() / 1000;
        long earlyUs = b.timeUs - posUs - (elapsedUs - posElapsedUs);
        if (surface != releaseSurface) {
            releaseSurface = surface;
            release.onSurfaceChanged(surface);
        }
        boolean started = getState() == STATE_STARTED;
        for (int k = 0; k < pics; k++) {
            long ptsUs = b.timeUs + k * fieldUs;
            long due = nowNs;                         // a frame forced out before playback starts is shown at once
            if (started) {
                release.onNextFrame(ptsUs);
                due = release.adjustReleaseTime(nowNs + (earlyUs + k * fieldUs) * 1000, ptsUs);
            }
            pending.addLast(new Pic(b, surface, k, due, k == pics - 1));
        }
    }

    /**
     * Hands pictures to the screen no earlier than one vsync before their time, so that only one waits
     * in the display queue (with two waiting, Android drops the older one and motion stutters).
     */
    private void flushPending() {
        long now = System.nanoTime();
        while (!pending.isEmpty()) {
            Pic p = pending.peekFirst();
            // due is about 0.8 vsync before the target vsync: hand it over within the vsync before that
            if (p.due - now > vsyncNs / 5) break;
            pending.pollFirst();
            Pic next = pending.peekFirst();
            if (next == null || next.due > now) queue(p, Math.max(p.due, now));   // else a later one is due: skip

            if (p.last) p.b.release();
        }
    }

    private void queue(Pic p, long ts) {
        VideoDecoderOutputBuffer b = p.b;
        try {
            ImageWriter w = writer(p.surface, b.width, b.height);
            Image img = w.dequeueInputImage();
            Image.Plane[] pl = img.getPlanes();
            int r = FfVideo.nToPlanes(b.data, p.k, b.width, b.height, b.yStride, b.uvStride,
                    pl[0].getBuffer(), pl[0].getRowStride(), pl[1].getBuffer(), pl[2].getBuffer(),
                    pl[1].getRowStride(), pl[1].getPixelStride());
            if (r < 0) { img.close(); return; }
            img.setTimestamp(ts);
            w.queueInputImage(img);
        } catch (RuntimeException e) {
            Log.w(TAG, "timed render failed", e);
            closeWriter();
        }
    }

    private void clearPending() {
        while (!pending.isEmpty()) {
            Pic p = pending.pollFirst();
            if (p.last) p.b.release();
        }
    }

    @Override protected void onPositionReset(long positionUs, boolean joining, boolean resetToKeyFrame) throws ExoPlaybackException {
        clearPending();
        release.onPositionReset();
        super.onPositionReset(positionUs, joining, resetToKeyFrame);
    }

    @Override protected void releaseDecoder() {
        clearPending();
        super.releaseDecoder();
    }

    private ImageWriter writer(Surface surface, int w, int h) {
        if (writer != null && writerSurface == surface && writerW == w && writerH == h) return writer;
        closeWriter();
        ImageWriter iw;
        if (Build.VERSION.SDK_INT >= 33) {
            iw = new ImageWriter.Builder(surface).setWidthAndHeight(w, h).setImageFormat(ImageFormat.YV12).setMaxImages(6).build();
        } else {
            FfVideo.nGeometry(surface, w, h);
            iw = ImageWriter.newInstance(surface, 6, ImageFormat.YV12);
        }
        writer = iw;
        writerSurface = surface;
        writerW = w;
        writerH = h;
        return iw;
    }

    private void closeWriter() {
        if (writer != null) {
            try { writer.close(); } catch (RuntimeException ignored) { }
        }
        writer = null;
        writerSurface = null;
    }

    private void updateVsync() {
        framesSinceRate = 1;
        try {
            Display d = ((DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE)).getDisplay(Display.DEFAULT_DISPLAY);
            float hz = d == null ? 0 : d.getRefreshRate();
            if (hz > 10) vsyncNs = (long) (1e9 / hz);
        } catch (RuntimeException ignored) { }
    }

    @Override protected void onDisabled() {
        clearPending();
        closeWriter();
        super.onDisabled();
    }

    @Override protected void setDecoderOutputMode(int mode) {
        if (decoder != null) decoder.outputMode = mode;
    }

    @Override protected DecoderReuseEvaluation canReuseDecoder(String name, Format oldFormat, Format newFormat) {
        boolean same = oldFormat.width == newFormat.width && oldFormat.height == newFormat.height
                && FfVideo.codecIndex(oldFormat.sampleMimeType) == FfVideo.codecIndex(newFormat.sampleMimeType);
        return new DecoderReuseEvaluation(name, oldFormat, newFormat,
                same ? DecoderReuseEvaluation.REUSE_RESULT_YES_WITHOUT_RECONFIGURATION : DecoderReuseEvaluation.REUSE_RESULT_NO,
                same ? 0 : DecoderReuseEvaluation.DISCARD_REASON_VIDEO_RESOLUTION_CHANGED);
    }

    static final class Dec extends SimpleDecoder<DecoderInputBuffer, VideoDecoderOutputBuffer, DecoderException> {
        final long ctx;
        volatile int outputMode = C.VIDEO_OUTPUT_MODE_NONE;
        private final long[] info = new long[5];
        private long lastPts = C.TIME_UNSET;

        Dec(Format f) throws DecoderException {
            super(new DecoderInputBuffer[8], new VideoDecoderOutputBuffer[6]);
            ByteArrayOutputStream extra = new ByteArrayOutputStream();
            for (byte[] d : f.initializationData) extra.write(d, 0, d.length);
            int threads = Math.max(1, Math.min(6, Runtime.getRuntime().availableProcessors()));
            ctx = FfVideo.nInit(FfVideo.codecIndex(f.sampleMimeType), extra.size() > 0 ? extra.toByteArray() : null, threads);
            if (ctx == 0) throw new DecoderException("FFmpeg video decoder init failed");
            setInitialInputBufferSize(f.maxInputSize != Format.NO_VALUE ? f.maxInputSize : 1024 * 1024);
        }

        @Override public String getName() { return "ffmpeg-kam"; }

        @Override protected DecoderInputBuffer createInputBuffer() {
            return new DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_DIRECT);
        }

        @Override protected VideoDecoderOutputBuffer createOutputBuffer() {
            return new VideoDecoderOutputBuffer(this::releaseOutputBuffer);
        }

        @Override protected DecoderException createUnexpectedDecodeException(Throwable error) {
            return new DecoderException("Unexpected decode error", error);
        }

        @Nullable @Override
        protected DecoderException decode(DecoderInputBuffer in, VideoDecoderOutputBuffer out, boolean reset) {
            if (reset) {
                FfVideo.nFlush(ctx);
                lastPts = C.TIME_UNSET;
            }
            ByteBuffer data = in.data;
            // Errors in single pictures are normal on broadcast streams: keep going, the next keyframe repairs them.
            if (data != null && data.limit() > 0) FfVideo.nSend(ctx, data, data.limit(), in.timeUs);
            out.init(in.timeUs, outputMode, null);
            if (FfVideo.nReceive(ctx, info) != 1) {
                out.shouldBeSkipped = true;
                return null;
            }
            long pts = info[0];
            int w = (int) info[1], h = (int) info[2];
            boolean fields = TIMED && info[3] == 1;
            if (!isAtLeastOutputStartTimeUs(pts) || w <= 0 || h <= 0) {
                FfVideo.nDrop(ctx);
                out.shouldBeSkipped = true;
                return null;
            }
            int strideY = (w + 15) & ~15, strideUV = ((w + 1) / 2 + 15) & ~15;
            int pic = strideY * h + 2 * strideUV * ((h + 1) / 2);
            int need = fields ? 2 * pic : pic;
            if (out.data == null || out.data.capacity() < need) out.data = ByteBuffer.allocateDirect(need);
            int pics;
            if (!out.initForYuvFrame(w, h, strideY, strideUV, VideoDecoderOutputBuffer.COLORSPACE_BT709)
                    || (pics = FfVideo.nCopy(ctx, out.data, strideY, strideUV, fields ? 1 : 0)) < 1) {
                out.shouldBeSkipped = true;
                return null;
            }
            long dur = lastPts == C.TIME_UNSET ? 0 : pts - lastPts;
            if (dur < 10_000 || dur > 100_000) dur = 40_000;
            lastPts = pts;
            out.decoderPrivate = pics | ((dur / 2) << 8);
            out.timeUs = pts;
            out.format = in.format;
            return null;
        }

        @Override public void release() {
            super.release();
            FfVideo.nRelease(ctx);
        }
    }
}
