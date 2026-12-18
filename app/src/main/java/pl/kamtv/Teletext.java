package pl.kamtv;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.text.SpannableStringBuilder;
import android.util.SparseArray;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.text.Cue;
import androidx.media3.common.util.Consumer;
import androidx.media3.common.util.ParsableByteArray;
import androidx.media3.common.util.TimestampAdjuster;
import androidx.media3.extractor.Extractor;
import androidx.media3.extractor.ExtractorOutput;
import androidx.media3.extractor.ExtractorsFactory;
import androidx.media3.extractor.TrackOutput;
import androidx.media3.extractor.text.CuesWithTiming;
import androidx.media3.extractor.text.DefaultSubtitleParserFactory;
import androidx.media3.extractor.text.SubtitleParser;
import androidx.media3.extractor.ts.AdtsReader;
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory;
import androidx.media3.extractor.ts.ElementaryStreamReader;
import androidx.media3.extractor.ts.PesReader;
import androidx.media3.extractor.ts.TsExtractor;
import androidx.media3.extractor.ts.TsPayloadReader;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * DVB teletext subtitles (EN 300 472 / EN 300 706) for Media3, which has no teletext support.
 * I turn every subtitle page listed in the PMT into a text track and show a page at the PTS of the
 * PES packet that carried it, so subtitles stay in sync with the picture.
 */
public final class Teletext {
    private Teletext() {}

    /** User subtitle size (Settings): 1 = normal. Text subtitles use it via SubtitleView, DVB bitmaps here. */
    static volatile float sizeScale = 1f;

    public static final String MIME = "application/x-kamtv-teletext";

    static {
        MimeTypes.registerCustomMimeType(MIME, "kttx", C.TRACK_TYPE_TEXT);
    }

    /** MPEG-TS extractor with teletext subtitle tracks added; everything else as in Media3. */
    public static ExtractorsFactory extractors(int payloadFlags) {
        SubtitleParser.Factory parsers = new ParserFactory(new DefaultSubtitleParserFactory());
        return () -> new Extractor[]{
                new TsExtractor(TsExtractor.MODE_SINGLE_PMT, 0, parsers, new TimestampAdjuster(0),
                        new PayloadFactory(new DefaultTsPayloadReaderFactory(payloadFlags)), TsExtractor.DEFAULT_TIMESTAMP_SEARCH_BYTES)
        };
    }

    /** For IPTV: our MPEG-TS extractor first, then Media3's extractors for other containers. */
    public static ExtractorsFactory extractorsWithOthers(int payloadFlags) {
        ExtractorsFactory ts = extractors(payloadFlags);
        androidx.media3.extractor.DefaultExtractorsFactory others = new androidx.media3.extractor.DefaultExtractorsFactory();
        return () -> {
            List<Extractor> out = new ArrayList<>(java.util.Arrays.asList(ts.createExtractors()));
            for (Extractor e : others.createExtractors()) if (!(e instanceof TsExtractor)) out.add(e);
            return out.toArray(new Extractor[0]);
        };
    }

    // ------------------------------------------------------------------ PMT → track

    static final class Page {
        final String lang;
        final int page; // e.g. 0x199 as BCD-ish: magazine * 0x100 + tens * 0x10 + units
        final boolean hearingImpaired;

        Page(String lang, int page, boolean hi) {
            this.lang = lang;
            this.page = page;
            this.hearingImpaired = hi;
        }

        String label() { return String.format("%X", page); }
    }

    /** Subtitle pages from a teletext descriptor (tag 0x56), or empty. */
    static List<Page> pages(@Nullable byte[] desc) {
        List<Page> out = new ArrayList<>();
        if (desc == null) return out;
        int i = 0;
        while (i + 2 <= desc.length) {
            int tag = desc[i] & 0xFF, len = desc[i + 1] & 0xFF;
            int end = Math.min(desc.length, i + 2 + len);
            if (tag == 0x56) {
                for (int j = i + 2; j + 5 <= end; j += 5) {
                    String lang = new String(desc, j, 3, java.nio.charset.StandardCharsets.ISO_8859_1);
                    int type = (desc[j + 3] & 0xFF) >> 3, mag = desc[j + 3] & 7, num = desc[j + 4] & 0xFF;
                    if (type != 2 && type != 5) continue; // 2 = subtitles, 5 = subtitles for the hearing impaired
                    out.add(new Page(lang, (mag == 0 ? 8 : mag) * 0x100 + num, type == 5));
                }
            }
            i = end;
        }
        return out;
    }

    static final class PayloadFactory implements TsPayloadReader.Factory {
        private final TsPayloadReader.Factory base;

        PayloadFactory(TsPayloadReader.Factory base) { this.base = base; }

        @Override public SparseArray<TsPayloadReader> createInitialPayloadReaders() {
            return base.createInitialPayloadReaders();
        }

        @Nullable @Override
        public TsPayloadReader createPayloadReader(int streamType, TsPayloadReader.EsInfo esInfo) {
            if (streamType == 0x06 || streamType < 0) { // private data; Media3 reports unknown ones as -1
                List<Page> p = pages(esInfo.descriptorBytes);
                // Teletext too may carry a timestamp hours off (TVP Seriale: 8.8 h): same fix as DVB subtitles.
                if (!p.isEmpty()) return new PtsFix(new PesReader(new Reader(p)), this, PtsFix.SUBTITLE);
            }
            TsPayloadReader r = base.createPayloadReader(streamType, esInfo);
            if (r == null) return null;
            if (streamType == TsExtractor.TS_STREAM_TYPE_DVBSUBS) return new PtsFix(r, this, PtsFix.SUBTITLE);
            if (streamType == TsExtractor.TS_STREAM_TYPE_AAC_ADTS) {
                // The same reader Media3 makes for AAC, only with my timekeeping around it.
                r = new PesReader(new KeepTime(new AdtsReader(false, esInfo.language, esInfo.getRoleFlags(), MimeTypes.VIDEO_MP2T)));
            }
            // Picture streams only mark the stream as started; every other one (MP2, AC-3 sent as private data…)
            // is sound and gives the time subtitles are aligned to.
            return new PtsFix(r, this, isVideo(streamType) ? PtsFix.PICTURE : PtsFix.SOUND);
        }

        /** Raw 33-bit PTS of the last sound PES in this stream, or -1. */
        long audioPts = -1;
        /** Raw 33-bit PTS of the last picture PES, or -1 (used only while no sound has come yet). */
        long videoPts = -1;

        static boolean isVideo(int t) {
            switch (t) {
                case 0x01: case 0x02: case 0x10: case 0x1B: case 0x24: case 0xEA:
                    return true;
                default:
                    return false;
            }
        }
    }

    /**
     * Some channels (TVP) send DVB subtitles with a timestamp nowhere near the picture and sound
     * (about 53 minutes off). The subtitle then appears whenever it was buffered, seconds too early.
     * Like Enigma2, I give a subtitle more than 30 s away from the sound (good channels send them 1-6 s early)
     * the time of the sound it arrived with: such channels send each subtitle when it should be shown.
     */
    static final class PtsFix implements TsPayloadReader {
        private static final long WRAP = 1L << 33;
        private final TsPayloadReader base;
        private final PayloadFactory clock;
        static final int SUBTITLE = 0, SOUND = 1, PICTURE = 2;
        private final int role;

        PtsFix(TsPayloadReader base, PayloadFactory clock, int role) {
            this.base = base;
            this.clock = clock;
            this.role = role;
        }

        /** Subtitle/teletext PES skipped because no picture or sound has been seen yet. */
        private boolean dropping;

        @Override public void init(TimestampAdjuster adj, ExtractorOutput out, TsPayloadReader.TrackIdGenerator gen) {
            base.init(adj, out, gen);
        }

        @Override public void seek() {
            base.seek();
            clock.audioPts = -1;
            clock.videoPts = -1;
            dropping = false;
        }

        @Override public void consume(ParsableByteArray data, int flags) throws androidx.media3.common.ParserException {
            // The first timestamp of the stream sets the player's clock for picture and sound. A subtitle or
            // teletext packet with a wrong time (hours off) must never be that first one: until the first picture or sound
            // arrives I skip them (nothing is lost: subtitles before the first sound cannot be shown anyway).
            if (role == SUBTITLE) {
                if ((flags & FLAG_PAYLOAD_UNIT_START_INDICATOR) != 0) dropping = clock.audioPts < 0 && clock.videoPts < 0;
                if (dropping) return;
            }
            if ((flags & FLAG_PAYLOAD_UNIT_START_INDICATOR) != 0 && data.bytesLeft() >= 14) {
                byte[] b = data.getData();
                int p = data.getPosition();
                if (b[p] == 0 && b[p + 1] == 0 && b[p + 2] == 1 && (b[p + 7] & 0x80) != 0) {
                    int o = p + 9;
                    long pts = ((long) (b[o] & 0x0E) << 29) | ((b[o + 1] & 0xFFL) << 22) | ((b[o + 2] & 0xFEL) << 14)
                            | ((b[o + 3] & 0xFFL) << 7) | ((b[o + 4] & 0xFEL) >> 1);
                    if (role == SOUND) {
                        clock.audioPts = pts;
                    } else if (role == PICTURE) {
                        clock.videoPts = pts;
                    } else {
                        // I align it to the sound; to the picture's time only if no sound has come yet.
                        long a = clock.audioPts >= 0 ? clock.audioPts : clock.videoPts;
                        long d = (pts - a) & (WRAP - 1);
                        if (d >= WRAP / 2) d -= WRAP;
                        if (Math.abs(d) > 30 * 90_000L) {
                            b[o] = (byte) ((b[o] & 0xF0) | ((a >> 29) & 0x0E) | 1);
                            b[o + 1] = (byte) (a >> 22);
                            b[o + 2] = (byte) (((a >> 14) & 0xFE) | 1);
                            b[o + 3] = (byte) (a >> 7);
                            b[o + 4] = (byte) (((a << 1) & 0xFE) | 1);
                        }
                    }
                }
            }
            try {
                base.consume(data, flags);
            } catch (RuntimeException e) {
                // Media3's readers throw on a piece they cannot place (AAC without a timestamp is handled in KeepTime,
                // this is for the rest), and that would end the whole playback, picture included.
                // I skip this piece, like VLC does; after seek() the reader waits for the next one.
                if (skipped++ == 0) KamLog.e("ts", "unreadable piece skipped (" + (role == SOUND ? "sound" : role == PICTURE ? "picture" : "subtitle") + ")", e);
                base.seek();
            }
        }

        private int skipped;
    }

    /**
     * AAC sound may come in pieces without a timestamp (e.g. when a Zgemma box's transcoder has just started), and
     * Media3's reader throws on them, which ends the whole playback. I do not tell the reader about the missing time:
     * it then keeps counting from the last one by the length of the sound, so nothing is lost. Before the first
     * timestamp there is nothing to count from, so I drop the sound until it comes.
     */
    static final class KeepTime implements ElementaryStreamReader {
        private final ElementaryStreamReader base;
        private boolean timed, logged;

        KeepTime(ElementaryStreamReader base) { this.base = base; }

        @Override public void seek() {
            timed = false;
            base.seek();
        }

        @Override public void createTracks(ExtractorOutput output, TsPayloadReader.TrackIdGenerator gen) {
            base.createTracks(output, gen);
        }

        @Override public void packetStarted(long pesTimeUs, int flags) {
            if (pesTimeUs != C.TIME_UNSET) {
                timed = true;
                base.packetStarted(pesTimeUs, flags);
            } else if (!logged) {
                logged = true;
                KamLog.i("ts", "AAC sound without a timestamp " + (timed ? "(I count the time myself)" : "at the start (I wait for the first one)"));
            }
        }

        @Override public void consume(ParsableByteArray d) throws androidx.media3.common.ParserException {
            if (timed) base.consume(d);
            else d.skipBytes(d.bytesLeft()); // PesReader loops until everything is read
        }

        @Override public void packetFinished(boolean isEndOfInput) {
            if (timed) base.packetFinished(isEndOfInput);
        }
    }

    /** Passes every teletext PES payload, with its timestamp, to one text track per subtitle page. */
    static final class Reader implements ElementaryStreamReader {
        private final List<Page> pages;
        private final List<TrackOutput> outs = new ArrayList<>();
        private final ParsableByteArray buf = new ParsableByteArray();
        private byte[] data = new byte[4096];
        private int size;
        private long timeUs = C.TIME_UNSET;

        Reader(List<Page> pages) { this.pages = pages; }

        @Override public void seek() { size = 0; timeUs = C.TIME_UNSET; }

        @Override public void createTracks(ExtractorOutput output, TsPayloadReader.TrackIdGenerator gen) {
            for (Page p : pages) {
                gen.generateNewId();
                TrackOutput o = output.track(gen.getTrackId(), C.TRACK_TYPE_TEXT);
                o.format(new Format.Builder()
                        .setId(gen.getFormatId())
                        .setSampleMimeType(MIME)
                        .setLanguage(p.lang)
                        .setLabel("Telegazeta " + p.label())
                        .setRoleFlags(p.hearingImpaired ? C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND : 0)
                        .setInitializationData(Collections.singletonList(new byte[]{(byte) (p.page >> 8), (byte) p.page}))
                        .build());
                outs.add(o);
            }
        }

        @Override public void packetStarted(long pesTimeUs, int flags) {
            timeUs = pesTimeUs;
            size = 0;
        }

        @Override public void consume(ParsableByteArray d) {
            int n = d.bytesLeft();
            if (size + n > data.length) data = java.util.Arrays.copyOf(data, Math.max(data.length * 2, size + n));
            d.readBytes(data, size, n);
            size += n;
        }

        @Override public void packetFinished(boolean isEndOfInput) {
            if (timeUs == C.TIME_UNSET || size == 0) return;
            for (TrackOutput o : outs) {
                buf.reset(data, size);
                o.sampleData(buf, size);
                o.sampleMetadata(timeUs, C.BUFFER_FLAG_KEY_FRAME, size, 0, null);
            }
            size = 0;
        }
    }

    // ------------------------------------------------------------------ parser

    static final class ParserFactory implements SubtitleParser.Factory {
        private final SubtitleParser.Factory base;

        ParserFactory(SubtitleParser.Factory base) { this.base = base; }

        @Override public boolean supportsFormat(Format f) {
            return MIME.equals(f.sampleMimeType) || base.supportsFormat(f);
        }

        @Override public int getCueReplacementBehavior(Format f) {
            return MIME.equals(f.sampleMimeType) ? Format.CUE_REPLACEMENT_BEHAVIOR_REPLACE : base.getCueReplacementBehavior(f);
        }

        @Override public SubtitleParser create(Format f) {
            if (MimeTypes.APPLICATION_DVBSUBS.equals(f.sampleMimeType)) return new DvbStyle(base.create(f));
            if (!MIME.equals(f.sampleMimeType)) return base.create(f);
            byte[] init = f.initializationData.isEmpty() ? new byte[]{8, (byte) 0x88} : f.initializationData.get(0);
            return new Parser(((init[0] & 0xFF) << 8) | (init[1] & 0xFF), f.language);
        }
    }

    /**
     * DVB bitmap subtitles in the same style as teletext: the drawn text is cropped, put on an opaque
     * black box and scaled by the user size, keeping its bottom edge and horizontal centre.
     */
    static final class DvbStyle implements SubtitleParser {
        private final SubtitleParser base;

        DvbStyle(SubtitleParser base) { this.base = base; }

        @Override public void parse(byte[] data, int offset, int length, OutputOptions options, Consumer<CuesWithTiming> output) {
            base.parse(data, offset, length, options, c -> {
                List<Cue> cues = new ArrayList<>(c.cues.size());
                for (Cue cue : c.cues) cues.add(restyle(cue));
                output.accept(new CuesWithTiming(cues, c.startTimeUs, c.durationUs));
            });
        }

        @Override public int getCueReplacementBehavior() { return base.getCueReplacementBehavior(); }

        @Override public void reset() { base.reset(); }

        static Cue restyle(Cue cue) {
            Bitmap b = cue.bitmap;
            if (b == null || cue.size == Cue.DIMEN_UNSET || cue.bitmapHeight == Cue.DIMEN_UNSET
                    || cue.position == Cue.DIMEN_UNSET || cue.line == Cue.DIMEN_UNSET) return cue;
            int w = b.getWidth(), h = b.getHeight();
            int[] px = new int[w * h];
            b.getPixels(px, 0, w, 0, 0, w, h);
            int x0 = w, y0 = h, x1 = -1, y1 = -1;
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    if ((px[y * w + x] >>> 24) > 0x20) {
                        if (x < x0) x0 = x;
                        if (x > x1) x1 = x;
                        if (y < y0) y0 = y;
                        if (y > y1) y1 = y;
                    }
                }
            }
            if (x1 < 0) return cue;
            int cw = x1 - x0 + 1, ch = y1 - y0 + 1;
            int pad = Math.max(4, ch / 8);
            // I turn broadcaster colours white: I stretch the brightness so the brightest text is white,
            // dark outlines stay black, everything sits on an opaque black box.
            int max = 1;
            for (int y = y0; y <= y1; y++) {
                for (int x = x0; x <= x1; x++) {
                    int c = px[y * w + x];
                    if ((c >>> 24) > 0x80) max = Math.max(max, Math.max((c >> 16) & 0xFF, Math.max((c >> 8) & 0xFF, c & 0xFF)));
                }
            }
            int ow = cw + 2 * pad, oh = ch + 2 * pad;
            int[] op = new int[ow * oh];
            java.util.Arrays.fill(op, 0xFF000000);
            for (int y = 0; y < ch; y++) {
                for (int x = 0; x < cw; x++) {
                    int c = px[(y0 + y) * w + x0 + x];
                    int a = c >>> 24;
                    int v = Math.max((c >> 16) & 0xFF, Math.max((c >> 8) & 0xFF, c & 0xFF));
                    int g = Math.min(255, v * 255 / max) * a / 255;
                    op[(pad + y) * ow + pad + x] = 0xFF000000 | (g << 16) | (g << 8) | g;
                }
            }
            Bitmap out = Bitmap.createBitmap(op, ow, oh, Bitmap.Config.ARGB_8888);

            float fx = cue.size / w, fy = cue.bitmapHeight / h;
            float left = cue.position + (x0 - pad) * fx, top = cue.line + (y0 - pad) * fy;
            float width = out.getWidth() * fx, height = out.getHeight() * fy;
            float s = sizeScale;
            float centre = left + width / 2, bottom = Math.min(top + height, 0.98f);
            width *= s;
            height *= s;
            left = Math.max(0f, Math.min(1f - width, centre - width / 2));
            top = Math.max(0f, bottom - height);
            return new Cue.Builder()
                    .setBitmap(out)
                    .setPosition(left)
                    .setPositionAnchor(Cue.ANCHOR_TYPE_START)
                    .setLine(top, Cue.LINE_TYPE_FRACTION)
                    .setLineAnchor(Cue.ANCHOR_TYPE_START)
                    .setSize(width)
                    .setBitmapHeight(height)
                    .build();
        }
    }

    // National option subsets: characters at 0x23 0x24 0x40 0x5B 0x5C 0x5D 0x5E 0x5F 0x60 0x7B 0x7C 0x7D 0x7E.
    static final int[] NOS_POS = {0x23, 0x24, 0x40, 0x5B, 0x5C, 0x5D, 0x5E, 0x5F, 0x60, 0x7B, 0x7C, 0x7D, 0x7E};
    static final String[] NOS = {
            "£$@←½→↑#—¼‖¾÷",   // 0 English
            "#$§ÄÖÜ^_°äöüß",   // 1 German
            "#¤ÉÄÖÅÜ_éäöåü",   // 2 Swedish / Finnish / Hungarian
            "£$é°ç→↑#ùàòèì",   // 3 Italian
            "éïàëêùî#èâôûç",   // 4 French
            "ç$¡áéíóú¿üñèà",   // 5 Portuguese / Spanish
            "#ůčťžýířéáěúš",   // 6 Czech / Slovak
            "#ńąƵŚŁćóężśłź",   // 7 Polish (used when the track language is Polish)
    };

    static int reverse(int b) {
        b = ((b & 0xF0) >> 4) | ((b & 0x0F) << 4);
        b = ((b & 0xCC) >> 2) | ((b & 0x33) << 2);
        b = ((b & 0xAA) >> 1) | ((b & 0x55) << 1);
        return b & 0xFF;
    }

    /** Hamming 8/4: data bits are 1, 3, 5, 7 (no error correction needed for display). */
    static int ham(int b) {
        return ((b >> 1) & 1) | (((b >> 3) & 1) << 1) | (((b >> 5) & 1) << 2) | (((b >> 7) & 1) << 3);
    }

    /** Collects one teletext page and outputs its text every time it changes. */
    static final class Parser implements SubtitleParser {
        private final int magazine, pageNum; // pageNum = tens * 16 + units
        /** Subset to use when the page header says "English" (0): many broadcasters leave it unset. */
        private final int langNos;
        private boolean rowsThisCycle;
        private final int[][] rows = new int[24][40];
        private boolean receiving, changed;
        /** The page is a subtitle page (C6): like a TV, only text inside start/end box is shown. */
        private boolean subtitleMode;
        /** "Erase page" arrived; the subtitle is taken down unless new rows follow within a few packets. */
        private boolean erasePending;
        private int pesSinceErase;
        private int nos;
        private String shown = "";
        private final int[] pkt = new int[42];

        Parser(int page, String lang) {
            int m = (page >> 8) & 7;
            magazine = m == 0 ? 8 : m;
            pageNum = page & 0xFF;
            String l = lang == null ? "" : lang.toLowerCase(java.util.Locale.ROOT);
            langNos = l.startsWith("pl") ? 7
                    : l.startsWith("sv") || l.startsWith("sw") || l.startsWith("fi") || l.startsWith("no")
                    || l.startsWith("nb") || l.startsWith("da") ? 2
                    : l.startsWith("de") || l.startsWith("ger") ? 1 : 0;
            clear();
        }

        private void clear() {
            for (int[] r : rows) java.util.Arrays.fill(r, 0x20);
        }

        @Override public int getCueReplacementBehavior() { return Format.CUE_REPLACEMENT_BEHAVIOR_REPLACE; }

        @Override public void reset() {
            clear();
            receiving = false;
            rowsThisCycle = false;
            erasePending = false;
            shown = "";
        }

        @Override
        public void parse(byte[] d, int offset, int length, OutputOptions options, Consumer<CuesWithTiming> output) {
            int end = offset + length, i = offset;
            if (i < end) i++; // data_identifier (0x10..0x1F)
            changed = false;
            while (i + 2 <= end) {
                int id = d[i] & 0xFF, len = d[i + 1] & 0xFF;
                if ((id == 0x02 || id == 0x03) && len == 0x2C && i + 2 + len <= end) {
                    for (int k = 0; k < 42; k++) pkt[k] = reverse(d[i + 4 + k] & 0xFF);
                    packet();
                }
                i += 2 + len;
            }
            // An erase without new rows (e.g. TVP sends just "erase page 777") takes the subtitle down.
            // I wait a few packets (~0.2 s) first to avoid a blink when the rows come right after the erase.
            if (erasePending && ++pesSinceErase >= 5) {
                erasePending = false;
                changed = true;
            }
            if (!changed) return;
            CharSequence text = render();
            String plain = text.toString();
            if (plain.equals(shown)) return;
            shown = plain;
            List<Cue> cues = plain.isEmpty() ? Collections.emptyList()
                    : Collections.singletonList(new Cue.Builder().setText(text).build());
            output.accept(new CuesWithTiming(cues, C.TIME_UNSET, C.TIME_UNSET));
        }

        private void packet() {
            int a = ham(pkt[0]), b = ham(pkt[1]);
            int mag = a & 7;
            if (mag == 0) mag = 8;
            int y = (a >> 3) | (b << 1);
            if (y == 0) {
                int units = ham(pkt[2]), tens = ham(pkt[3]);
                boolean serial = (ham(pkt[9]) & 1) != 0;
                if (mag == magazine && ((tens << 4) | units) == pageNum) {
                    boolean erase = (ham(pkt[5]) & 0x8) != 0;
                    // C12..C14 (C12 is the most significant bit in the EN 300 706 table).
                    int v = (ham(pkt[9]) >> 1) & 7;
                    nos = ((v & 1) << 2) | (v & 2) | ((v & 4) >> 2);
                    // A whole cycle without rows means the subtitle is gone; I clear only then to avoid flicker
                    // when the broadcaster repeats "erase page" right before resending the same rows.
                    if (receiving && !rowsThisCycle) changed = true;
                    receiving = true;
                    rowsThisCycle = false;
                    subtitleMode = (ham(pkt[7]) & 0x8) != 0;
                    if (erase) {
                        clear();
                        erasePending = true;
                        pesSinceErase = 0;
                    }
                } else if (serial || mag == magazine) {
                    receiving = false;
                }
            } else if (y <= 23 && receiving && mag == magazine) {
                int[] row = rows[y];
                for (int k = 0; k < 40; k++) row[k] = pkt[2 + k] & 0x7F;
                rowsThisCycle = true;
                changed = true;
                erasePending = false;
            }
        }

        private char glyph(int c) {
            for (int k = 0; k < NOS_POS.length; k++) {
                if (NOS_POS[k] == c) {
                    String set = NOS[nos == 0 ? langNos : nos];
                    return set.charAt(k);
                }
            }
            return c == 0x7F ? ' ' : (char) c;
        }

        /**
         * Text of rows 1..23. On subtitle pages only boxed text counts (start box … end box), as on a TV;
         * I drop colours: subtitles are always white on black.
         */
        private CharSequence render() {
            SpannableStringBuilder sb = new SpannableStringBuilder();
            for (int y = 1; y < 24; y++) {
                int[] r = rows[y];
                boolean hasBox = false;
                for (int c : r) if (c == 0x0B) { hasBox = true; break; }
                boolean boxedOnly = subtitleMode || hasBox;
                boolean inBox = !boxedOnly;
                boolean mosaic = false;
                SpannableStringBuilder line = new SpannableStringBuilder();
                for (int c : r) {
                    if (c < 0x20) {
                        if (c <= 0x07) mosaic = false;
                        else if (c >= 0x10 && c <= 0x17) mosaic = true;
                        else if (c == 0x0B) inBox = true;
                        else if (c == 0x0A) inBox = !boxedOnly;
                        if (inBox && line.length() > 0) line.append(' ');
                        continue;
                    }
                    if (!inBox) continue;
                    if (mosaic) { line.append(' '); continue; } // block graphics are not text
                    line.append(glyph(c));
                }
                // trim
                int s = 0, e = line.length();
                while (s < e && line.charAt(s) == ' ') s++;
                while (e > s && line.charAt(e - 1) == ' ') e--;
                if (s == e) continue;
                if (sb.length() > 0) sb.append('\n');
                sb.append(line.subSequence(s, e));
            }
            return sb;
        }
    }
}
