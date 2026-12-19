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
        /** Waiting 0, about to start 1, running 2, done 3. */
        public boolean running() { return state == 2; }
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
            if (t.state >= 3 || t.end <= now || t.disabled) continue;
            out.add(t);
        }
        Collections.sort(out, (x, y) -> Long.compare(x.begin, y.begin));
        return out;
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
                if (r.path.isEmpty() || found.containsKey(r.path)) continue;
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
