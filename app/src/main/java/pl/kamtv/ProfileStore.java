package pl.kamtv;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;

public final class ProfileStore {
    private ProfileStore() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("kamtv", Context.MODE_PRIVATE);
    }

    public static List<Profile> load(Context c) {
        List<Profile> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString("profiles", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(Profile.fromJson(a.getJSONObject(i)));
        } catch (Exception ignored) { }
        return out;
    }

    public static void save(Context c, List<Profile> list) {
        JSONArray a = new JSONArray();
        try { for (Profile p : list) a.put(p.toJson()); } catch (Exception ignored) { }
        prefs(c).edit().putString("profiles", a.toString()).apply();
    }

    public static Profile find(Context c, String id) {
        for (Profile p : load(c)) if (p.id.equals(id)) return p;
        return null;
    }

    public static void put(Context c, Profile p) {
        List<Profile> list = load(c);
        boolean found = false;
        for (int i = 0; i < list.size(); i++) if (list.get(i).id.equals(p.id)) { list.set(i, p); found = true; }
        if (!found) list.add(p);
        save(c, list);
    }

    public static void remove(Context c, String id) {
        List<Profile> list = load(c);
        for (int i = list.size() - 1; i >= 0; i--) if (list.get(i).id.equals(id)) list.remove(i);
        save(c, list);
    }

    public static int lastChannel(Context c, String profileId) {
        return prefs(c).getInt("last_" + profileId, 0);
    }

    public static String lastGroup(Context c, String profileId) {
        return prefs(c).getString("group_" + profileId, "");
    }

    public static void setLastGroup(Context c, String profileId, String group) {
        prefs(c).edit().putString("group_" + profileId, group).apply();
    }

    /** IPTV channel order per group: 0 = as in the playlist, 1 = A–Z, 2 = Z–A. */
    public static int sortMode(Context c, String profileId, String group) {
        return c.getSharedPreferences("kamtv_sort", Context.MODE_PRIVATE).getInt(profileId + "|" + group, 0);
    }

    public static void setSortMode(Context c, String profileId, String group, int mode) {
        c.getSharedPreferences("kamtv_sort", Context.MODE_PRIVATE).edit().putInt(profileId + "|" + group, mode).apply();
    }

    /** A new playlist was saved for the profile: the orders chosen for the old one are forgotten. */
    public static void clearSortModes(Context c, String profileId) {
        SharedPreferences sp = c.getSharedPreferences("kamtv_sort", Context.MODE_PRIVATE);
        SharedPreferences.Editor ed = sp.edit();
        for (String k : sp.getAll().keySet()) if (k.startsWith(profileId + "|")) ed.remove(k);
        ed.apply();
    }

    public static void setLastChannel(Context c, String profileId, int index) {
        prefs(c).edit().putInt("last_" + profileId, index).apply();
    }
}
