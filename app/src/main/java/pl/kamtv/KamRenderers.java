package pl.kamtv;

import android.content.Context;
import android.os.Handler;
import android.util.Log;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.Renderer;
import androidx.media3.exoplayer.RendererCapabilities;
import androidx.media3.exoplayer.audio.AudioRendererEventListener;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer;
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer;
import androidx.media3.exoplayer.video.VideoRendererEventListener;

import java.nio.ByteBuffer;
import java.util.ArrayList;

/** Our FFmpeg video renderer first (it only accepts what the hardware cannot show), then the hardware renderer. */
final class KamRenderers extends DefaultRenderersFactory {
    KamRenderers(Context c) {
        super(c);
        FfVideo.load(c);
    }

    @Override
    protected void buildVideoRenderers(Context context, int extensionRendererMode, MediaCodecSelector selector,
                                       boolean enableDecoderFallback, Handler handler, VideoRendererEventListener listener,
                                       long allowedVideoJoiningTimeMs, ArrayList<Renderer> out) {
        out.add(new FfVideoRenderer(context, allowedVideoJoiningTimeMs, handler, new AspectFix(listener)));
        out.add(new HwVideo(new MediaCodecVideoRenderer.Builder(context)
                .setCodecAdapterFactory(getCodecAdapterFactory())
                .setMediaCodecSelector(selector)
                .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
                .setEnableDecoderFallback(enableDecoderFallback)
                .setEventHandler(handler)
                .setEventListener(listener)
                .setMaxDroppedFramesToNotify(MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY)));
    }

    /**
     * Audio as Media3 builds it, except that the system AAC decoder steps aside for AAC Main (object type 1).
     * Android's AAC decoders play it as AAC-LC and it sounds robotic; FFmpeg's decoder (the next renderer) knows
     * AAC Main. TVHeadend's "final" profile encodes its sound this way. Every other format stays as before.
     */
    @Override
    protected void buildAudioRenderers(Context context, int extensionRendererMode, MediaCodecSelector selector,
                                       boolean enableDecoderFallback, AudioSink sink, Handler handler,
                                       AudioRendererEventListener listener, ArrayList<Renderer> out) {
        int from = out.size();
        super.buildAudioRenderers(context, extensionRendererMode, selector, enableDecoderFallback, sink, handler, listener, out);
        for (int i = from; i < out.size(); i++) {
            if (out.get(i).getClass() == MediaCodecAudioRenderer.class) {
                out.set(i, new NoAacMain(context, getCodecAdapterFactory(), selector, enableDecoderFallback, handler, listener, sink));
                break;
            }
        }
    }

    static boolean aacMain(Format f) {
        if (!MimeTypes.AUDIO_AAC.equals(f.sampleMimeType) || f.initializationData.isEmpty()) return false;
        byte[] csd = f.initializationData.get(0);
        return csd.length >= 2 && ((csd[0] & 0xff) >> 3) == 1;
    }

    static final class NoAacMain extends MediaCodecAudioRenderer {
        NoAacMain(Context c, androidx.media3.exoplayer.mediacodec.MediaCodecAdapter.Factory f, MediaCodecSelector s, boolean fallback,
                  Handler h, AudioRendererEventListener l, AudioSink sink) {
            super(c, f, s, fallback, h, l, sink);
        }

        @Override
        protected int supportsFormat(MediaCodecSelector selector, Format format)
                throws androidx.media3.exoplayer.mediacodec.MediaCodecUtil.DecoderQueryException {
            if (aacMain(format)) return RendererCapabilities.create(C.FORMAT_UNSUPPORTED_SUBTYPE);
            return super.supportsFormat(selector, format);
        }
    }

    /**
     * Media3's decoder renderer reports the picture size without the pixel shape, so 16:9 SD broadcasts
     * (720×576 with wide pixels) were shown 4:3. I take the shape from the stream format and add it here.
     */
    static final class AspectFix implements VideoRendererEventListener {
        private final VideoRendererEventListener d;
        private float ratio = 1f;

        AspectFix(VideoRendererEventListener d) { this.d = d; }

        @Override public void onVideoEnabled(androidx.media3.exoplayer.DecoderCounters c) { d.onVideoEnabled(c); }
        @Override public void onVideoDecoderInitialized(String n, long a, long b) { d.onVideoDecoderInitialized(n, a, b); }
        @Override public void onVideoInputFormatChanged(Format f, androidx.media3.exoplayer.DecoderReuseEvaluation e) {
            ratio = f.pixelWidthHeightRatio > 0 ? f.pixelWidthHeightRatio : 1f;
            d.onVideoInputFormatChanged(f, e);
        }
        @Override public void onDroppedFrames(int n, long ms) { d.onDroppedFrames(n, ms); }
        @Override public void onVideoFrameProcessingOffset(long t, int n) { d.onVideoFrameProcessingOffset(t, n); }
        @Override public void onVideoSizeChanged(androidx.media3.common.VideoSize v) {
            d.onVideoSizeChanged(ratio != 1f && v.pixelWidthHeightRatio == 1f
                    ? new androidx.media3.common.VideoSize(v.width, v.height, ratio) : v);
        }
        @Override public void onRenderedFirstFrame(Object o, long t) { d.onRenderedFirstFrame(o, t); }
        @Override public void onVideoDecoderReleased(String n) { d.onVideoDecoderReleased(n); }
        @Override public void onVideoDisabled(androidx.media3.exoplayer.DecoderCounters c) { d.onVideoDisabled(c); }
        @Override public void onVideoCodecError(Exception e) { d.onVideoCodecError(e); }
    }

    /**
     * Hardware video renderer. Some decoders (Amlogic) output interlaced video as two pictures per frame,
     * one per field, both with the frame's timestamp; the player would show only the first (25 pictures/s).
     * I give the second picture of such a pair the time of its field (+ half a frame), so all 50 are shown.
     */
    static final class HwVideo extends MediaCodecVideoRenderer {
        private long curRaw = -1, frameDurUs, curShiftUs;
        private int curIdx = -1, pairs;

        HwVideo(MediaCodecVideoRenderer.Builder b) { super(b); }

        @Override protected void onEnabled(boolean joining, boolean mayRenderStartOfStream) throws ExoPlaybackException {
            curRaw = -1;
            curIdx = -1;
            pairs = 0;
            super.onEnabled(joining, mayRenderStartOfStream);
        }

        @Override
        protected boolean processOutputBuffer(long positionUs, long elapsedRealtimeUs, MediaCodecAdapter codec, ByteBuffer buffer,
                                              int bufferIndex, int bufferFlags, int sampleCount, long bufferPresentationTimeUs,
                                              boolean isDecodeOnlyBuffer, boolean isLastBuffer, Format format) throws ExoPlaybackException {
            long raw = bufferPresentationTimeUs;
            if (bufferIndex != curIdx || raw != curRaw) {          // a new output buffer (this is called again while it waits)
                boolean second = raw == curRaw && curIdx >= 0;
                if (!second && curRaw >= 0 && raw > curRaw) frameDurUs = raw - curRaw;
                curShiftUs = second && frameDurUs >= 30_000 && frameDurUs <= 50_000 ? frameDurUs / 2 : 0;
                if (curShiftUs > 0 && ++pairs == 50) Log.i("KamHw", "field pairs detected, showing both fields");
                curIdx = bufferIndex;
                curRaw = raw;
            }
            return super.processOutputBuffer(positionUs, elapsedRealtimeUs, codec, buffer, bufferIndex, bufferFlags,
                    sampleCount, raw + curShiftUs, isDecodeOnlyBuffer, isLastBuffer, format);
        }
    }
}
