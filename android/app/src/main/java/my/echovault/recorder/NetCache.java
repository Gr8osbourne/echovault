package my.echovault.recorder;

import android.content.Context;
import android.net.Uri;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;

/**
 * Keeps the phone's speech model on the phone (v0.20). The first time the app loads the
 * transcription library (cdn.jsdelivr.net) and a Whisper model (huggingface.co) while online,
 * each file is saved under files/netcache as it streams in. After that the same requests are
 * answered from the phone, so the phone's model works in airplane mode and survives the
 * browser cache being trimmed. "Clear storage" in Android's app info removes it, like any app data.
 * Only plain GET requests for complete 200 answers are kept; anything else goes to the network.
 */
final class NetCache {
    private NetCache() {}

    static File dir(Context context) {
        File d = new File(context.getFilesDir(), "netcache");
        if (!d.exists()) //noinspection ResultOfMethodCallIgnored
            d.mkdirs();
        return d;
    }

    static boolean handles(Uri url) {
        if (url == null || !"https".equals(url.getScheme())) return false;
        String host = url.getHost();
        String path = url.getPath() == null ? "" : url.getPath();
        if (host == null) return false;
        if (host.equals("cdn.jsdelivr.net")) {
            return path.startsWith("/npm/@huggingface/transformers") || path.startsWith("/npm/onnxruntime-web");
        }
        return host.equals("huggingface.co") || host.endsWith(".huggingface.co") || host.endsWith(".hf.co");
    }

    static String key(String url) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] h = md.digest(url.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 20; i++) sb.append(String.format("%02x", h[i]));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(url.hashCode());
        }
    }

    static boolean has(Context context, String url) {
        return new File(dir(context), key(url)).isFile();
    }

    static long totalBytes(Context context) {
        long n = 0;
        File[] files = dir(context).listFiles();
        if (files != null) for (File f : files) if (f.isFile()) n += f.length();
        return n;
    }

    /** Removes half-written downloads left by an interrupted run. */
    static void cleanPartials(Context context) {
        File[] files = dir(context).listFiles();
        if (files != null) for (File f : files) if (f.getName().endsWith(".part")) //noinspection ResultOfMethodCallIgnored
            f.delete();
    }

    private static Map<String, String> headers(long length) {
        Map<String, String> h = new HashMap<>();
        // The app's page (appassets.androidplatform.net) reads these across origins.
        h.put("Access-Control-Allow-Origin", "*");
        h.put("Cache-Control", "public, max-age=31536000");
        if (length >= 0) h.put("Content-Length", String.valueOf(length));
        return h;
    }

    private static String mimeOf(String contentType) {
        if (contentType == null || contentType.isEmpty()) return "application/octet-stream";
        int semi = contentType.indexOf(';');
        return (semi >= 0 ? contentType.substring(0, semi) : contentType).trim();
    }

    private static String readSmall(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) Math.min(f.length(), 256)];
            int n = in.read(b);
            return n > 0 ? new String(b, 0, n, StandardCharsets.UTF_8).trim() : "";
        } catch (IOException e) {
            return "";
        }
    }

    /** Called on WebView's background thread. Returns null to let WebView use the network itself. */
    static WebResourceResponse serve(Context context, WebResourceRequest request) {
        if (request == null || !"GET".equalsIgnoreCase(request.getMethod())) return null;
        Uri uri = request.getUrl();
        if (!handles(uri)) return null;
        Map<String, String> reqHeaders = request.getRequestHeaders();
        if (reqHeaders != null) {
            for (String k : reqHeaders.keySet()) if ("range".equalsIgnoreCase(k)) return null;
        }
        String url = uri.toString();
        File body = new File(dir(context), key(url));
        File type = new File(dir(context), key(url) + ".type");
        try {
            if (body.isFile()) {
                return new WebResourceResponse(mimeOf(readSmall(type)), null, 200, "OK",
                        headers(body.length()), new FileInputStream(body));
            }
        } catch (IOException e) {
            return null;
        }

        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(60000);
            conn.setRequestProperty("Accept", "*/*");
            int code = conn.getResponseCode();
            if (code != 200) {
                conn.disconnect();
                return null; // let WebView ask the network itself and see the real answer
            }
            String contentType = conn.getContentType();
            long length = conn.getContentLengthLong();
            String enc = conn.getContentEncoding();
            if (enc != null && !enc.equalsIgnoreCase("identity")) {
                // A compressed body can't be stored as-is with its length; let WebView handle it.
                conn.disconnect();
                return null;
            }
            File part = new File(dir(context), key(url) + "." + System.nanoTime() + ".part");
            InputStream tee = new TeeStream(conn, conn.getInputStream(), part, body, type, contentType, length);
            return new WebResourceResponse(mimeOf(contentType), null, 200, "OK", headers(length), tee);
        } catch (IOException | RuntimeException e) {
            if (conn != null) conn.disconnect();
            return null; // offline or failed: WebView tries the network and reports the error
        }
    }

    /** Passes the download to WebView while writing it to disk; keeps the file only if complete. */
    private static final class TeeStream extends InputStream {
        private final HttpURLConnection conn;
        private final InputStream in;
        private final File part, body, type;
        private final String contentType;
        private final long expected;
        private FileOutputStream out;
        private long written;
        private boolean done;

        TeeStream(HttpURLConnection conn, InputStream in, File part, File body, File type,
                  String contentType, long expected) {
            this.conn = conn;
            this.in = in;
            this.part = part;
            this.body = body;
            this.type = type;
            this.contentType = contentType;
            this.expected = expected;
            try {
                this.out = new FileOutputStream(part);
            } catch (IOException e) {
                this.out = null;
            }
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n <= 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = in.read(b, off, len);
            if (n > 0) {
                written += n;
                if (out != null) {
                    try { out.write(b, off, n); } catch (IOException e) { dropFile(); }
                }
            } else if (n < 0) {
                finish();
            }
            return n;
        }

        private void dropFile() {
            if (out != null) {
                try { out.close(); } catch (IOException ignored) {}
                out = null;
            }
            //noinspection ResultOfMethodCallIgnored
            part.delete();
        }

        private void finish() {
            if (done) return;
            done = true;
            if (out == null) return;
            try {
                out.close();
                out = null;
                if (expected < 0 || written == expected) {
                    try (FileOutputStream t = new FileOutputStream(type)) {
                        t.write((contentType == null ? "" : contentType).getBytes(StandardCharsets.UTF_8));
                    }
                    if (!part.renameTo(body)) //noinspection ResultOfMethodCallIgnored
                        part.delete();
                } else {
                    //noinspection ResultOfMethodCallIgnored
                    part.delete();
                }
            } catch (IOException e) {
                dropFile();
            }
        }

        @Override
        public void close() throws IOException {
            if (!done) {
                done = true;
                dropFile(); // stopped before the end: keep nothing
            }
            try { in.close(); } finally { conn.disconnect(); }
        }
    }
}
