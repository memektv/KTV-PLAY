package pl.kamtv;

import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.zip.GZIPInputStream;

/**
 * Programme guide from an XMLTV file (plain or .gz) for IPTV channels. I keep the file on disk for
 * 12 hours and only the programmes of the profile's channels, from 3 h ago to 2 days ahead, in memory.
 * I match channels by tvg-id, then by name (XMLTV display names, ignoring HD/SD/PL and spaces).
 */
final class Xmltv {
    static volatile File cacheDir;
    private static final long FILE_MS = 12L * 3600 * 1000, MEMORY_MS = 6L * 3600 * 1000;

    /** Programmes per channel (key = Channel.sref), sorted by start. */
    static final class Guide {
        final Map<String, List<Channel.Epg>> bySref = new HashMap<>();
        long loadedMs;
        int matched;
    }

    private static final Map<String, Guide> memory = new HashMap<>();

    /** The guide for these channels; downloads/parses only when nothing fresh is cached. Network thread. */
    static Guide get(String url, List<Channel> channels) throws IOException {
        String key = url + "|" + channels.size();
        synchronized (memory) {
            Guide g = memory.get(key);
            if (g != null && System.currentTimeMillis() - g.loadedMs < MEMORY_MS) return g;
        }
        long t0 = System.currentTimeMillis();
        File xml = file(url);
        // The filtered guide of exactly these channels, stored next to the file: read in a fraction of a second.
        StringBuilder sb = new StringBuilder();
        for (Channel c : channels) sb.append(c.sref).append('|').append(c.tvgId).append('|').append(c.name).append('\n');
        File small = new File(xml.getPath() + "_" + Integer.toHexString(sb.toString().hashCode()) + ".bin");
        Guide g = small.exists() && small.lastModified() >= xml.lastModified() ? readSmall(small) : null;
        boolean fromSmall = g != null;
        if (g == null) {
            g = parse(xml, channels);
            writeSmall(small, g);
        }
        g.loadedMs = System.currentTimeMillis();
        if (fromSmall) KamLog.i("epg", "guide from the stored copy");
        KamLog.i("epg", "XMLTV " + KamLog.safeUrl(url) + ": " + g.matched + "/" + channels.size()
                + " channels matched in " + (g.loadedMs - t0) + " ms");
        synchronized (memory) { memory.put(key, g); }
        return g;
    }

    private static File file(String url) throws IOException {
        File dir = cacheDir;
        if (dir == null) throw new IOException("no cache dir");
        File f = new File(dir, "xmltv_" + Integer.toHexString(url.hashCode()));
        if (f.exists() && f.length() > 0 && System.currentTimeMillis() - f.lastModified() < FILE_MS) return f;
        File tmp = new File(dir, f.getName() + ".part");
        HttpURLConnection c = Net.connect(url, null, 60000);
        try {
            if (c.getResponseCode() / 100 != 2) throw new IOException("EPG: HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
                byte[] b = new byte[65536];
                int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
            }
        } finally {
            c.disconnect();
        }
        if (!tmp.renameTo(f)) throw new IOException("EPG: cannot store file");
        return f;
    }

    private static void writeSmall(File f, Guide g) {
        File dir = f.getParentFile();
        String prefix = f.getName().substring(0, f.getName().lastIndexOf('_') + 1);
        File[] old = dir == null ? null : dir.listFiles();
        if (old != null) for (File o : old) if (o.getName().startsWith(prefix) && o.getName().endsWith(".bin")) o.delete();
        try (java.io.DataOutputStream o = new java.io.DataOutputStream(new java.io.BufferedOutputStream(new FileOutputStream(f), 65536))) {
            o.writeInt(g.matched);
            Map<List<Channel.Epg>, Integer> ids = new java.util.IdentityHashMap<>();
            o.writeInt(g.bySref.size());
            for (Map.Entry<String, List<Channel.Epg>> e : g.bySref.entrySet()) {
                o.writeUTF(e.getKey());
                Integer id = ids.get(e.getValue());
                if (id != null) { o.writeInt(-1 - id); continue; }   // same programme list as an earlier channel
                ids.put(e.getValue(), ids.size());
                o.writeInt(e.getValue().size());
                for (Channel.Epg ev : e.getValue()) {
                    o.writeLong(ev.begin);
                    o.writeInt(ev.duration);
                    o.writeUTF(cut(ev.title, 300));
                    o.writeUTF(cut(ev.desc, 4000));
                }
            }
        } catch (IOException e) {
            f.delete();
        }
    }

    private static String cut(String s, int n) { return s.length() > n ? s.substring(0, n) : s; }

    private static Guide readSmall(File f) {
        try (java.io.DataInputStream in = new java.io.DataInputStream(new BufferedInputStream(new FileInputStream(f), 65536))) {
            Guide g = new Guide();
            g.matched = in.readInt();
            int n = in.readInt();
            List<List<Channel.Epg>> lists = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                String sref = in.readUTF();
                int k = in.readInt();
                if (k < 0) { g.bySref.put(sref, lists.get(-1 - k)); continue; }
                List<Channel.Epg> l = new ArrayList<>(k);
                for (int j = 0; j < k; j++) {
                    Channel.Epg ev = new Channel.Epg();
                    ev.begin = in.readLong();
                    ev.duration = in.readInt();
                    ev.title = in.readUTF();
                    ev.desc = in.readUTF();
                    l.add(ev);
                }
                lists.add(l);
                g.bySref.put(sref, l);
            }
            return g;
        } catch (IOException e) {
            return null;
        }
    }

    /** Name without spaces, punctuation and quality/country words: "PL: TVP 1 HD" -> "tvp1". */
    static String norm(String s) {
        if (s == null) return "";
        String x = s.toLowerCase(Locale.ROOT).replaceAll("^(pl|se|uk|us)\\s*[:|]\\s*", " ");
        x = x.replaceAll("\\b(hd|fhd|uhd|sd|4k|hevc|pl|tv hd)\\b", " ");
        return x.replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private static Guide parse(File f, List<Channel> channels) throws IOException {
        // XMLTV ids and normalized display names -> id
        Guide g = new Guide();
        Map<String, String> idOf = new HashMap<>();   // channel sref -> XMLTV id
        Map<String, List<String>> srefsOf = new HashMap<>();
        Set<String> ids = new HashSet<>();
        Map<String, String> nameToId = new HashMap<>(), idNorm = new HashMap<>();
        long now = System.currentTimeMillis() / 1000, from = now - 3 * 3600, until = now + 48 * 3600;
        boolean matchedYet = false;
        try (InputStream raw = new BufferedInputStream(new FileInputStream(f), 65536)) {
            raw.mark(2);
            int b1 = raw.read(), b2 = raw.read();
            raw.reset();
            InputStream in = b1 == 0x1f && b2 == 0x8b ? new BufferedInputStream(new GZIPInputStream(raw, 65536), 65536) : raw;
            XmlPullParser x = Xml.newPullParser();
            x.setInput(in, null);
            String chanId = null;
            Channel.Epg ev = null;
            List<Channel.Epg> target = null;
            String field = null;
            for (int t = x.getEventType(); t != XmlPullParser.END_DOCUMENT; t = x.next()) {
                if (t == XmlPullParser.START_TAG) {
                    String n = x.getName();
                    if ("channel".equals(n)) {
                        chanId = x.getAttributeValue(null, "id");
                        if (chanId != null) {
                            ids.add(chanId);
                            idNorm.putIfAbsent(norm(chanId), chanId);
                        }
                    } else if ("display-name".equals(n) && chanId != null) {
                        field = "dn";
                    } else if ("programme".equals(n)) {
                        if (!matchedYet) { match(channels, ids, idNorm, nameToId, idOf, srefsOf, g); matchedYet = true; }
                        List<String> srefs = srefsOf.get(x.getAttributeValue(null, "channel"));
                        long s = time(x.getAttributeValue(null, "start")), e = time(x.getAttributeValue(null, "stop"));
                        if (srefs != null && s > 0 && e > s && e > from && s < until) {
                            ev = new Channel.Epg();
                            ev.begin = s;
                            ev.duration = (int) (e - s);
                            target = g.bySref.get(srefs.get(0));
                            if (target == null) { target = new ArrayList<>(); for (String r : srefs) g.bySref.put(r, target); }
                        }
                    } else if (ev != null && ("title".equals(n) || "desc".equals(n) || "sub-title".equals(n))) {
                        field = n;
                    }
                } else if (t == XmlPullParser.TEXT && field != null) {
                    String txt = x.getText().trim();
                    if ("dn".equals(field)) nameToId.putIfAbsent(norm(txt), chanId);
                    else if ("title".equals(field) && ev.title.isEmpty()) ev.title = txt;
                    else if ("sub-title".equals(field) && !txt.isEmpty()) ev.desc = ev.desc.isEmpty() ? txt : txt + "\n" + ev.desc;
                    else if ("desc".equals(field)) ev.desc = ev.desc.isEmpty() ? txt : ev.desc + "\n" + txt;
                } else if (t == XmlPullParser.END_TAG) {
                    String n = x.getName();
                    if ("programme".equals(n) && ev != null) { target.add(ev); ev = null; target = null; }
                    else if ("channel".equals(n)) chanId = null;
                    field = null;
                }
            }
        } catch (org.xmlpull.v1.XmlPullParserException e) {
            if (g.bySref.isEmpty()) throw new IOException("EPG: to nie jest plik XMLTV");
        }
        if (!matchedYet) match(channels, ids, idNorm, nameToId, idOf, srefsOf, g);
        for (List<Channel.Epg> l : new HashSet<>(g.bySref.values())) Collections.sort(l, (a, b) -> Long.compare(a.begin, b.begin));
        return g;
    }

    private static void match(List<Channel> channels, Set<String> ids, Map<String, String> idNorm, Map<String, String> nameToId,
                              Map<String, String> idOf, Map<String, List<String>> srefsOf, Guide g) {
        for (Channel c : channels) {
            String id = null;
            String tid = c.tvgId == null ? "" : c.tvgId.trim();
            if (!tid.isEmpty()) {
                if (ids.contains(tid)) id = tid;
                else {
                    String base = tid.contains("@") ? tid.substring(0, tid.indexOf('@')) : tid;
                    if (ids.contains(base)) id = base;
                    else {
                        String stem = base.contains(".") ? base.substring(0, base.lastIndexOf('.')) : base;
                        id = byName(idNorm, nameToId, stem);
                    }
                }
            }
            if (id == null && c.tvgName != null) id = byName(idNorm, nameToId, c.tvgName);
            if (id == null) id = byName(idNorm, nameToId, c.name);
            if (id == null) continue;
            idOf.put(c.sref, id);
            List<String> l = srefsOf.get(id);
            if (l == null) srefsOf.put(id, l = new ArrayList<>());
            l.add(c.sref);
            g.matched++;
        }
    }

    /** A channel's own id wins over another channel's alias ("PL: Polsat Premiera" listed under Polsat). */
    private static String byName(Map<String, String> idNorm, Map<String, String> nameToId, String name) {
        String n = norm(name);
        if (n.isEmpty()) return null;
        String id = idNorm.get(n);
        return id != null ? id : nameToId.get(n);
    }

    /** "20261210170000 +0100" -> unix seconds (0 if unreadable). */
    static long time(String s) {
        if (s == null || s.length() < 14) return 0;
        try {
            Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
            c.clear();
            c.set(Integer.parseInt(s.substring(0, 4)), Integer.parseInt(s.substring(4, 6)) - 1, Integer.parseInt(s.substring(6, 8)),
                    Integer.parseInt(s.substring(8, 10)), Integer.parseInt(s.substring(10, 12)), Integer.parseInt(s.substring(12, 14)));
            long t = c.getTimeInMillis() / 1000;
            String z = s.substring(14).trim();
            if (z.length() >= 5 && (z.charAt(0) == '+' || z.charAt(0) == '-')) {
                int off = Integer.parseInt(z.substring(1, 3)) * 3600 + Integer.parseInt(z.substring(3, 5)) * 60;
                t -= z.charAt(0) == '+' ? off : -off;
            }
            return t;
        } catch (RuntimeException e) {
            return 0;
        }
    }
}
