package pl.kamtv;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** TVHeadend 4.x HTTP API. Streams are opened with a one-time ticket, so the player needs no password. */
public class TvhSource extends Source {
    public TvhSource(Profile p) { super(p); }

    @Override protected String pingPath() { return "/api/serverinfo"; }

    @Override public String about() throws Exception {
        JSONObject o = new JSONObject(api("/api/serverinfo", 6000));
        return "Tvheadend " + o.optString("sw_version");
    }

    /** [uuid, name, channel count] of enabled tags that have enabled channels. */
    @Override public List<String[]> groups() throws Exception {
        JSONArray tags = new JSONObject(api("/api/channeltag/grid?all=1&limit=1000", 8000)).getJSONArray("entries");
        JSONArray ch = new JSONObject(api("/api/channel/grid?all=1&limit=20000", 15000)).getJSONArray("entries");
        Map<String, Integer> count = new HashMap<>();
        for (int i = 0; i < ch.length(); i++) {
            JSONObject c = ch.getJSONObject(i);
            if (!c.optBoolean("enabled", true)) continue;
            JSONArray t = c.optJSONArray("tags");
            if (t != null) for (int j = 0; j < t.length(); j++) {
                String id = t.optString(j);
                Integer n = count.get(id);
                count.put(id, n == null ? 1 : n + 1);
            }
        }
        List<String[]> out = new ArrayList<>();
        for (int i = 0; i < tags.length(); i++) {
            JSONObject t = tags.getJSONObject(i);
            Integer n = count.get(t.optString("uuid"));
            if (!t.optBoolean("enabled", true) || t.optBoolean("internal", false) || n == null) continue;
            out.add(new String[]{t.optString("uuid"), t.optString("name"), String.valueOf(n)});
        }
        return out;
    }

    /** Stream profiles defined on the server, e.g. pass, webtv-h264-aac-mpegts. */
    public List<String> streamProfiles() throws Exception {
        JSONArray a = new JSONObject(api("/api/profile/list", 6000)).getJSONArray("entries");
        List<String> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) out.add(a.getJSONObject(i).optString("val"));
        return out;
    }

    @Override public List<Channel> channels() throws Exception {
        Set<String> want = new HashSet<>();
        for (String[] t : p.bouquets) want.add(t[0]);
        JSONArray a = new JSONObject(api("/api/channel/grid?all=1&limit=20000", 15000)).getJSONArray("entries");
        List<JSONObject> sel = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject c = a.getJSONObject(i);
            if (!c.optBoolean("enabled", true)) continue;
            JSONArray t = c.optJSONArray("tags");
            boolean in = false;
            if (t != null) for (int j = 0; j < t.length() && !in; j++) in = want.contains(t.optString(j));
            if (in) sel.add(c);
        }
        // Server order: channel number, then name. Numbered from 1 in the app.
        Collections.sort(sel, (x, y) -> {
            long nx = x.optLong("number", Long.MAX_VALUE), ny = y.optLong("number", Long.MAX_VALUE);
            if (nx <= 0) nx = Long.MAX_VALUE;
            if (ny <= 0) ny = Long.MAX_VALUE;
            if (nx != ny) return nx < ny ? -1 : 1;
            return x.optString("name").compareToIgnoreCase(y.optString("name"));
        });
        List<Channel> out = new ArrayList<>();
        for (JSONObject o : sel) {
            Channel c = new Channel();
            c.num = out.size() + 1;
            c.sref = o.optString("uuid");
            c.name = o.optString("name");
            String icon = o.optString("icon_public_url", "");
            c.picon = icon.isEmpty() || "null".equals(icon) ? null : icon;
            JSONArray tg = o.optJSONArray("tags");
            if (tg != null) for (int j = 0; j < tg.length(); j++) if (want.contains(tg.optString(j))) c.groups.add(tg.optString(j));
            out.add(c);
        }
        return out;
    }

    private JSONArray epgQuery(String channel, long from, long to, int limit) throws Exception {
        String filter = "[{\"field\":\"stop\",\"type\":\"numeric\",\"value\":" + from + ",\"comparison\":\"gt\"},"
                + "{\"field\":\"start\",\"type\":\"numeric\",\"value\":" + to + ",\"comparison\":\"lt\"}]";
        String q = "/api/epg/events/grid?limit=" + limit + "&sort=start&dir=ASC&filter=" + enc(filter)
                + (channel != null ? "&channel=" + enc(channel) : "");
        return new JSONObject(api(q, 15000)).getJSONArray("entries");
    }

    private static Channel.Epg event(JSONObject o) {
        Channel.Epg e = new Channel.Epg();
        e.title = o.optString("title").trim();
        e.begin = o.optLong("start", 0);
        e.duration = (int) Math.max(0, o.optLong("stop", 0) - e.begin);
        String sub = o.optString("subtitle", ""), sum = o.optString("summary", ""), desc = o.optString("description", "");
        e.desc = joinDesc(joinDesc(sub, sum), desc);
        if (e.title.isEmpty() || e.begin <= 0) return null;
        return e;
    }

    @Override
    public void nowNext(List<Channel> channels, Map<String, Channel.Epg> now, Map<String, Channel.Epg> next) throws Exception {
        long t = System.currentTimeMillis() / 1000;
        JSONArray a = epgQuery(null, t, t + 6 * 3600, 20000);
        Map<String, List<Channel.Epg>> per = new LinkedHashMap<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            Channel.Epg e = event(o);
            if (e == null) continue;
            String id = o.optString("channelUuid");
            List<Channel.Epg> l = per.get(id);
            if (l == null) per.put(id, l = new ArrayList<>());
            l.add(e);
        }
        for (Map.Entry<String, List<Channel.Epg>> en : per.entrySet()) {
            List<Channel.Epg> l = en.getValue();
            int i = 0;
            if (l.get(0).begin <= t) now.put(en.getKey(), l.get(i++));
            if (i < l.size()) next.put(en.getKey(), l.get(i));
        }
    }

    @Override public List<Channel.Epg> events(Channel c, long from, int minutes) throws Exception {
        JSONArray a = epgQuery(c.sref, from, from + minutes * 60L, 2000);
        List<Channel.Epg> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            Channel.Epg e = event(a.getJSONObject(i));
            if (e != null) out.add(e);
        }
        return out;
    }

    private String profileParam() {
        return "profile=" + enc(p.streamProfile == null || p.streamProfile.isEmpty() ? "pass" : p.streamProfile);
    }

    @Override public String prepareStream(Channel c) throws IOException {
        if (auth.empty()) return base() + "/stream/channel/" + c.sref + "?" + profileParam();
        // A ticket URL works without a password for a short time; the player then needs no Digest support.
        String m3u = api("/playlist/ticket/channel/" + c.sref + "?" + profileParam(), 6000);
        for (String line : m3u.split("\r?\n")) {
            line = line.trim();
            if (line.startsWith("http")) {
                if (!line.contains("profile=")) line += (line.contains("?") ? "&" : "?") + profileParam();
                return line;
            }
        }
        throw new IOException("TVHeadend nie zwrócił adresu streamu");
    }

    @Override public Map<String, String> streamHeaders() { return Collections.emptyMap(); }

    @Override public String piconUrl(Channel c) {
        String h = knownHost();
        if (c.picon == null || h == null) return null;
        if (c.picon.startsWith("http")) return c.picon;
        return "http://" + hostPort(h) + (c.picon.startsWith("/") ? c.picon : "/" + c.picon);
    }
}
