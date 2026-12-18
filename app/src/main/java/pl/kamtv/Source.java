package pl.kamtv;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.util.List;
import java.util.Map;

/** A TV server behind one profile: Enigma2 (OpenWebif) or TVHeadend. All network calls block: call off the main thread. */
public abstract class Source {
    public final Profile p;
    protected final Net.Auth auth;
    private volatile String host;

    protected Source(Profile p) {
        this.p = p;
        this.auth = new Net.Auth(p.user, p.pass);
    }

    public static Source of(Profile p) {
        if (p.isIptv()) return new IptvSource(p);
        return p.isTvh() ? new TvhSource(p) : new E2Source(p);
    }

    public Net.Auth auth() { return auth; }

    protected static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    protected String hostPort(String h) {
        return p.httpPort == 80 ? h : h + ":" + p.httpPort;
    }

    /** Path answered by the server when it is reachable (any HTTP answer counts, even 401). */
    protected abstract String pingPath();

    /** Home address first, Tailscale/remote address when home does not answer. */
    public synchronized String host() throws IOException {
        if (host != null) return host;
        IOException last = null;
        for (String h : new String[]{p.lan, p.remote}) {
            if (h == null || h.trim().isEmpty()) continue;
            h = h.trim();
            try {
                HttpURLConnection c = Net.open("http://" + hostPort(h) + pingPath(), null, 2500);
                try { c.getResponseCode(); } finally { c.disconnect(); }
                host = h;
                return h;
            } catch (IOException e) {
                last = e;
            }
        }
        throw last != null ? last : new IOException("Brak adresu serwera");
    }

    /** Host known so far, without network access (null before the first call to host()). */
    protected String knownHost() { return host; }

    protected String base() throws IOException {
        return "http://" + hostPort(host()) + "";
    }

    protected String api(String pathQuery, int timeout) throws IOException {
        return Net.text(base() + pathQuery, auth, timeout);
    }

    /** Short description of the server for the configurator, e.g. "Vu+ Zero4K · openatv 7.5.1". */
    public abstract String about() throws Exception;

    /** Groups to choose from: bouquets (Enigma2) or channel tags (TVHeadend); [0] = id, [1] = name. */
    public abstract List<String[]> groups() throws Exception;

    /** Channels of the profile's selected groups, numbered from 1. */
    public abstract List<Channel> channels() throws Exception;

    /** Current and next events, key = Channel.sref. */
    public abstract void nowNext(List<Channel> channels, Map<String, Channel.Epg> now, Map<String, Channel.Epg> next) throws Exception;

    /** Guide events of one channel overlapping [from, from + minutes). */
    public abstract List<Channel.Epg> events(Channel c, long from, int minutes) throws Exception;

    /** Prepares playback (zap on Enigma2, ticket on TVHeadend) and returns the URL to play. */
    public abstract String prepareStream(Channel c) throws IOException;

    /** Headers the player must send with the stream request. */
    public abstract Map<String, String> streamHeaders();

    /** MIME type of the stream when it is not plain MPEG-TS (e.g. HLS), else null. */
    public String streamMime() { return null; }

    public abstract String piconUrl(Channel c);

    /** Reads the first bytes of a channel stream and checks for MPEG-TS sync bytes. */
    public void testStream(Channel ch) throws IOException {
        String url = prepareStream(ch);
        HttpURLConnection c = Net.open(url, null, 10000);
        for (Map.Entry<String, String> e : streamHeaders().entrySet()) c.setRequestProperty(e.getKey(), e.getValue());
        try {
            int code = c.getResponseCode();
            if (code == 401) throw new IOException("Stream: błędny login lub hasło");
            if (code != 200) throw new IOException("Stream: HTTP " + code);
            byte[] buf = new byte[188 * 20];
            int got = 0;
            try (InputStream in = c.getInputStream()) {
                while (got < buf.length) {
                    int n = in.read(buf, got, buf.length - got);
                    if (n < 0) break;
                    got += n;
                }
            }
            for (int off = 0; off < 188 && off + 376 < got; off++) {
                if (buf[off] == 0x47 && buf[off + 188] == 0x47 && buf[off + 376] == 0x47) return;
            }
            // Transcoding profiles (TVHeadend "final", "matroska", webm, mp4) send other containers.
            if (got >= 4 && (buf[0] & 0xff) == 0x1A && (buf[1] & 0xff) == 0x45 && (buf[2] & 0xff) == 0xDF && (buf[3] & 0xff) == 0xA3) return;   // Matroska / WebM
            if (got >= 8) {
                String box = new String(buf, 4, 4, "ISO-8859-1");
                if (box.equals("ftyp") || box.equals("styp") || box.equals("moof")) return;   // MP4
            }
            // Enigma2 first answers "200 OK" and only then tries to tune; when it finds no free tuner
            // for the channel it sends a second header "HTTP/1.0 400 Bad Request" instead of the stream.
            if (got >= 12 && new String(buf, 0, 12, "ISO-8859-1").matches("HTTP/1\\.[01] 4\\d\\d")) throw new NoTunerException();
            throw new IOException("Stream nie wygląda na MPEG-TS (" + got + " B)");
        } finally {
            c.disconnect();
        }
    }

    /** The box accepted the stream request but could not tune the channel (no free tuner for it). */
    public static class NoTunerException extends IOException {
        NoTunerException() { super("Dekoder nie ma wolnego tunera dla tego kanału"); }
    }

    /** OpenWebif leaves some HTML entities in EPG texts. */
    static String unescape(String s) {
        if (s == null) return "";
        if (s.indexOf('&') < 0) return s;
        return s.replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'").replace("&#x27;", "'")
                .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ").replace("&amp;", "&");
    }

    static String joinDesc(String a, String b) {
        a = a == null ? "" : a.trim();
        b = b == null ? "" : b.trim();
        if (b.isEmpty()) return a;
        if (a.isEmpty() || b.startsWith(a)) return b;
        return a + "\n" + b;
    }

    /**
     * I find saved groups (bouquets/tags) the server no longer has under their reference again by
     * name, e.g. after a new channel list was uploaded to the box. stats: [kept, found by name, missing].
     * Returns the corrected list, or null when nothing changed.
     */
    static List<String[]> remap(List<String[]> saved, List<String[]> live, int[] stats) {
        java.util.Map<String, String[]> byRef = new java.util.HashMap<>(), byName = new java.util.HashMap<>();
        for (String[] g : live) {
            byRef.put(g[0], g);
            byName.putIfAbsent(g[1].trim().toLowerCase(java.util.Locale.ROOT), g);
        }
        List<String[]> out = new java.util.ArrayList<>();
        boolean changed = false;
        for (String[] g : saved) {
            String[] l = byRef.get(g[0]);
            if (l != null) {
                stats[0]++;
                if (!l[1].equals(g[1])) changed = true;
                out.add(new String[]{l[0], l[1]});
                continue;
            }
            l = byName.get(g[1].trim().toLowerCase(java.util.Locale.ROOT));
            if (l != null) {
                stats[1]++;
                changed = true;
                out.add(new String[]{l[0], l[1]});
            } else {
                stats[2]++;
                out.add(g);   // kept: maybe the box is only half-loaded; the user decides in the profile
            }
        }
        return changed ? out : null;
    }
}
