package pl.kamtv;

import androidx.media3.common.MimeTypes;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * IPTV: an M3U playlist link or an Xtream Codes account (live TV only: no films or series).
 * Groups of the playlist (group-title / categories) work like bouquets; the guide comes from XMLTV (see Xmltv).
 * MPEG-TS streams go through the same player path as Enigma2 and TVHeadend (teletext, DVB subtitles).
 */
public class IptvSource extends Source {
    private static final Net.Auth NONE = new Net.Auth("", "");
    private static final Pattern ATTR = Pattern.compile("([A-Za-z0-9_-]+)=\"([^\"]*)\"");
    private static final String NO_GROUP = "Bez grupy";

    private List<Channel> all;
    /** Programme guide link announced by the playlist header (url-tvg / x-tvg-url), if any. */
    private String headerEpg;
    /** The channels last given to the app (guide matching works on them). */
    private volatile List<Channel> shown = new ArrayList<>();
    private volatile Channel playing;
    private volatile String mime;

    public IptvSource(Profile p) { super(p); }

    /** I never send IPTV passwords anywhere else (logos are on other servers). */
    @Override public Net.Auth auth() { return NONE; }

    @Override protected String pingPath() { return "/"; }

    private boolean explicitXtream() { return Profile.IPTV_XTREAM.equals(p.iptvKind); }

    /**
     * I read an M3U link of an Xtream panel ("…/get.php?username=…&password=…&type=m3u_plus") through
     * the panel's API instead: live channels only, fast, with the panel's guide. Such full lists are
     * often 100+ MB and slow to build (the server then times out). Null = not such a link.
     */
    private String[] panel() {
        if (explicitXtream() || panelFailed) return null;
        try {
            java.net.URI u = new java.net.URI(p.url.trim());
            String path = u.getRawPath(), q = u.getRawQuery();
            if (path == null || q == null || !path.toLowerCase(Locale.ROOT).endsWith("/get.php")) return null;
            String user = null, pass = null;
            for (String kv : q.split("&")) {
                int i = kv.indexOf('=');
                if (i <= 0) continue;
                String k = kv.substring(0, i), v = java.net.URLDecoder.decode(kv.substring(i + 1), "UTF-8");
                if (k.equals("username")) user = v;
                else if (k.equals("password")) pass = v;
            }
            if (user == null || pass == null || user.isEmpty()) return null;
            String base = u.getScheme() + "://" + u.getRawAuthority() + path.substring(0, path.length() - "/get.php".length());
            return new String[]{base, user, pass};
        } catch (Exception e) {
            return null;
        }
    }

    /** Set when the panel's API did not work for an M3U link: then I read the list itself. */
    private volatile boolean panelFailed;

    private boolean xtream() { return explicitXtream() || panel() != null; }

    private String xuser() { String[] x = panel(); return x != null ? x[1] : p.user; }
    private String xpass() { String[] x = panel(); return x != null ? x[2] : p.pass; }

    private String xbase() throws IOException {
        String[] x = panel();
        String b = x != null ? x[0] : p.lan.trim();
        if (b.isEmpty()) throw new IOException("Brak adresu serwera Xtream");
        if (!b.startsWith("http://") && !b.startsWith("https://")) b = "http://" + b;
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        return b;
    }

    private String xapi(String action) throws IOException {
        return Net.textSlow(xbase() + "/player_api.php?username=" + enc(xuser()) + "&password=" + enc(xpass())
                + (action == null ? "" : "&action=" + action), 60000);
    }

    /** The panel's API failed for an M3U link: fall back to the list (an explicit Xtream profile just fails). */
    private void panelFailed(Exception e) throws Exception {
        if (explicitXtream()) throw e;
        KamLog.i("iptv", "Xtream API of the M3U link failed (" + e + "), reading the list itself");
        panelFailed = true;
    }

    @Override public String about() throws Exception {
        if (xtream()) try {
            JSONObject ui = new JSONObject(xapi(null)).optJSONObject("user_info");
            if (ui == null || ui.optInt("auth", 0) != 1) throw new IOException("Błędny login lub hasło Xtream");
            return (explicitXtream() ? "Xtream Codes" : "Lista M3U (panel Xtream)") + " · konto: " + ui.optString("status");
        } catch (Exception e) { panelFailed(e); }
        return "Lista M3U · " + list().size() + " kanałów";
    }

    @Override public List<String[]> groups() throws Exception {
        if (xtream()) try {
            JSONArray a = new JSONArray(xapi("get_live_categories"));
            List<String[]> out = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new String[]{o.optString("category_id"), o.optString("category_name")});
            }
            if (out.isEmpty() && !explicitXtream()) throw new IOException("no live categories");
            KamLog.i("iptv", (explicitXtream() ? "Xtream" : "M3U link read through its Xtream API") + ": " + out.size() + " live groups");
            return out;
        } catch (Exception e) { panelFailed(e); }
        Map<String, Integer> count = new LinkedHashMap<>();
        for (Channel c : list()) for (String g : c.groups) {
            Integer n = count.get(g);
            count.put(g, n == null ? 1 : n + 1);
        }
        List<String[]> out = new ArrayList<>();
        for (Map.Entry<String, Integer> e : count.entrySet()) out.add(new String[]{e.getKey(), e.getKey(), String.valueOf(e.getValue())});
        return out;
    }

    @Override public List<Channel> channels() throws Exception {
        Set<String> want = new HashSet<>();
        for (String[] b : p.bouquets) want.add(b[0]);
        List<Channel> out = new ArrayList<>();
        if (xtream()) try {
            JSONArray a = new JSONArray(xapi("get_live_streams"));
            List<JSONObject> sel = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                if (want.contains(o.optString("category_id"))) sel.add(o);
            }
            Collections.sort(sel, (x, y) -> Long.compare(x.optLong("num", Long.MAX_VALUE), y.optLong("num", Long.MAX_VALUE)));
            for (JSONObject o : sel) {
                Channel c = new Channel();
                c.num = out.size() + 1;
                c.sref = o.optString("stream_id");
                c.name = o.optString("name").trim();
                String icon = o.optString("stream_icon", "");
                c.picon = icon.startsWith("http") ? icon : null;
                c.groups.add(o.optString("category_id"));
                c.tvgId = o.optString("epg_channel_id", "");
                out.add(c);
            }
            shown = out;
            return out;
        } catch (Exception e) { panelFailed(e); out.clear(); }
        for (Channel c : list()) {
            boolean in = false;
            for (String g : c.groups) if (want.contains(g)) { in = true; break; }
            if (!in) continue;
            c.num = out.size() + 1;
            out.add(c);
        }
        shown = out;
        return out;
    }

    /** Films and series left out of the last playlist read (this app is live TV only). */
    volatile int skippedVod;

    /**
     * The playlist, read once per profile opening. I read it line by line straight from the network:
     * provider lists (m3u_plus) can be 100+ MB because of films and series, and holding all of it
     * in memory at once closed the app on boxes with little memory. I skip films and series.
     */
    private synchronized List<Channel> list() throws IOException {
        if (all != null) return all;
        String u = p.url.trim();
        if (u.isEmpty()) throw new IOException("Brak linku do listy M3U");
        HttpURLConnection con = Net.connect(u, null, 15000, 120000);   // panels build big lists slowly
        List<Channel> out = new ArrayList<>();
        int vod = 0;
        try {
            int code = con.getResponseCode();
            if (code == 401) throw new IOException("Błędny login lub hasło (401)");
            if (code == 403) throw new IOException("Serwer odmówił dostępu (403)");
            if (code != 200) throw new IOException("Serwer listy odpowiedział HTTP " + code);
            InputStream raw = new java.io.BufferedInputStream(con.getInputStream(), 65536);
            raw.mark(2);
            int b1 = raw.read(), b2 = raw.read();
            raw.reset();
            InputStream in = b1 == 0x1f && b2 == 0x8b ? new java.util.zip.GZIPInputStream(raw, 65536) : raw;
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8), 65536);
            Map<String, Integer> seen = new HashMap<>();
            Map<String, String> strings = new HashMap<>();   // one copy of each group name / user agent
            String name = null, logo = null, ua = null, ref = null, tvgId = null, tvgName = null;
            List<String> groups = new ArrayList<>();
            boolean isM3u = false;
            int lines = 0;
            String raw1;
            while ((raw1 = r.readLine()) != null) {
                String line = raw1.trim();
                if (line.isEmpty()) continue;
                if (++lines > 50 && !isM3u) break;
                if (line.startsWith("#EXTM3U")) {
                    isM3u = true;
                    Matcher h = ATTR.matcher(line);
                    while (h.find()) {
                        String k = h.group(1).toLowerCase(Locale.ROOT);
                        if ((k.equals("url-tvg") || k.equals("x-tvg-url")) && headerEpg == null) {
                            String v = h.group(2).trim();
                            if (v.contains(",")) v = v.substring(0, v.indexOf(',')).trim();
                            if (v.startsWith("http")) headerEpg = v;
                        }
                    }
                    continue;
                }
                if (line.startsWith("#EXTINF")) {
                    isM3u = true;
                    groups.clear();
                    logo = null;
                    tvgId = null;
                    tvgName = null;
                    Matcher m = ATTR.matcher(line);
                    while (m.find()) {
                        String k = m.group(1).toLowerCase(Locale.ROOT), v = m.group(2).trim();
                        if (k.equals("tvg-logo")) logo = v;
                        else if (k.equals("tvg-id")) tvgId = v;
                        else if (k.equals("tvg-name")) tvgName = v;
                        else if (k.equals("group-title")) for (String g : v.split(";")) if (!g.trim().isEmpty()) groups.add(intern(strings, g.trim()));
                    }
                    name = afterAttributes(line);
                } else if (line.startsWith("#EXTGRP:")) {
                    String g = line.substring(8).trim();
                    if (!g.isEmpty() && groups.isEmpty()) groups.add(intern(strings, g));
                } else if (line.startsWith("#EXTVLCOPT:")) {
                    String o = line.substring(11).trim();
                    if (o.startsWith("http-user-agent=")) ua = intern(strings, o.substring(16));
                    else if (o.startsWith("http-referrer=")) ref = intern(strings, o.substring(14));
                } else if (!line.startsWith("#")) {
                    if (isVod(line)) {
                        vod++;
                    } else {
                        if (name == null) name = line;
                        Channel c = new Channel();
                        c.url = line;
                        c.name = name.isEmpty() ? line : name;
                        c.picon = logo != null && logo.startsWith("http") ? logo : null;
                        c.userAgent = ua;
                        c.referer = ref;
                        c.tvgId = tvgId;
                        c.tvgName = tvgName;
                        if (groups.isEmpty()) c.groups.add(NO_GROUP);
                        else c.groups.addAll(groups);
                        // The address identifies the channel; when the same address comes twice I add a suffix.
                        Integer n = seen.get(line);
                        seen.put(line, n == null ? 1 : n + 1);
                        c.sref = n == null ? line : line + "#" + n;
                        out.add(c);
                    }
                    name = null;
                    logo = null;
                    ua = null;
                    ref = null;
                    tvgId = null;
                    tvgName = null;
                    groups.clear();
                }
            }
            if (!isM3u) throw new IOException("To nie jest lista M3U");
        } catch (OutOfMemoryError e) {
            out = null;
            throw new IOException("Lista jest za duża dla pamięci tego urządzenia – użyj Xtream Codes albo listy z samymi kanałami TV");
        } finally {
            con.disconnect();
        }
        skippedVod = vod;
        KamLog.i("iptv", "playlist: " + out.size() + " live channels, " + vod + " films/series skipped");
        all = out;
        return out;
    }

    private static String intern(Map<String, String> m, String s) {
        String o = m.get(s);
        if (o != null) return o;
        m.put(s, s);
        return s;
    }

    /** Films and series in provider lists (Xtream style addresses or video files): not live TV. */
    static boolean isVod(String url) {
        String l = url.toLowerCase(Locale.ROOT);
        int q = l.indexOf('?');
        String path = q >= 0 ? l.substring(0, q) : l;
        if (path.contains("/movie/") || path.contains("/series/") || path.contains("/vod/")) return true;
        return path.endsWith(".mkv") || path.endsWith(".mp4") || path.endsWith(".avi") || path.endsWith(".m4v")
                || path.endsWith(".mov") || path.endsWith(".wmv") || path.endsWith(".flv") || path.endsWith(".webm");
    }

    /** Channel name: the text after the first comma that is not inside quotes. */
    private static String afterAttributes(String line) {
        boolean q = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') q = !q;
            else if (ch == ',' && !q) return line.substring(i + 1).trim();
        }
        return "";
    }

    /** Guide link: the user's, else the playlist's own, else Xtream's full guide. Null = no guide. */
    String epgUrl() throws IOException {
        if (!p.epgUrl.trim().isEmpty()) return p.epgUrl.trim();
        if (xtream()) return xbase() + "/xmltv.php?username=" + enc(xuser()) + "&password=" + enc(xpass());
        list();
        return headerEpg;
    }

    private Xmltv.Guide guide() throws IOException {
        String u = epgUrl();
        List<Channel> ch = shown;
        if (u == null || ch.isEmpty()) return null;
        return Xmltv.get(u, ch);
    }

    @Override public void nowNext(List<Channel> channels, Map<String, Channel.Epg> now, Map<String, Channel.Epg> next) throws IOException {
        Xmltv.Guide g = guide();
        if (g == null) return;
        long t = System.currentTimeMillis() / 1000;
        for (Channel c : channels) {
            List<Channel.Epg> l = g.bySref.get(c.sref);
            if (l == null) continue;
            for (int i = 0; i < l.size(); i++) {
                Channel.Epg e = l.get(i);
                if (e.begin <= t && e.end() > t) {
                    now.put(c.sref, e);
                    if (i + 1 < l.size()) next.put(c.sref, l.get(i + 1));
                    break;
                }
                if (e.begin > t) { next.put(c.sref, e); break; }
            }
        }
    }

    @Override public List<Channel.Epg> events(Channel c, long from, int minutes) throws IOException {
        List<Channel.Epg> out = new ArrayList<>();
        Xmltv.Guide g = guide();
        if (g == null) return out;
        List<Channel.Epg> l = g.bySref.get(c.sref);
        if (l == null) return out;
        long until = from + minutes * 60L;
        for (Channel.Epg e : l) if (e.end() > from && e.begin < until) out.add(e);
        return out;
    }

    @Override public String prepareStream(Channel c) throws IOException {
        playing = c;
        mime = null;
        if (c.url == null) return xbase() + "/live/" + xuser() + "/" + xpass() + "/" + c.sref + ".ts";
        mime = mimeOf(c);
        return c.url;
    }

    /** HLS, DASH or null (a plain stream) for a channel's link; also for links in Enigma2 bouquets. */
    static String mimeOf(Channel c) {
        String u = c.url;
        String path = u.toLowerCase(Locale.ROOT);
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        if (path.endsWith(".m3u8") || path.endsWith(".m3u")) return MimeTypes.APPLICATION_M3U8;
        if (path.endsWith(".mpd")) return MimeTypes.APPLICATION_MPD;
        if (!path.endsWith(".ts") && u.startsWith("http")) return sniff(c);
        return null;
    }

    /** Address without a known ending: a look at the first bytes tells HLS from a plain stream. */
    private static String sniff(Channel c) {
        HttpURLConnection con = null;
        try {
            con = Net.open(c.url, null, 5000);
            if (c.userAgent != null) con.setRequestProperty("User-Agent", c.userAgent);
            if (c.referer != null) con.setRequestProperty("Referer", c.referer);
            String type = con.getContentType();
            if (type != null && (type.contains("mpegurl") || type.contains("m3u"))) return MimeTypes.APPLICATION_M3U8;
            byte[] b = new byte[7];
            int got = 0;
            try (InputStream in = con.getInputStream()) {
                while (got < b.length) {
                    int n = in.read(b, got, b.length - got);
                    if (n < 0) break;
                    got += n;
                }
            }
            if (got == 7 && new String(b, "ISO-8859-1").equals("#EXTM3U")) return MimeTypes.APPLICATION_M3U8;
        } catch (Exception ignored) {
        } finally {
            if (con != null) con.disconnect();
        }
        return null;
    }

    @Override public String streamMime() { return mime; }

    @Override public Map<String, String> streamHeaders() {
        Channel c = playing;
        Map<String, String> h = new HashMap<>();
        if (c != null && c.userAgent != null) h.put("User-Agent", c.userAgent);
        if (c != null && c.referer != null) h.put("Referer", c.referer);
        return h;
    }

    @Override public String piconUrl(Channel c) { return c.picon; }

    /** Free playlists often have dead links: saving needs the list and channels, not a working first stream. */
    @Override public void testStream(Channel ch) { }
}
