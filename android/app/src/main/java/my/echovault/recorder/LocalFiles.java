package my.echovault.recorder;

import android.content.Context;
import android.net.Uri;
import android.webkit.WebResourceResponse;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * Serves the bundled web app and the widget inbox at https://appassets.androidplatform.net/,
 * so EchoVault runs from a secure https origin with its own storage.
 *   /inbox/NAME  -> files/inbox/NAME (widget recordings)
 *   /anything    -> assets/web/anything
 * Everything else (CDNs, Hugging Face) goes to the network as usual.
 */
final class LocalFiles {
    private LocalFiles() {}

    static File inboxDir(Context context) {
        File dir = new File(context.getFilesDir(), "inbox");
        if (!dir.exists()) //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        return dir;
    }

    /** Recordings the page hasn't taken in yet. */
    static boolean inboxWaiting(Context context) {
        File[] files = inboxDir(context).listFiles((d, name) -> name.endsWith(".m4a") && !name.startsWith("."));
        return files != null && files.length > 0;
    }

    static boolean safeName(String name) {
        return name != null && !name.isEmpty() && !name.contains("/") && !name.contains("\\") && !name.startsWith(".");
    }

    static WebResourceResponse serve(Context context, Uri url) {
        if (!MainActivity.HOST.equals(url.getHost()) || !"https".equals(url.getScheme())) return null;
        String path = url.getPath();
        if (path == null || path.isEmpty() || "/".equals(path)) path = "/index.html";
        try {
            if (path.startsWith("/inbox/")) {
                String name = Uri.decode(path.substring("/inbox/".length()));
                if (!safeName(name)) return notFound();
                File f = new File(inboxDir(context), name);
                if (!f.isFile()) return notFound();
                Map<String, String> headers = new HashMap<>();
                headers.put("Cache-Control", "no-store");
                return new WebResourceResponse("audio/mp4", null, 200, "OK", headers, new FileInputStream(f));
            }
            String rel = path.substring(1);
            if (rel.contains("..")) return notFound();
            InputStream in = context.getAssets().open("web/" + rel);
            String mime = mimeFor(rel);
            String enc = mime.startsWith("text/") || mime.contains("json") || mime.contains("javascript") ? "utf-8" : null;
            Map<String, String> headers = new HashMap<>();
            headers.put("Cache-Control", "no-cache");
            return new WebResourceResponse(mime, enc, 200, "OK", headers, in);
        } catch (IOException e) {
            return notFound();
        }
    }

    private static WebResourceResponse notFound() {
        return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", new HashMap<>(),
                new java.io.ByteArrayInputStream(new byte[0]));
    }

    private static String mimeFor(String name) {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        if (n.endsWith(".html")) return "text/html";
        if (n.endsWith(".js")) return "application/javascript";
        if (n.endsWith(".json")) return "application/json";
        if (n.endsWith(".webmanifest")) return "application/manifest+json";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".svg")) return "image/svg+xml";
        if (n.endsWith(".css")) return "text/css";
        return "application/octet-stream";
    }
}
