package pl.kamtv;

import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Net {
    private Net() {}

    /** Login for one server: HTTP Basic until the server asks for Digest, then Digest. */
    public static final class Auth {
        final String user, pass;
        private String realm, nonce, opaque, qop;
        private int nc;

        public Auth(String user, String pass) {
            this.user = user == null ? "" : user;
            this.pass = pass == null ? "" : pass;
        }

        public boolean empty() { return user.isEmpty(); }

        public String basic() {
            if (empty()) return null;
            String raw = user + ":" + pass;
            return "Basic " + Base64.encodeToString(raw.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        }

        synchronized String header(String method, URL url) {
            if (empty()) return null;
            if (nonce == null) return basic();
            String uri = url.getFile().isEmpty() ? "/" : url.getFile();
            String ha1 = md5(user + ":" + realm + ":" + pass), ha2 = md5(method + ":" + uri);
            StringBuilder sb = new StringBuilder("Digest username=\"").append(user).append("\", realm=\"").append(realm)
                    .append("\", nonce=\"").append(nonce).append("\", uri=\"").append(uri).append('"');
            if (qop != null) {
                String ncs = String.format(Locale.ROOT, "%08x", ++nc);
                String cnonce = Long.toHexString(new SecureRandom().nextLong());
                sb.append(", qop=auth, nc=").append(ncs).append(", cnonce=\"").append(cnonce).append('"')
                        .append(", response=\"").append(md5(ha1 + ":" + nonce + ":" + ncs + ":" + cnonce + ":auth:" + ha2)).append('"');
            } else {
                sb.append(", response=\"").append(md5(ha1 + ":" + nonce + ":" + ha2)).append('"');
            }
            if (opaque != null) sb.append(", opaque=\"").append(opaque).append('"');
            return sb.toString();
        }

        /** Returns true when the challenge is a (new) Digest challenge worth retrying with. */
        synchronized boolean challenge(String www) {
            if (www == null || !www.regionMatches(true, 0, "Digest", 0, 6) || empty()) return false;
            Map<String, String> m = new HashMap<>();
            Matcher mt = Pattern.compile("(\\w+)=(?:\"([^\"]*)\"|([^,\\s]+))").matcher(www.substring(6));
            while (mt.find()) m.put(mt.group(1).toLowerCase(Locale.ROOT), mt.group(2) != null ? mt.group(2) : mt.group(3));
            String newNonce = m.get("nonce");
            boolean stale = "true".equalsIgnoreCase(m.get("stale"));
            if (newNonce == null || (newNonce.equals(nonce) && !stale)) return false;
            realm = m.get("realm");
            nonce = newNonce;
            opaque = m.get("opaque");
            String q = m.get("qop");
            qop = q != null && q.contains("auth") ? "auth" : null;
            nc = 0;
            return true;
        }
    }

    static String md5(String s) {
        try {
            byte[] d = MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(Locale.ROOT, "%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static HttpURLConnection open(String url, Auth auth, int timeoutMs) throws IOException {
        return open(url, auth, Math.min(timeoutMs, 4000), timeoutMs);
    }

    /** connectMs: home servers answer fast (4 s, then the remote address is tried); internet IPTV may need longer. */
    public static HttpURLConnection open(String url, Auth auth, int connectMs, int readMs) throws IOException {
        URL u = new URL(url);
        HttpURLConnection c = (HttpURLConnection) u.openConnection();
        c.setConnectTimeout(connectMs);
        c.setReadTimeout(readMs);
        c.setUseCaches(false);
        String hd = auth == null ? null : auth.header("GET", u);
        if (hd != null) c.setRequestProperty("Authorization", hd);
        return c;
    }

    /** Opens a connection and answers a Digest challenge once. The caller disconnects. */
    public static HttpURLConnection connect(String url, Auth auth, int timeoutMs) throws IOException {
        HttpURLConnection c = open(url, auth, timeoutMs);
        if (c.getResponseCode() == 401 && auth != null && auth.challenge(c.getHeaderField("WWW-Authenticate"))) {
            c.disconnect();
            c = open(url, auth, timeoutMs);
        }
        return c;
    }

    /** Internet servers (IPTV): 15 s to connect, readMs between data. */
    public static HttpURLConnection connect(String url, Auth auth, int connectMs, int readMs) throws IOException {
        HttpURLConnection c = open(url, auth, connectMs, readMs);
        if (c.getResponseCode() == 401 && auth != null && auth.challenge(c.getHeaderField("WWW-Authenticate"))) {
            c.disconnect();
            c = open(url, auth, connectMs, readMs);
        }
        return c;
    }

    /** Text from an internet server that may be slow (IPTV panels). */
    public static String textSlow(String url, int readMs) throws IOException {
        HttpURLConnection c = connect(url, null, 15000, readMs);
        try {
            int code = c.getResponseCode();
            if (code == 401) throw new IOException("Błędny login lub hasło (401)");
            if (code == 403) throw new IOException("Serwer odmówił dostępu (403)");
            if (code != 200) throw new IOException("HTTP " + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            c.disconnect();
        }
    }

    public static byte[] bytes(String url, Auth auth, int timeoutMs) throws IOException {
        HttpURLConnection c = connect(url, auth, timeoutMs);
        try {
            int code = c.getResponseCode();
            if (code == 401) throw new IOException("Błędny login lub hasło (401)");
            if (code == 403) throw new IOException("Brak uprawnień (403)");
            if (code != 200) throw new IOException("HTTP " + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                return out.toByteArray();
            }
        } finally {
            c.disconnect();
        }
    }

    public static String text(String url, Auth auth, int timeoutMs) throws IOException {
        return new String(bytes(url, auth, timeoutMs), StandardCharsets.UTF_8);
    }
}
