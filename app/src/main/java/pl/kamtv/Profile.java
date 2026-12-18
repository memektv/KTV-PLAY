package pl.kamtv;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** One source = one tile in the start menu. Stored only on this device. */
public class Profile {
    public static final String TYPE_E2 = "e2";
    public static final String TYPE_TVH = "tvh";
    public static final String TYPE_IPTV = "iptv";
    public static final String IPTV_M3U = "m3u";
    public static final String IPTV_XTREAM = "xtream";

    public String id = UUID.randomUUID().toString();
    public String type = TYPE_E2;
    public String name = "";
    public String lan = "";
    public String remote = "";
    public int httpPort = 80;
    public int streamPort = 8001;
    public String user = "root";
    public String pass = "";
    public boolean zap = true;
    public boolean transcode = false;
    /** Enigma2: transcoding with the link the box itself gives (port and quality set on the box). */
    /** TVHeadend stream profile ("pass" = no transcoding). */
    public String streamProfile = "pass";
    /** Imported bouquets (Enigma2) or channel tags (TVHeadend): [0] = reference/uuid, [1] = name. */
    public final List<String[]> bouquets = new ArrayList<>();
    /** Preferred audio language ("" = stream default). */
    public String prefAudio = "";
    /** Preferred subtitle language ("" = subtitles off). */
    public String prefText = "";
    /** Role flags of the preferred subtitle track (e.g. teletext 199 = for the hearing impaired). */
    public int prefTextRole = 0;
    /** IPTV: "m3u" (playlist link in url) or "xtream" (server in lan, user, pass; live TV only). */
    public String iptvKind = IPTV_M3U;
    public String url = "";
    /** IPTV: programme guide link (XMLTV); empty = the playlist's own (url-tvg) or Xtream's xmltv.php. */
    public String epgUrl = "";

    public int effectiveStreamPort() { return transcode ? 8002 : streamPort; }

    public boolean isTvh() { return TYPE_TVH.equals(type); }

    public boolean isIptv() { return TYPE_IPTV.equals(type); }

    public String typeName() {
        if (isIptv()) return IPTV_XTREAM.equals(iptvKind) ? "IPTV Xtream Codes" : "IPTV lista M3U";
        return isTvh() ? "TVHeadend" : "Enigma2";
    }

    public String modeName() {
        if (isIptv()) return "na żywo";
        return isTvh() ? streamProfile : (transcode ? "transkodowanie" : "pass");
    }

    /** Word for the profile's groups in messages: bouquets, tags or playlist groups. */
    public String groupWord() { return isIptv() ? "grupach" : isTvh() ? "tagach" : "bukietach"; }

    public static Profile newOfType(String type) {
        Profile p = new Profile();
        p.type = type;
        if (TYPE_TVH.equals(type)) {
            p.httpPort = 9981;
            p.user = "";
            p.zap = false;
        } else if (TYPE_IPTV.equals(type)) {
            p.httpPort = 0;
            p.user = "";
            p.zap = false;
        }
        return p;
    }

    JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", id).put("type", type).put("name", name).put("lan", lan).put("remote", remote)
                .put("httpPort", httpPort).put("streamPort", streamPort).put("user", user).put("pass", pass)
                .put("zap", zap).put("transcode", transcode).put("prefAudio", prefAudio).put("prefText", prefText).put("streamProfile", streamProfile).put("prefTextRole", prefTextRole)
                .put("iptvKind", iptvKind).put("url", url).put("epgUrl", epgUrl);
        JSONArray b = new JSONArray();
        for (String[] x : bouquets) b.put(new JSONArray().put(x[0]).put(x[1]));
        o.put("bouquets", b);
        return o;
    }

    static Profile fromJson(JSONObject o) {
        Profile p = new Profile();
        p.id = o.optString("id", p.id);
        p.type = o.optString("type", TYPE_E2);
        p.name = o.optString("name");
        p.lan = o.optString("lan");
        p.remote = o.optString("remote");
        p.httpPort = o.optInt("httpPort", 80);
        p.streamPort = o.optInt("streamPort", 8001);
        p.user = o.optString("user");
        p.pass = o.optString("pass");
        p.zap = o.optBoolean("zap", true);
        // The test build 0.6.10-test3 had a separate HiSilicon mode; I treat it as plain transcoding now.
        p.transcode = o.optBoolean("transcode", false) || o.optBoolean("hisi", false);
        p.prefAudio = o.optString("prefAudio");
        p.prefText = o.optString("prefText");
        p.streamProfile = o.optString("streamProfile", "pass");
        p.prefTextRole = o.optInt("prefTextRole", 0);
        p.iptvKind = o.optString("iptvKind", IPTV_M3U);
        p.url = o.optString("url");
        p.epgUrl = o.optString("epgUrl");
        JSONArray b = o.optJSONArray("bouquets");
        if (b != null) for (int i = 0; i < b.length(); i++) {
            JSONArray x = b.optJSONArray(i);
            if (x != null) p.bouquets.add(new String[]{x.optString(0), x.optString(1)});
        }
        return p;
    }
}
