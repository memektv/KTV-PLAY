package pl.kamtv;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class Channel {
    public int num;
    /** Enigma2 service reference or TVHeadend channel uuid. */
    public String sref;
    public String name;
    /** Picon path or URL as the server gives it (may be null). */
    public String picon;
    /** Ids of the selected bouquets/tags this channel came from. */
    public final Set<String> groups = new HashSet<>();
    /** IPTV: stream address and the HTTP headers the playlist asks for (may be null). */
    public String url, userAgent, referer;
    /** IPTV: programme guide id and name from the playlist (tvg-id / tvg-name, Xtream epg_channel_id). */
    public String tvgId, tvgName;
    /** Name prepared for the channel search (filled on the first search). */
    public transient String searchKey;
    /** Key for the A–Z order (filled on the first sort). */
    public transient java.text.CollationKey sortKey;
    /** Enigma2 recording on the box's disk: its path there (the row is a recording, not a channel). */
    public String file;
    /** Enigma2 planned recording or zap shown as a row in "Zaplanowane nagrania". */
    public E2Source.Timer timer;
    /** Recording / timer rows: the short line next to the title (channel, day, length). */
    public String info;
    public Epg now;
    public Epg next;

    /** Guide events loaded so far (sorted by start) and the time they cover. Main thread only. */
    public final List<Epg> events = new ArrayList<>();
    public long eventsFrom, eventsUntil;
    /** When the guide events above were first asked for (elapsed ms); old ones are asked again. */
    public long eventsAt;
    public boolean eventsLoading;

    public static class Epg {
        public String title = "";
        public long begin;   // unix seconds
        public int duration; // seconds
        public String desc = "";
        /** Enigma2 event id (for a timer by event), 0 if unknown. */
        public int id;
        /** A timer on the box for this event: 0 none, 1 recording, 2 zap (watch). */
        public int timer;

        public long end() { return begin + duration; }

        public int progress(long nowSec) {
            if (duration <= 0) return 0;
            long p = (nowSec - begin) * 100 / duration;
            return (int) Math.max(0, Math.min(100, p));
        }
    }
}
