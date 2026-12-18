// KamTV software video decoder: FFmpeg (H.264, HEVC, MPEG-2) + a light comb filter for interlaced
// pictures, rendered into the player's Surface as YV12. Used only where the hardware decoder fails.
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <libavcodec/avcodec.h>
#include <libavutil/imgutils.h>

#define TAG "KamVideo"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

#define QN 16

typedef struct {
    AVCodecContext *c;
    AVCodecParserContext *parser;
    enum AVCodecID id;
    AVPacket *pkt;
    AVFrame *frame;          // the picture handed to Java (valid while have_frame)
    int have_frame;
    AVFrame *q[QN];          // decoded pictures waiting for Java
    int qh, qn;
    ANativeWindow *win;
    jobject win_surface; // global ref of the Surface the window came from
    int win_w, win_h;
} Ctx;

static const enum AVCodecID IDS[] = {AV_CODEC_ID_H264, AV_CODEC_ID_HEVC, AV_CODEC_ID_MPEG2VIDEO};

JNIEXPORT jlong JNICALL Java_pl_kamtv_FfVideo_nInit(JNIEnv *env, jclass cls, jint codec, jbyteArray extra, jint threads) {
    const AVCodec *dec = avcodec_find_decoder(IDS[codec]);
    if (!dec) return 0;
    Ctx *x = calloc(1, sizeof(Ctx));
    x->c = avcodec_alloc_context3(dec);
    if (extra) {
        int n = (*env)->GetArrayLength(env, extra);
        x->c->extradata = av_mallocz(n + AV_INPUT_BUFFER_PADDING_SIZE);
        (*env)->GetByteArrayRegion(env, extra, 0, n, (jbyte *) x->c->extradata);
        x->c->extradata_size = n;
    }
    x->c->thread_count = threads;
    x->c->thread_type = FF_THREAD_FRAME | FF_THREAD_SLICE;
    x->c->flags2 |= AV_CODEC_FLAG2_SHOW_ALL;     // show frames even before a keyframe instead of nothing
    x->c->err_recognition = 0;
    if (avcodec_open2(x->c, dec, NULL) < 0) {
        avcodec_free_context(&x->c);
        free(x);
        return 0;
    }
    x->pkt = av_packet_alloc();
    x->frame = av_frame_alloc();
    x->id = IDS[codec];
    // The player's sample boundaries are not reliable for every broadcaster (e.g. field-coded TVP),
    // so I re-split the stream into whole pictures here.
    x->parser = av_parser_init(x->id);
    for (int i = 0; i < QN; i++) x->q[i] = av_frame_alloc();
    return (jlong) (intptr_t) x;
}

static void drain(Ctx *x) {
    for (;;) {
        if (x->qn == QN) {                       // Java is far behind: drop the oldest picture
            av_frame_unref(x->q[x->qh]);
            x->qh = (x->qh + 1) % QN;
            x->qn--;
        }
        AVFrame *f = x->q[(x->qh + x->qn) % QN];
        if (avcodec_receive_frame(x->c, f) != 0) return;
        x->qn++;
    }
}

static void send_pkt(Ctx *x, AVPacket *p) {
    int r = avcodec_send_packet(x->c, p);
    if (r == AVERROR(EAGAIN)) {
        drain(x);
        avcodec_send_packet(x->c, p);
    }
    drain(x);
}

static int receive(Ctx *x) {
    if (x->have_frame) return 1;
    if (x->qn == 0) return 0;
    av_frame_move_ref(x->frame, x->q[x->qh]);
    x->qh = (x->qh + 1) % QN;
    x->qn--;
    x->have_frame = 1;
    return 1;
}

/** Sends one compressed sample. Returns 0, or a negative AVERROR. */
JNIEXPORT jint JNICALL Java_pl_kamtv_FfVideo_nSend(JNIEnv *env, jclass cls, jlong h, jobject buf, jint size, jlong pts) {
    Ctx *x = (Ctx *) (intptr_t) h;
    uint8_t *data = (*env)->GetDirectBufferAddress(env, buf);
    if (!data) return -1;
    if (!x->parser) {
        if (av_new_packet(x->pkt, size) < 0) return -1;
        memcpy(x->pkt->data, data, size);
        x->pkt->pts = pts;
        x->pkt->dts = AV_NOPTS_VALUE;
        send_pkt(x, x->pkt);
        av_packet_unref(x->pkt);
        return 0;
    }
    while (size > 0) {
        uint8_t *out; int outSize;
        int used = av_parser_parse2(x->parser, x->c, &out, &outSize, data, size, pts, AV_NOPTS_VALUE, 0);
        if (used < 0) return used;
        data += used;
        size -= used;
        pts = AV_NOPTS_VALUE;   // the timestamp belongs to the first picture that starts in this sample
        if (outSize > 0) {
            x->pkt->data = out;
            x->pkt->size = outSize;
            x->pkt->pts = x->parser->pts;
            x->pkt->dts = AV_NOPTS_VALUE;
            x->pkt->flags = x->parser->key_frame == 1 ? AV_PKT_FLAG_KEY : 0;
            send_pkt(x, x->pkt);
            x->pkt->data = NULL;
            x->pkt->size = 0;
        }
        if (used == 0 && outSize == 0) break;
    }
    return 0;
}

/** Fetches the next decoded picture. info = {pts, width, height, interlaced, topFieldFirst}. Returns 1 when ready. */
JNIEXPORT jint JNICALL Java_pl_kamtv_FfVideo_nReceive(JNIEnv *env, jclass cls, jlong h, jlongArray info) {
    Ctx *x = (Ctx *) (intptr_t) h;
    if (!receive(x)) return 0;
    AVFrame *f = x->frame;
    jlong v[5];
    v[0] = f->best_effort_timestamp != AV_NOPTS_VALUE ? f->best_effort_timestamp : f->pts;
    v[1] = f->width;
    v[2] = f->height;
    v[3] = (f->flags & AV_FRAME_FLAG_INTERLACED) ? 1 : 0;
    v[4] = (f->flags & AV_FRAME_FLAG_TOP_FIELD_FIRST) ? 1 : 0;
    (*env)->SetLongArrayRegion(env, info, 0, 5, v);
    return 1;
}

// Removes combing: when a pixel of the second field sticks out from both its vertical neighbours
// (which belong to the other field) in the same direction, I replace it with their average.
static void comb(uint8_t *p, int stride, int w, int h) {
    for (int y = 1; y < h - 1; y += 2) {
        uint8_t *a = p + (y - 1) * stride, *b = p + y * stride, *c = p + (y + 1) * stride;
        for (int i = 0; i < w; i++) {
            int d1 = b[i] - a[i], d2 = b[i] - c[i];
            if (d1 * d2 > 100) b[i] = (uint8_t) ((a[i] + c[i] + 1) >> 1);
        }
    }
}

// One field shown as a full picture (parity 0 = top field, even lines). I keep the lines of the other
// field where the picture is still (full detail) and replace them with the average of the field's own
// lines where they comb, i.e. where something moves. Two such pictures per frame = 50 pictures per second.
static void field_pic(uint8_t *dst, int dstStride, const uint8_t *src, int srcStride, int w, int h, int parity) {
    for (int y = 0; y < h; y++) {
        const uint8_t *s = src + (size_t) y * srcStride;
        uint8_t *d = dst + (size_t) y * dstStride;
        if ((y & 1) == parity || h < 3) { memcpy(d, s, w); continue; }
        const uint8_t *a = y > 0 ? s - srcStride : s + srcStride;
        const uint8_t *c = y < h - 1 ? s + srcStride : s - srcStride;
        for (int i = 0; i < w; i++) {
            int d1 = s[i] - a[i], d2 = s[i] - c[i];
            d[i] = d1 * d2 > 100 ? (uint8_t) ((a[i] + c[i] + 1) >> 1) : s[i];
        }
    }
}

static void copy_plane(uint8_t *dst, int dstStride, const uint8_t *src, int srcStride, int w, int h, int bits10, int rowStep) {
    for (int y = 0; y < h; y++) {
        const uint8_t *s = src + (size_t) y * rowStep * srcStride;
        uint8_t *d = dst + (size_t) y * dstStride;
        if (bits10) {
            const uint16_t *s16 = (const uint16_t *) s;
            for (int i = 0; i < w; i++) d[i] = (uint8_t) (s16[i] >> 2);
        } else {
            memcpy(d, s, w);
        }
    }
}

/**
 * Copies the current picture into an output buffer laid out as Y, U, V (I420). For interlaced 8-bit 4:2:0
 * with fields=1 it writes two pictures one after another, first field first; otherwise one picture
 * (with the comb filter when interlaced). Returns the number of pictures, or a negative error.
 */
JNIEXPORT jint JNICALL Java_pl_kamtv_FfVideo_nCopy(JNIEnv *env, jclass cls, jlong h, jobject out, jint strideY, jint strideUV, jint fields) {
    Ctx *x = (Ctx *) (intptr_t) h;
    if (!x->have_frame) return -1;
    AVFrame *f = x->frame;
    uint8_t *dst = (*env)->GetDirectBufferAddress(env, out);
    int ok = -2;
    if (dst) {
        int w = f->width, hh = f->height, cw = (w + 1) / 2, ch = (hh + 1) / 2;
        int bits10 = 0, chromaStep = 1;
        switch (f->format) {
            case AV_PIX_FMT_YUV420P: case AV_PIX_FMT_YUVJ420P: break;
            case AV_PIX_FMT_YUV420P10LE: bits10 = 1; break;
            case AV_PIX_FMT_YUV422P: case AV_PIX_FMT_YUVJ422P: chromaStep = 2; break;
            default: ok = -3; goto done;
        }
        size_t pic = (size_t) strideY * hh + (size_t) 2 * strideUV * ch;
        int interlaced = (f->flags & AV_FRAME_FLAG_INTERLACED) != 0;
        if (interlaced && fields && !bits10 && chromaStep == 1) {
            int first = (f->flags & AV_FRAME_FLAG_TOP_FIELD_FIRST) ? 0 : 1;
            for (int k = 0; k < 2; k++) {
                int par = k == 0 ? first : 1 - first;
                uint8_t *dy = dst + k * pic, *du = dy + (size_t) strideY * hh, *dv = du + (size_t) strideUV * ch;
                field_pic(dy, strideY, f->data[0], f->linesize[0], w, hh, par);
                field_pic(du, strideUV, f->data[1], f->linesize[1], cw, ch, par);
                field_pic(dv, strideUV, f->data[2], f->linesize[2], cw, ch, par);
            }
            ok = 2;
        } else {
            uint8_t *dy = dst, *du = dst + (size_t) strideY * hh, *dv = du + (size_t) strideUV * ch;
            copy_plane(dy, strideY, f->data[0], f->linesize[0], w, hh, bits10, 1);
            copy_plane(du, strideUV, f->data[1], f->linesize[1], cw, ch, bits10, chromaStep);
            copy_plane(dv, strideUV, f->data[2], f->linesize[2], cw, ch, bits10, chromaStep);
            if (interlaced) {
                comb(dy, strideY, w, hh);
                comb(du, strideUV, cw, ch);
                comb(dv, strideUV, cw, ch);
            }
            ok = 1;
        }
    }
done:
    av_frame_unref(f);
    x->have_frame = 0;
    return ok;
}

/** Copies picture number pic of an I420 output buffer into the planes of an ImageWriter image (YV12). */
JNIEXPORT jint JNICALL Java_pl_kamtv_FfVideo_nToPlanes(JNIEnv *env, jclass cls, jobject data, jint pic, jint w, jint hh,
                                                       jint strideY, jint strideUV, jobject py, jint pyStride,
                                                       jobject pu, jobject pv, jint puvStride, jint puvPixel) {
    uint8_t *src = (*env)->GetDirectBufferAddress(env, data);
    uint8_t *dy = (*env)->GetDirectBufferAddress(env, py), *du = (*env)->GetDirectBufferAddress(env, pu),
            *dv = (*env)->GetDirectBufferAddress(env, pv);
    if (!src || !dy || !du || !dv) return -1;
    int cw = (w + 1) / 2, ch = (hh + 1) / 2;
    src += (size_t) pic * ((size_t) strideY * hh + (size_t) 2 * strideUV * ch);
    const uint8_t *sy = src, *su = src + (size_t) strideY * hh, *sv = su + (size_t) strideUV * ch;
    for (int y = 0; y < hh; y++) memcpy(dy + (size_t) y * pyStride, sy + (size_t) y * strideY, w);
    for (int y = 0; y < ch; y++) {
        uint8_t *u = du + (size_t) y * puvStride, *v = dv + (size_t) y * puvStride;
        const uint8_t *a = su + (size_t) y * strideUV, *b = sv + (size_t) y * strideUV;
        if (puvPixel == 1) {
            memcpy(u, a, cw);
            memcpy(v, b, cw);
        } else {
            for (int i = 0; i < cw; i++) { u[i * puvPixel] = a[i]; v[i * puvPixel] = b[i]; }
        }
    }
    return 0;
}

JNIEXPORT void JNICALL Java_pl_kamtv_FfVideo_nDrop(JNIEnv *env, jclass cls, jlong h) {
    Ctx *x = (Ctx *) (intptr_t) h;
    if (x->have_frame) { av_frame_unref(x->frame); x->have_frame = 0; }
}

JNIEXPORT void JNICALL Java_pl_kamtv_FfVideo_nFlush(JNIEnv *env, jclass cls, jlong h) {
    Ctx *x = (Ctx *) (intptr_t) h;
    if (x->have_frame) { av_frame_unref(x->frame); x->have_frame = 0; }
    while (x->qn) { av_frame_unref(x->q[x->qh]); x->qh = (x->qh + 1) % QN; x->qn--; }
    if (x->parser) { av_parser_close(x->parser); x->parser = av_parser_init(x->id); }
    avcodec_flush_buffers(x->c);
}

#define ALIGN(v, a) (((v) + (a) - 1) & ~((a) - 1))

/** Draws an I420 picture into the Surface as YV12. */
JNIEXPORT jint JNICALL Java_pl_kamtv_FfVideo_nRender(JNIEnv *env, jclass cls, jlong h, jobject surface, jobject data,
                                                     jint w, jint hh, jint strideY, jint strideUV) {
    Ctx *x = (Ctx *) (intptr_t) h;
    if (!x->win || !(*env)->IsSameObject(env, surface, x->win_surface)) {
        if (x->win) { ANativeWindow_release(x->win); x->win = NULL; }
        if (x->win_surface) { (*env)->DeleteGlobalRef(env, x->win_surface); x->win_surface = NULL; }
        x->win = ANativeWindow_fromSurface(env, surface);
        if (!x->win) return -1;
        x->win_surface = (*env)->NewGlobalRef(env, surface);
        x->win_w = x->win_h = 0;
    }
    if (x->win_w != w || x->win_h != hh) {
        if (ANativeWindow_setBuffersGeometry(x->win, w, hh, 0x32315659 /* YV12 */) < 0) return -2;
        x->win_w = w;
        x->win_h = hh;
    }
    uint8_t *src = (*env)->GetDirectBufferAddress(env, data);
    if (!src) return -3;
    ANativeWindow_Buffer b;
    if (ANativeWindow_lock(x->win, &b, NULL) < 0) return -4;
    int cw = (w + 1) / 2, ch = (hh + 1) / 2;
    int dStrideY = b.stride, dStrideUV = ALIGN(b.stride / 2, 16);
    uint8_t *dy = b.bits, *dv = dy + (size_t) dStrideY * b.height, *du = dv + (size_t) dStrideUV * ((b.height + 1) / 2);
    const uint8_t *sy = src, *su = src + (size_t) strideY * hh, *sv = su + (size_t) strideUV * ch;
    int rows = hh < b.height ? hh : b.height;
    for (int y = 0; y < rows; y++) memcpy(dy + (size_t) y * dStrideY, sy + (size_t) y * strideY, w < b.width ? w : b.width);
    int crows = ch < (b.height + 1) / 2 ? ch : (b.height + 1) / 2;
    for (int y = 0; y < crows; y++) {
        memcpy(du + (size_t) y * dStrideUV, su + (size_t) y * strideUV, cw);
        memcpy(dv + (size_t) y * dStrideUV, sv + (size_t) y * strideUV, cw);
    }
    ANativeWindow_unlockAndPost(x->win);
    return 0;
}

/** Sets the size and YV12 format of a Surface's buffers before an ImageWriter is attached (Android 10–12). */
JNIEXPORT jint JNICALL Java_pl_kamtv_FfVideo_nGeometry(JNIEnv *env, jclass cls, jobject surface, jint w, jint hh) {
    ANativeWindow *win = ANativeWindow_fromSurface(env, surface);
    if (!win) return -1;
    int r = ANativeWindow_setBuffersGeometry(win, w, hh, 0x32315659);
    ANativeWindow_release(win);
    return r;
}

JNIEXPORT void JNICALL Java_pl_kamtv_FfVideo_nRelease(JNIEnv *env, jclass cls, jlong h) {
    Ctx *x = (Ctx *) (intptr_t) h;
    if (!x) return;
    if (x->win) ANativeWindow_release(x->win);
    if (x->win_surface) (*env)->DeleteGlobalRef(env, x->win_surface);
    av_frame_free(&x->frame);
    for (int i = 0; i < QN; i++) av_frame_free(&x->q[i]);
    if (x->parser) av_parser_close(x->parser);
    av_packet_free(&x->pkt);
    avcodec_free_context(&x->c);
    free(x);
}
