package pl.kamtv;

import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Looks for Enigma2 (OpenWebif) or TVHeadend servers on the local /24 network. */
public final class Discovery {
    private Discovery() {}

    public static String localIPv4() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    /** Returns [address, description] for each server found. */
    public static List<String[]> scan(boolean tvh, int port, Net.Auth auth) {
        List<String[]> out = new ArrayList<>();
        String local = localIPv4();
        if (local == null) return out;
        String prefix = local.substring(0, local.lastIndexOf('.') + 1);
        ExecutorService ex = Executors.newFixedThreadPool(32);
        List<Future<String[]>> fs = new ArrayList<>();
        for (int i = 1; i < 255; i++) {
            final String ip = prefix + i;
            if (ip.equals(local)) continue;
            fs.add(ex.submit(() -> tvh ? probeTvh(ip, port, auth) : probeE2(ip, port, auth)));
        }
        for (Future<String[]> f : fs) {
            try {
                String[] r = f.get(6, TimeUnit.SECONDS);
                if (r != null) out.add(r);
            } catch (Exception ignored) { }
        }
        ex.shutdownNow();
        return out;
    }

    private static boolean open(String ip, int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(ip, port), 400);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static String url(String ip, int port, String path) {
        return "http://" + ip + (port == 80 ? "" : ":" + port) + path;
    }

    private static String[] probeE2(String ip, int port, Net.Auth auth) {
        if (!open(ip, port)) return null;
        try {
            HttpURLConnection c = Net.connect(url(ip, port, "/api/about"), auth, 3000);
            try {
                int code = c.getResponseCode();
                if (code == 401) return new String[]{ip, "Urządzenie z hasłem (wpisz login i hasło, potem szukaj ponownie)"};
                if (code != 200) return null;
                JSONObject info = new JSONObject(read(c)).optJSONObject("info");
                if (info == null) return null;
                return new String[]{ip, (info.optString("brand") + " " + info.optString("model")).trim()
                        + "  ·  " + info.optString("imagedistro") + " " + info.optString("imagever")};
            } finally {
                c.disconnect();
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static String[] probeTvh(String ip, int port, Net.Auth auth) {
        if (!open(ip, port)) return null;
        try {
            HttpURLConnection c = Net.connect(url(ip, port, "/api/serverinfo"), auth, 3000);
            try {
                int code = c.getResponseCode();
                String www = c.getHeaderField("WWW-Authenticate");
                if (code == 401 || code == 403) {
                    if (www != null && www.toLowerCase().contains("tvheadend") || code == 403)
                        return new String[]{ip, "TVHeadend z hasłem (wpisz login i hasło, potem szukaj ponownie)"};
                    return null;
                }
                if (code != 200) return null;
                JSONObject o = new JSONObject(read(c));
                if (!"Tvheadend".equalsIgnoreCase(o.optString("name"))) return null;
                return new String[]{ip, "Tvheadend " + o.optString("sw_version")};
            } finally {
                c.disconnect();
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static String read(HttpURLConnection c) throws IOException {
        byte[] b = new byte[65536];
        int got = 0, n;
        try (java.io.InputStream in = c.getInputStream()) {
            while (got < b.length && (n = in.read(b, got, b.length - got)) > 0) got += n;
        }
        return new String(b, 0, got, StandardCharsets.UTF_8);
    }
}
