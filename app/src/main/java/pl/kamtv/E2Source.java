package pl.kamtv;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Enigma2 OpenWebif (works with any OpenATV / OpenPLi image). */
public class E2Source extends Source {
    public E2Source(Profile p) { super(p); }

    @Override protected String pingPath() { return "/api/powerstate"; }

    @Override public String about() throws Exception {
        JSONObject info = new JSONObject(api("/api/about", 6000)).optJSONObject("info");
        if (info == null) return "Enigma2";
        return (info.optString("brand") + " " + info.optString("model")).trim()
                + " · " + info.optString("imagedistro") + " " + info.optString("imagever");
    }

    /** One tuner as /api/about shows it: what the box TV, a recording and a stream use it for ("" = nothing). */
    static final class Tuner {
        String name, live, rec, stream;
        boolean free() { return live.isEmpty() && rec.isEmpty() && stream.isEmpty(); }
        @Override public String toString() {
            StringBuilder s = new StringBuilder(name).append(": ");
            if (!live.isEmpty()) s.append("telewizor – ").append(live);
            if (!rec.isEmpty()) s.append(live.isEmpty() ? "" : ", ").append("nagrywanie – ").append(rec);
            if (!stream.isEmpty()) s.append(live.isEmpty() && rec.isEmpty() ? "" : ", ").append("stream – ").append(stream);
            if (free()) s.append("wolny");
            return s.toString();
        }
    }

    List<Tuner> tunerList() throws Exception {
        return tunerList(new JSONObject(api("/api/about", 6000)).optJSONObject("info"));
    }

    private static List<Tuner> tunerList(JSONObject info) throws Exception {
        List<Tuner> out = new ArrayList<>();
        JSONArray a = info == null ? null : info.optJSONArray("tuners");
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            Tuner t = new Tuner();
            t.name = o.optString("name", "Tuner " + (char) ('A' + i));
            t.live = what(o.optString("live"));
            t.rec = what(o.optString("rec"));
            t.stream = what(o.optString("stream"));
            out.add(t);
        }
        return out;
    }

    /** One line per tuner, e.g. "Tuner A: telewizor – Zero", "Tuner B: wolny". */
    public List<String> tuners() throws Exception {
        List<String> out = new ArrayList<>();
        for (Tuner t : tunerList()) out.add(t.toString());
        return out;
    }

    /** OpenWebif writes "13.0° E / Channel": I keep only the channel name. */
    private static String what(String s) {
        if (s == null) return "";
        int i = s.lastIndexOf(" / ");
        return (i >= 0 ? s.substring(i + 3) : s).trim();
    }

    // ---------------------------------------------------------------- busy tuner

    /** The channel I zapped the box to last, per box address; kept across app restarts (see init). */
    private static SharedPreferences zapStore;

    /** MainActivity hands me a place to remember my last zap, so a restart does not look like "someone watches". */
    public static void init(SharedPreferences store) { zapStore = store; }

    private void rememberZap(String ref) {
        try { if (zapStore != null) zapStore.edit().putString(host(), ref).apply(); } catch (IOException ignored) { }
    }

    private String lastZap() {
        try { return zapStore == null ? "" : zapStore.getString(host(), ""); } catch (IOException e) { return ""; }
    }

    /** Why a channel cannot start now; canZap = a zap would get it (TV or recording), not another device's stream. */
    public static final class Busy {
        public final String text;
        public final boolean canZap;
        /** The tuner is held by my own previous stream, which the box is still closing: just try again. */
        public final boolean own;
        Busy(String text, boolean canZap) { this(text, canZap, false); }
        Busy(String text, boolean canZap, boolean own) { this.text = text; this.canZap = canZap; this.own = own; }
    }

    /** This device's own addresses, to tell my streams in /api/about from other devices'. */
    private static java.util.Set<String> ownIps() {
        java.util.Set<String> out = new java.util.HashSet<>();
        try {
            for (java.net.NetworkInterface n : Collections.list(java.net.NetworkInterface.getNetworkInterfaces()))
                for (java.net.InetAddress a : Collections.list(n.getInetAddresses())) {
                    String ip = a.getHostAddress();
                    int pct = ip.indexOf('%');
                    out.add((pct >= 0 ? ip.substring(0, pct) : ip).toLowerCase());
                }
        } catch (Exception ignored) { }
        return out;
    }

    private static String plainIp(String ip) {
        ip = ip == null ? "" : ip.trim().toLowerCase();
        return ip.startsWith("::ffff:") ? ip.substring(7) : ip;
    }

    private static boolean sameRef(String a, String b) {
        if (a == null || b == null) return false;
        String x = a.trim().toLowerCase(), y = b.trim().toLowerCase();
        while (x.endsWith(":")) x = x.substring(0, x.length() - 1);
        while (y.endsWith(":")) y = y.substring(0, y.length() - 1);
        return !x.isEmpty() && x.equals(y);
    }

    /**
     * Before zapping: is the box in use for something a zap would spoil? A recording when no other tuner is
     * left, or someone watching TV on the box (awake and on a channel I did not put there). null = zap freely.
     */
    public Busy busyBeforeZap(Channel c) {
        try {
            JSONObject s = new JSONObject(api("/api/statusinfo", 3000));
            if ("true".equalsIgnoreCase(s.optString("isRecording"))) {
                List<Tuner> t = tunerList();
                boolean free = false;
                StringBuilder rec = new StringBuilder();
                for (Tuner x : t) {
                    if (x.rec.isEmpty()) free = true;
                    else rec.append(rec.length() == 0 ? "" : "; ").append(x);
                }
                if (!free || t.size() <= 1) return new Busy("Tuner dekodera jest zajęty przez nagrywanie (" + rec + ")", true);
            }
            boolean standby = "true".equalsIgnoreCase(s.optString("inStandby"));
            String cur = s.optString("currservice_serviceref");
            if (!standby && !cur.isEmpty() && !sameRef(cur, c.sref) && !sameRef(cur, lastZap())) {
                String live = s.optString("currservice_station", s.optString("currservice_name"));
                for (Tuner x : tunerList()) if (!x.live.isEmpty()) { live = x.toString(); break; }
                return new Busy("Tuner dekodera jest zajęty (" + live + ")", true);
            }
        } catch (Exception ignored) { }   // a box that does not answer this must still play
        return null;
    }

    /**
     * Without zapping the stream did not start: asks the box whether it refused the channel for lack of a
     * free tuner. Returns the message for the question, null when that is not the reason.
     */
    public Busy busyNoTuner(Channel c) {
        try {
            testStream(c);
            return null;
        } catch (NoTunerException e) {
            try {
                JSONObject info = new JSONObject(api("/api/about", 6000)).optJSONObject("info");
                List<Tuner> t = tunerList(info);
                // Streams from this device: my previous channel, which Enigma2 frees a moment after I close it.
                JSONArray st = info == null ? null : info.optJSONArray("streams");
                if (st != null && st.length() > 0) {
                    java.util.Set<String> mine = ownIps();
                    for (int i = 0; i < st.length(); i++)
                        if (mine.contains(plainIp(st.getJSONObject(i).optString("ip"))))
                            return new Busy("Poprzedni kanał jeszcze się zamyka", false, true);
                }
                StringBuilder rec = new StringBuilder(), used = new StringBuilder();
                boolean live = false;
                for (Tuner x : t) {
                    if (!x.rec.isEmpty()) rec.append(rec.length() == 0 ? "" : "; ").append(x);
                    if (!x.free()) used.append(used.length() == 0 ? "" : "; ").append(x);
                    if (!x.live.isEmpty()) live = true;
                }
                if (rec.length() > 0) return new Busy("Tuner dekodera jest zajęty przez nagrywanie (" + rec + ")", true);
                if (live || used.length() == 0) return new Busy("Tuner dekodera jest zajęty" + (used.length() > 0 ? " (" + used + ")" : ""), true);
                // Only other devices' streams hold the tuners: Enigma2 does not take a tuner from them, a zap won't help.
                return new Busy("Tuner dekodera jest zajęty przez inne urządzenie (" + used + ")", false);
            } catch (Exception x) {
                return new Busy("Tuner dekodera jest zajęty", true);
            }
        } catch (Exception e) {
            return null;
        }
    }

    /** One zap on the user's request (the profile itself does not zap). */
    public void zapOnce(Channel c) throws IOException {
        api("/api/zap?sRef=" + enc(c.sref), 4000);
        rememberZap(c.sref);
    }

    @Override public List<String[]> groups() throws Exception {
        JSONArray a = new JSONObject(api("/api/getservices", 8000)).getJSONArray("services");
        List<String[]> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            out.add(new String[]{o.optString("servicereference"), o.optString("servicename")});
        }
        return out;
    }

    @Override public List<Channel> channels() throws Exception {
        List<Channel> out = new ArrayList<>();
        for (String[] b : p.bouquets) {
            JSONArray a = new JSONObject(api("/api/getservices?picon=1&sRef=" + enc(b[0]), 15000)).getJSONArray("services");
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                String ref = o.optString("servicereference");
                if (ref.isEmpty() || ref.startsWith("1:64:") || ref.startsWith("1:7:") || ref.startsWith("1:320:")) continue;
                Channel c = new Channel();
                c.num = out.size() + 1;
                c.sref = ref;
                c.name = o.optString("servicename");
                c.picon = o.optString("picon", null);
                c.url = linkOf(ref);
                if (c.url != null && c.picon != null && c.picon.endsWith("default_picon.png")) c.picon = null;
                c.groups.add(b[0]);
                out.add(c);
            }
        }
        return out;
    }

    @Override
    public void nowNext(List<Channel> channels, Map<String, Channel.Epg> now, Map<String, Channel.Epg> next) {
        for (String[] b : p.bouquets) {
            try { bouquetEpg(b[0], "/api/epgnow?bRef=", now); } catch (Exception ignored) { }
            try { bouquetEpg(b[0], "/api/epgnext?bRef=", next); } catch (Exception ignored) { }
        }
    }

    private void bouquetEpg(String bRef, String path, Map<String, Channel.Epg> out) throws Exception {
        JSONArray a = new JSONObject(api(path + enc(bRef), 15000)).getJSONArray("events");
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            Channel.Epg e = event(o);
            if (e != null) out.put(o.optString("sref"), e);
        }
    }

    private static Channel.Epg event(JSONObject o) {
        Channel.Epg e = new Channel.Epg();
        e.title = unescape(o.optString("title")).trim();
        e.begin = o.optLong("begin_timestamp", 0);
        e.duration = o.optInt("duration_sec", 0);
        e.desc = joinDesc(unescape(o.optString("shortdesc")), unescape(o.optString("longdesc")));
        e.id = o.optInt("id", 0);
        if (e.title.isEmpty() || "N/A".equals(e.title) || e.begin <= 0) return null;
        return e;
    }

    @Override public List<Channel.Epg> events(Channel c, long from, int minutes) throws Exception {
        // OpenWebif: time = start (unix), endTime = length in minutes.
        JSONArray a = new JSONObject(api("/api/epgservice?sRef=" + enc(c.sref) + "&time=" + from + "&endTime=" + minutes, 10000))
                .getJSONArray("events");
        List<Channel.Epg> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            Channel.Epg e = event(a.getJSONObject(i));
            if (e != null) out.add(e);
        }
        return out;
    }

    /**
     * A bouquet entry that is a web link (IPTV added with DreamEdit, XStreamity, e2m3u2bouquet…), e.g.
     * "4097:0:1:0:0:0:0:0:0:0:https%3a//host/x.m3u8:Name". Enigma2 gives such a channel nothing on port 8001,
     * so I play the link myself. The service type (1, 4097, 5001, 5002, 8193…) does not matter.
     */
    static String linkOf(String ref) {
        String[] f = ref.split(":", 12);
        if (f.length < 11) return null;
        String u = f[10].replace("%3a", ":").replace("%3A", ":");
        String l = u.toLowerCase(java.util.Locale.ROOT);
        return l.startsWith("http://") || l.startsWith("https://") || l.startsWith("rtsp://") ? u : null;
    }

    /** The link channel playing now (its headers are not the box's) and its type. */
    private volatile Channel link;
    private volatile String linkMime;

    @Override public String prepareStream(Channel c) throws IOException {
        link = c.url != null ? c : null;
        linkMime = null;
        if (c.file != null) return recordingUrl(c);   // a recording on the box's disk: no zap, no tuner
        if (c.url != null) {   // straight from the web: no zap, no tuner
            linkMime = IptvSource.mimeOf(c);
            return c.url;
        }
        noTranscoding = false;
        fallback8002 = false;
        String u = null;
        if (p.transcode) {
            u = transcodedLink(c);
            if (u == null) {   // an old OpenWebif without the link: I try port 8002 like before
                fallback8002 = true;
                return "http://" + host() + ":" + p.effectiveStreamPort() + "/" + c.sref;
            }
            if (portOf(u) == 8002) return u;   // the box's encoder on port 8002 tunes by itself, no zap
        }
        // The normal stream and the HiSilicon way (port 8001 with parameters) both take the tuner, so I zap first.
        if (p.zap) {
            try { api("/api/zap?sRef=" + enc(c.sref), 4000); rememberZap(c.sref); } catch (IOException ignored) { }
        }
        return u != null ? u : "http://" + host() + ":" + p.streamPort + "/" + c.sref;
    }

    /** Set by prepareStream: the box gave a plain link, so it has no transcoding (I play the normal stream). */
    volatile boolean noTranscoding;
    /** Set by prepareStream: OpenWebif gave no link, so I fell back to port 8002. */
    private volatile boolean fallback8002;

    /**
     * I ask OpenWebif for the same link a phone gets (device=phone) and play it unchanged: the box itself chooses the
     * port (8002 on Broadcom, 8001 on HiSilicon such as Zgemma), the separator ("?" on OpenATV, "&" on OpenPLi) and
     * the quality set in OpenWebif → Transcoding (H.264/H.265, size, bitrate). I only drop the login from the link
     * (user:password@ or -sid:…@) and put our host in, because I send the login in a header like for every stream.
     * Returns null when OpenWebif has no such link.
     */
    private String transcodedLink(Channel c) {
        String m3u;
        try { m3u = api("/web/stream.m3u?ref=" + enc(c.sref) + "&device=phone", 4000); } catch (IOException e) { return null; }
        for (String line : m3u.split("\n")) {
            line = line.trim();
            int s = line.indexOf("://");
            if (s < 0 || !line.toLowerCase(java.util.Locale.ROOT).startsWith("http")) continue;
            int slash = line.indexOf('/', s + 3);
            if (slash < 0) continue;
            String authority = line.substring(s + 3, slash), rest = line.substring(slash);
            int at = authority.lastIndexOf('@');
            if (at >= 0) authority = authority.substring(at + 1);
            int colon = authority.lastIndexOf(':');
            int port = 80;
            if (colon >= 0) {
                try { port = Integer.parseInt(authority.substring(colon + 1)); } catch (NumberFormatException e) { continue; }
            }
            try {
                String u = line.substring(0, s + 3) + host() + ":" + port + rest;
                noTranscoding = port == p.streamPort && rest.indexOf('?') < 0;
                return u;
            } catch (IOException e) { return null; }
        }
        return null;
    }

    private static int portOf(String url) {
        int s = url.indexOf("://"), slash = url.indexOf('/', s + 3), colon = url.lastIndexOf(':', slash);
        try { return colon > s ? Integer.parseInt(url.substring(colon + 1, slash)) : 80; } catch (Exception e) { return 80; }
    }

    /** A box without transcoding has nothing on port 8002: say so instead of a bare connection error. */
    @Override public void testStream(Channel ch) throws IOException {
        try {
            super.testStream(ch);
        } catch (java.net.ConnectException e) {
            if (p.transcode && fallback8002) throw new IOException("Dekoder nie przyjmuje połączeń na porcie 8002 – nie ma transkodowania albo jest wyłączone (OpenWebif → Transcoding).");
            throw e;
        }
    }

    @Override public String streamMime() { return link != null ? linkMime : null; }

    @Override public Map<String, String> streamHeaders() {
        if (link != null) return Collections.emptyMap();   // the box's password never goes to another server
        String b = auth.basic();
        return b == null ? Collections.emptyMap() : Collections.singletonMap("Authorization", b);
    }

    // ---------------------------------------------------------------- timers and recordings (all on the box)

    /** A timer as the box keeps it: a recording or a zap (watch) of one channel. */
    public static class Timer {
        public String sref, channel, title, desc;
        public long begin, end, eventBegin;
        public int eit, state;
        public boolean zap, disabled;
        /** The file the box writes to (empty while it has not started writing). */
        public String file = "";
        /** Waiting 0, about to start 1, running 2, done 3. */
        public boolean running() { return state == 2; }
        /** Running and really writing a file: without a disk the box shows "running" for a few seconds, with no file. */
        public boolean recording() { return state == 2 && !zap && !file.isEmpty(); }
    }

    /** The box's timers that have not ended yet (done ones are dropped). */
    public List<Timer> timers() throws Exception {
        JSONArray a = new JSONObject(api("/api/timerlist", 8000)).optJSONArray("timers");
        List<Timer> out = new ArrayList<>();
        long now = System.currentTimeMillis() / 1000;
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            Timer t = new Timer();
            t.sref = o.optString("serviceref");
            t.channel = unescape(o.optString("servicename"));
            t.title = unescape(o.optString("name")).trim();
            t.desc = unescape(o.optString("descriptionextended", o.optString("description"))).replace("&#x27;", "'").trim();
            t.begin = o.optLong("begin");
            t.end = o.optLong("end");
            t.eit = o.optInt("eit", 0);
            t.eventBegin = o.optLong("eventbegin", 0);
            t.state = o.optInt("state", 0);
            t.zap = o.optInt("justplay", 0) == 1;
            t.disabled = o.optInt("disabled", 0) == 1;
            t.file = fileOf(o);
            if (t.state >= 3 || t.end <= now || t.disabled) continue;
            if (t.title.startsWith(TS_NAME)) continue;   // my timeshift recordings are not the user's timers
            out.add(t);
        }
        Collections.sort(out, (x, y) -> Long.compare(x.begin, y.begin));
        return out;
    }

    private static String fileOf(JSONObject o) {
        String f = o.isNull("filename") ? "" : o.optString("filename", "").trim();
        return "None".equals(f) || "null".equals(f) ? "" : f;
    }

    /** Before a recording: is there a disk for the box's recordings folder? */
    public static final class Storage {
        /** Not null: the box cannot record there (said in Polish). */
        public String error;
        /** Not null: little free space left, e.g. "0.6 GB" (the user decides). */
        public String low;
    }

    /**
     * Enigma takes a timer even with no disk: it notices only when the recording should start, shows "running"
     * for a few seconds and gives up without a file. So I look first: the disks and network shares the box has
     * mounted, and whether its recordings folder lies on one of them. When I cannot tell, I do not stop anyone.
     */
    public Storage storage() {
        Storage s = new Storage();
        try {
            JSONObject info = new JSONObject(api("/api/about", 8000)).optJSONObject("info");
            if (info == null || !info.has("hdd")) return s;   // an old OpenWebif: I cannot tell
            JSONArray hdd = info.optJSONArray("hdd"), shares = info.optJSONArray("shares");
            int nHdd = hdd == null ? 0 : hdd.length(), nShares = shares == null ? 0 : shares.length();
            String dir = "";
            try { dir = new JSONObject(api("/api/getlocations", 8000)).optString("default", ""); } catch (Exception ignored) { }
            if (nHdd == 0 && nShares == 0) {
                s.error = "Brak dysku w dekoderze – nie ma gdzie nagrywać.";
                return s;
            }
            if (dir.isEmpty()) return s;
            String d = dir.endsWith("/") ? dir : dir + "/";
            for (int i = 0; i < nHdd; i++) {
                JSONObject h = hdd.getJSONObject(i);
                String m = h.optString("mount", "");
                if (m.isEmpty()) continue;
                if (!m.endsWith("/")) m += "/";
                if (!d.startsWith(m)) continue;
                double gb = gigabytes(h.optString("free", ""));
                if (gb >= 0 && gb < 1) s.low = h.optString("free", "");
                return s;
            }
            // Not on a local disk: on a network share it may be fine (I cannot tell which); with none it is not.
            if (nShares == 0) s.error = "Folder nagrań dekodera (" + dir + ") nie jest na żadnym dysku – nie ma gdzie nagrywać.";
        } catch (Exception ignored) {
            // the box did not answer: the timer itself will tell
        }
        return s;
    }

    /** "56.3 GB", "512 MB", "1.2 TB" (also with a comma) in GB; -1 when I cannot read it. */
    static double gigabytes(String v) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("([0-9]+(?:[.,][0-9]+)?)\\s*([KMGT])B", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(v == null ? "" : v);
        if (!m.find()) return -1;
        double n = Double.parseDouble(m.group(1).replace(',', '.'));
        switch (Character.toUpperCase(m.group(2).charAt(0))) {
            case 'K': return n / 1024 / 1024;
            case 'M': return n / 1024;
            case 'T': return n * 1024;
            default: return n;
        }
    }

    /**
     * Some seconds after starting a recording of a programme that is on now: did the box really start writing?
     * 1 yes, -1 no (it gave up or is still retrying long after the start), 0 I cannot tell (not found, no answer).
     */
    public int recordingStarted(Channel c, long eventBegin, long addedAt) {
        try {
            JSONArray a = new JSONObject(api("/api/timerlist", 8000)).optJSONArray("timers");
            long now = System.currentTimeMillis() / 1000;
            String k = c.sref.endsWith(":") ? c.sref : c.sref + ":";
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                String r = o.optString("serviceref");
                if (!(r.endsWith(":") ? r : r + ":").equalsIgnoreCase(k)) continue;
                long eb = o.optLong("eventbegin", 0);
                boolean mine = eb != 0 ? eb == eventBegin : o.optLong("begin") <= eventBegin && o.optLong("end") > eventBegin;
                if (!mine || o.optInt("justplay", 0) == 1) continue;
                int st = o.optInt("state", 0);
                boolean file = !fileOf(o).isEmpty();
                if (file) return 1;                  // writing (or wrote) a file
                if (st >= 3) return -1;              // ended at once, nothing written
                return now - addedAt > 40 ? -1 : 0;  // still no file long after the start (OpenPLi keeps retrying)
            }
        } catch (Exception ignored) { }
        return 0;
    }

    /**
     * A timer for one guide event, made by the box itself: its own margins, its own folder for recordings.
     * For an event already running the recording starts at once. Throws with the box's own message on refusal.
     */
    public void addTimer(Channel c, Channel.Epg e, boolean zap) throws Exception {
        // The box renumbers its events when its guide is refreshed (new data from the broadcaster, an EPG
        // import). A number I read an hour ago may be gone, so I ask for the event at that time once more.
        int fresh = currentEventId(c, e);
        if (fresh == 0) throw new IOException("Program w przewodniku dekodera się zmienił – otwórz przewodnik jeszcze raz i spróbuj ponownie.");
        e.id = fresh;
        JSONObject r = new JSONObject(api("/api/timeraddbyeventid?sRef=" + enc(c.sref) + "&eventid=" + e.id
                + "&justplay=" + (zap ? 1 : 0), 8000));
        if (!r.optBoolean("result", false)) throw new IOException(boxMessage(r.optString("message")));
    }

    /** The box's own number of the event on this channel that starts when mine does (0: it has none now). */
    private int currentEventId(Channel c, Channel.Epg e) {
        try {
            JSONArray a = new JSONObject(api("/api/epgservice?sRef=" + enc(c.sref) + "&time=" + (e.begin + 1) + "&endTime=1", 8000))
                    .getJSONArray("events");
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                if (o.optLong("begin_timestamp") == e.begin && o.optInt("id", 0) != 0) return o.optInt("id");
            }
        } catch (Exception ignored) {
            return e.id;   // could not ask: the old number is still the best guess
        }
        return 0;
    }

    public void deleteTimer(Timer t) throws Exception {
        JSONObject r = new JSONObject(api("/api/timerdelete?sRef=" + enc(t.sref) + "&begin=" + t.begin + "&end=" + t.end, 8000));
        if (!r.optBoolean("result", false)) throw new IOException(boxMessage(r.optString("message")));
    }

    /** Deletes a recording from the box's disk (the box removes its side files too). */
    public void deleteRecording(String path) throws Exception {
        JSONObject r = new JSONObject(api("/api/moviedelete?sRef=" + enc("1:0:0:0:0:0:0:0:0:0:" + path), 15000));
        if (!r.optBoolean("result", false)) throw new IOException(boxMessage(r.optString("message")));
    }

    // ---------------------------------------------------------------- timeshift

    /** Timeshift recordings are named "KTV timeshift <device>", so every device cleans up only its own. */
    static final String TS_NAME = "KTV timeshift";

    /** A timeshift recording running on the box: its timer and the file it writes. */
    public static final class TsRec {
        public String sref, file, name, dir;
        public long begin, end;
        /** When the box started writing (elapsedRealtime, ms). */
        public long startedMs;
    }

    /** The box's own timeshift settings, which I follow. */
    public static final class TsConfig {
        public String dir;
        /** Seconds on a channel before timeshift starts (the box's "start delay"; 0 = not set). */
        public int delay;
        /** Not null: timeshift is not set up on the box (said in Polish). */
        public String error;
    }

    /**
     * The box's timeshift folder and start delay: OpenATV keeps the folder in config.timeshift.path
     * (/media/hdd/timeshift), OpenPLi in config.usage.timeshift_path (the disk itself). The folder must lie on
     * a disk the box has mounted, otherwise timeshift is not set up there.
     */
    public TsConfig tsConfig() {
        TsConfig t = new TsConfig();
        for (String sec : new String[]{"Timeshift", "Usage"}) {
            try {
                JSONArray a = new JSONObject(api("/api/config/" + sec, 6000)).optJSONArray("configs");
                for (int i = 0; a != null && i < a.length(); i++) {
                    JSONObject c = a.getJSONObject(i);
                    String path = c.optString("path");
                    JSONObject d = c.optJSONObject("data");
                    String v = d == null ? "" : d.optString("current");
                    if ((path.equals("config.timeshift.path") || path.equals("config.usage.timeshift_path")) && v.startsWith("/") && t.dir == null)
                        t.dir = dir(v);
                    if ((path.equals("config.timeshift.startdelay") || path.equals("config.timeshift.startDelay")
                            || path.equals("config.usage.timeshift_start_delay")) && t.delay == 0) {
                        try { t.delay = Integer.parseInt(v.trim()); } catch (Exception ignored) { }
                    }
                }
            } catch (Exception ignored) { }
            if (t.dir != null) break;
        }
        if (t.dir == null) {
            t.error = "W Enigmie nie ustawiono timeshiftu – ustaw ścieżkę zapisu w dekoderze (Menu → Ustawienia → Timeshift).";
            return t;
        }
        try {
            JSONObject info = new JSONObject(api("/api/about", 8000)).optJSONObject("info");
            JSONArray hdd = info == null ? null : info.optJSONArray("hdd");
            if (hdd != null) {
                boolean onDisk = false;
                for (int i = 0; i < hdd.length(); i++) {
                    String m = hdd.getJSONObject(i).optString("mount", "");
                    if (!m.isEmpty() && t.dir.startsWith(m.endsWith("/") ? m : m + "/")) onDisk = true;
                }
                if (hdd.length() == 0) t.error = "Brak dysku w dekoderze – timeshift nie ma gdzie nagrywać.";
                else if (!onDisk) t.error = "Ścieżka timeshiftu w Enigmie (" + t.dir + ") nie jest na dysku dekodera – popraw ją w Menu → Ustawienia → Timeshift.";
            }
        } catch (Exception ignored) { }   // an old OpenWebif: I cannot tell
        return t;
    }

    private String tsDir() {
        TsConfig t = tsConfig();
        return t.dir != null ? t.dir : "/media/hdd/timeshift/";
    }

    /**
     * Starts recording this channel on the box (its own disk, its timeshift folder) and waits until the box
     * writes the file. Null when the box cannot (no disk, no tuner). The timer ends after TS_SPAN unless I
     * extend it (extendTimeshift) while watching: if the app dies, the box stops on its own soon after.
     */
    public TsRec startTimeshift(Channel c, String device, TsData.Alive wanted) throws Exception {
        long now = System.currentTimeMillis() / 1000;
        TsRec r = new TsRec();
        r.sref = c.sref;
        r.begin = now;
        r.end = now + TS_SPAN;
        String name = TS_NAME + " " + device;
        r.name = name;
        r.dir = tsDir();
        JSONObject res = new JSONObject(api("/api/timeradd?sRef=" + enc(c.sref) + "&begin=" + r.begin + "&end=" + r.end
                + "&name=" + enc(name) + "&description=&justplay=0&afterevent=0&disabled=0&autoadjust=0&dirname=" + enc(r.dir), 8000));
        if (!res.optBoolean("result", false)) throw new IOException(boxMessage(res.optString("message")));
        long until = android.os.SystemClock.elapsedRealtime() + 12_000;
        while (android.os.SystemClock.elapsedRealtime() < until) {
            if (!wanted.alive()) { deleteQuietly(r); return null; }   // the channel was changed meanwhile
            JSONArray a = new JSONObject(api("/api/timerlist", 8000)).optJSONArray("timers");
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                if (!name.equals(unescape(o.optString("name")).trim()) || o.optLong("begin") != r.begin) continue;
                String f = fileOf(o);
                if (!f.isEmpty()) {
                    r.file = f.endsWith(".ts") ? f : f + ".ts";
                    r.startedMs = android.os.SystemClock.elapsedRealtime();
                    return r;
                }
                if (o.optInt("state", 0) >= 3) { deleteQuietly(r); return null; }   // gave up (no disk)
            }
            Thread.sleep(700);
        }
        deleteQuietly(r);
        return null;
    }

    /** How long a timeshift timer runs without being extended (s). */
    public static final long TS_SPAN = 15 * 60;

    /**
     * Pushes the end of a running timeshift timer to TS_SPAN from now. I call it every few minutes while the
     * channel is on, so the box keeps recording only as long as somebody watches.
     */
    public boolean extendTimeshift(TsRec r) {
        if (r == null) return false;
        long end = System.currentTimeMillis() / 1000 + TS_SPAN;
        try {
            JSONObject res = new JSONObject(api("/api/timerchange?sRef=" + enc(r.sref) + "&begin=" + r.begin + "&end=" + end
                    + "&name=" + enc(r.name == null ? TS_NAME : r.name) + "&description=&justplay=0&afterevent=0&disabled=0&autoadjust=0"
                    + (r.dir == null ? "" : "&dirname=" + enc(r.dir))
                    + "&channelOld=" + enc(r.sref) + "&beginOld=" + r.begin + "&endOld=" + r.end, 8000));
            if (res.optBoolean("result", false)) { r.end = end; return true; }
            KamLog.i("ts", "timeshift not extended: " + res.optString("message"));
        } catch (Exception e) {
            KamLog.i("ts", "timeshift not extended: " + e.getMessage());
        }
        return false;
    }

    private void deleteQuietly(TsRec r) {
        try { api("/api/timerdelete?sRef=" + enc(r.sref) + "&begin=" + r.begin + "&end=" + r.end, 8000); } catch (Exception ignored) { }
    }

    /**
     * Stops a timeshift recording and waits until the box has really closed it. The file is removed later
     * (removeTimeshiftFile): deleting it at the same moment as the box stops writing and zaps to another
     * channel once froze Enigma.
     */
    public void stopTimeshift(TsRec r) {
        if (r == null) return;
        deleteQuietly(r);
        long until = android.os.SystemClock.elapsedRealtime() + 4000;
        while (android.os.SystemClock.elapsedRealtime() < until) {
            boolean gone = true;
            try {
                JSONArray a = new JSONObject(api("/api/timerlist", 4000)).optJSONArray("timers");
                for (int i = 0; a != null && i < a.length(); i++) {
                    JSONObject o = a.getJSONObject(i);
                    if (o.optLong("begin") == r.begin && r.sref.equals(o.optString("serviceref"))
                            && unescape(o.optString("name")).trim().startsWith(TS_NAME)) {
                        gone = false;
                        r.end = o.optLong("end", r.end);   // the box's own end, should an extension have got lost
                    }
                }
            } catch (Exception e) {
                return;
            }
            if (gone) break;
            deleteQuietly(r);
            try { Thread.sleep(400); } catch (InterruptedException e) { return; }
        }
        try { Thread.sleep(1000); } catch (InterruptedException ignored) { }   // the box closes the file
    }

    /** Removes a stopped timeshift recording's file for good (not into the box's waste bin). */
    public void removeTimeshiftFile(TsRec r) {
        if (r == null || r.file == null) return;
        for (int i = 0; i < 3; i++) {
            try {
                JSONObject res = new JSONObject(api("/api/moviedelete?force=1&sRef=" + enc("1:0:0:0:0:0:0:0:0:0:" + r.file), 15000));
                if (res.optBoolean("result", false)) return;
            } catch (Exception ignored) { }
            try { Thread.sleep(800); } catch (InterruptedException e) { return; }
        }
    }

    /**
     * Leftovers of this device (the app was closed hard, the power went off): its timeshift timers and
     * files are removed. Other devices' timeshift is left alone.
     */
    public void cleanupTimeshift(String device) {
        String name = TS_NAME + " " + device;
        try {
            JSONArray a = new JSONObject(api("/api/timerlist", 8000)).optJSONArray("timers");
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                if (!name.equals(unescape(o.optString("name")).trim())) continue;
                api("/api/timerdelete?sRef=" + enc(o.optString("serviceref")) + "&begin=" + o.optLong("begin") + "&end=" + o.optLong("end"), 8000);
            }
        } catch (Exception ignored) { }
        try {
            JSONArray m = new JSONObject(api("/api/movielist?dirname=" + enc(tsDir()), 15000)).optJSONArray("movies");
            for (int i = 0; m != null && i < m.length(); i++) {
                String f = m.getJSONObject(i).optString("filename");
                if (!f.contains(" - " + name)) continue;
                api("/api/moviedelete?force=1&sRef=" + enc("1:0:0:0:0:0:0:0:0:0:" + f), 15000);
            }
        } catch (Exception ignored) { }
    }

    /** How many bytes of the file the box has written so far (-1: cannot tell). */
    public long fileSize(String path) {
        java.net.HttpURLConnection c = null;
        try {
            c = Net.open(fileUrl(path), auth, 4000);
            c.setRequestProperty("Range", "bytes=0-0");
            String cr = c.getResponseCode() == 206 ? c.getHeaderField("Content-Range") : null;
            if (cr != null && cr.contains("/")) return Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim());
            long n = c.getContentLengthLong();
            return c.getResponseCode() == 200 ? n : -1;
        } catch (Exception e) {
            return -1;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Headers for the box's own files (the box's password, never sent anywhere else). */
    public Map<String, String> fileHeaders() {
        String b = auth.basic();
        return b == null ? Collections.emptyMap() : Collections.singletonMap("Authorization", b);
    }

    /** The box's web address of a file on its disk (byte ranges work, so any point of it can be read). */
    public String fileUrl(String path) throws IOException {
        return base() + "/file?file=" + enc(path).replace("+", "%20");
    }

    /** The box answers in its own language (often English): the usual cases in Polish, the rest as it is. */
    private static String boxMessage(String m) {
        String l = m == null ? "" : m.toLowerCase(java.util.Locale.ROOT);
        if (l.contains("conflict")) return "Konflikt z innym nagraniem na dekoderze (za mało tunerów). " + m;
        if ((l.contains("event") && l.contains("not found")) || l.contains("nie znaleziono id"))
            return "Dekoder nie zna tej audycji w swoim przewodniku (przewodnik się zmienił) – otwórz przewodnik jeszcze raz i spróbuj ponownie.";
        if (l.contains("no ") && (l.contains("hdd") || l.contains("disk") || l.contains("space"))) return "Dekoder nie ma dysku albo miejsca na nagranie. " + m;
        return m == null || m.isEmpty() ? "Dekoder odmówił" : m;
    }

    /** One recording file on the box's disk. */
    public static class Rec {
        public String path, title, channel, desc;
        public long begin, size;
        public int seconds;
    }

    /**
     * Every recording the box has, newest first. The folders come from the box: its recording locations
     * (default, timer, instant, saved locations), its disks, and their subfolders a few levels down (the
     * user may make own folders). The timeshift folder is skipped. Nothing is kept on this device.
     * I ask the box for up to 3 folders at a time, and after each round hand over what I have so far,
     * so the list can show up before the last folder is read.
     */
    public interface RecProgress { void partial(List<Rec> soFar, int foldersDone, int foldersKnown); }

    /** Safety: a list this long is useless anyway, and it must not eat the device's memory. */
    static final int MAX_RECORDINGS = 3000;

    public List<Rec> recordings(RecProgress progress) throws Exception {
        java.util.LinkedHashSet<String> roots = new java.util.LinkedHashSet<>();
        java.util.Set<String> skip = new java.util.HashSet<>();
        try {
            JSONObject l = new JSONObject(api("/api/getlocations", 6000));
            roots.add(dir(l.optString("default")));
            JSONArray a = l.optJSONArray("locations");
            for (int i = 0; a != null && i < a.length(); i++) roots.add(dir(a.optString(i)));
        } catch (Exception ignored) { }
        for (String sec : new String[]{"Recording", "Timeshift"}) {
            try {
                JSONArray a = new JSONObject(api("/api/config/" + sec, 6000)).optJSONArray("configs");
                for (int i = 0; a != null && i < a.length(); i++) {
                    JSONObject c = a.getJSONObject(i);
                    String path = c.optString("path");
                    JSONObject d = c.optJSONObject("data");
                    String v = d == null ? "" : d.optString("current");
                    if (!v.startsWith("/")) continue;
                    if (path.contains("timeshift")) skip.add(dir(v));
                    else if (path.endsWith("_path")) roots.add(dir(v));
                }
            } catch (Exception ignored) { }
        }
        try {
            JSONArray hdd = new JSONObject(api("/api/about", 6000)).optJSONObject("info").optJSONArray("hdd");
            for (int i = 0; hdd != null && i < hdd.length(); i++) {
                String m = hdd.getJSONObject(i).optString("mount");
                if (m.startsWith("/")) roots.add(dir(m));
            }
        } catch (Exception ignored) { }
        if (roots.isEmpty()) roots.add("/media/hdd/movie/");
        skip.add("/media/hdd/timeshift/");

        java.util.Map<String, Rec> found = new java.util.LinkedHashMap<>();
        java.util.ArrayDeque<String[]> queue = new java.util.ArrayDeque<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String r : roots) if (!r.equals("/")) queue.add(new String[]{r, "0"});
        int listed = 0;
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(3);
        try {
        while (!queue.isEmpty() && listed < 60 && found.size() < MAX_RECORDINGS) {
            List<String[]> round = new ArrayList<>();
            while (!queue.isEmpty() && round.size() < 3 && listed + round.size() < 60) {
                String[] q = queue.poll();
                if (skip.contains(q[0]) || !seen.add(q[0])) continue;
                round.add(q);
            }
            if (round.isEmpty()) continue;
            List<java.util.concurrent.Future<String>> asked = new ArrayList<>();
            for (String[] q : round) asked.add(pool.submit(() -> api("/api/movielist?dirname=" + enc(q[0]), 15000)));
            for (int k = 0; k < round.size(); k++) {
            String[] q = round.get(k);
            String d = q[0];
            JSONObject l;
            try { l = new JSONObject(asked.get(k).get()); } catch (Exception e) { listed++; continue; }
            listed++;
            if (l.optString("directory").isEmpty()) continue;   // no such folder on the box
            JSONArray m = l.optJSONArray("movies");
            for (int i = 0; m != null && i < m.length() && found.size() < MAX_RECORDINGS; i++) {
                JSONObject o = m.getJSONObject(i);
                Rec r = new Rec();
                r.path = o.optString("filename");
                if (r.path.isEmpty() || found.containsKey(r.path) || r.path.contains(" - " + TS_NAME)) continue;
                r.title = unescape(o.optString("eventname")).trim();
                if (r.title.isEmpty()) r.title = o.optString("filename_stripped");
                r.channel = unescape(o.optString("servicename")).trim();
                r.desc = unescape(o.optString("descriptionExtended", o.optString("description"))).replace("&#x27;", "'").trim();
                if (r.desc.isEmpty()) r.desc = unescape(o.optString("description")).trim();
                r.begin = o.optLong("recordingtime");
                r.size = o.optLong("filesize");
                r.seconds = seconds(o.optString("length"));
                found.put(r.path, r);
            }
            int depth = Integer.parseInt(q[1]);
            JSONArray b = l.optJSONArray("bookmarks");
            if (depth < 3) for (int i = 0; b != null && i < b.length(); i++) {
                String n = b.optString(i);
                if (n.isEmpty() || n.startsWith(".") || n.equals("lost+found") || n.equalsIgnoreCase("timeshift")) continue;
                queue.add(new String[]{d + n + "/", String.valueOf(depth + 1)});
            }
            }
            if (progress != null && !queue.isEmpty() && listed < 60) {
                List<Rec> soFar = new ArrayList<>(found.values());
                Collections.sort(soFar, (x, y) -> Long.compare(y.begin, x.begin));
                progress.partial(soFar, listed, Math.min(60, listed + queue.size()));
            }
        }
        } finally { pool.shutdownNow(); }
        List<Rec> out = new ArrayList<>(found.values());
        Collections.sort(out, (x, y) -> Long.compare(y.begin, x.begin));
        return out;
    }

    private static String dir(String d) {
        if (d == null) return "/";
        d = d.trim();
        if (d.startsWith("/hdd/")) d = "/media" + d;
        return d.endsWith("/") ? d : d + "/";
    }

    /** "35:10" (min:s) or "1:05:10" → seconds; 0 when the box does not know yet. */
    private static int seconds(String s) {
        int t = 0;
        try { for (String p : s.trim().split(":")) t = t * 60 + Integer.parseInt(p.trim()); } catch (Exception e) { return 0; }
        return t;
    }

    /** The recording's file straight from the box's web server (it serves byte ranges, so seeking works). */
    public String recordingUrl(Channel c) throws IOException {
        return base() + "/file?file=" + enc(c.file).replace("+", "%20");
    }

    @Override public String piconUrl(Channel c) {
        String h = knownHost();
        if (c.picon == null || c.picon.isEmpty() || h == null) return null;
        if (c.picon.startsWith("http")) return c.picon;
        return "http://" + hostPort(h) + (c.picon.startsWith("/") ? c.picon : "/" + c.picon);
    }

}
