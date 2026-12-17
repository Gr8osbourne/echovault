package my.echovault.recorder;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.function.Consumer;

/**
 * Gets recordings written out and their reminders set with EchoVault closed. It runs the app's own
 * page with nothing on screen (index.html?bg=1), so notes are read exactly as they are in the app,
 * and asks it every second how far it is (__evWork). When the app's window exists, its page does the
 * work instead: there are never two. The caller (RecorderService or WriteOutJob) keeps the app alive.
 * Everything here runs on the main thread.
 */
final class BackgroundWork {
    static final String DONE = "done";
    /** Notes still wait: no internet, or Gemini didn't answer. Worth trying again. */
    static final String LEFT = "left";
    /** Notes wait and only the app can write them out (no Gemini key). */
    static final String APP = "app";

    private static final String TAG = "EchoVaultWork";
    private static final long MAX_MS = 5 * 60_000L;
    private static final long MAX_IN_APP_MS = 10 * 60_000L; // the phone's own model can be slow
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static BackgroundWork running;

    private final Context app;
    private final List<Consumer<String>> callers = new ArrayList<>();
    private final PowerManager.WakeLock wake;
    private long until;
    private WebView web;
    private NativeBridge bridge;
    private String last = "";
    private int calm = 0;

    private BackgroundWork(Context context) {
        app = context.getApplicationContext();
        PowerManager pm = app.getSystemService(PowerManager.class);
        wake = pm == null ? null : pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "echovault:writeout");
        if (wake != null) wake.setReferenceCounted(false);
    }

    /** Writes out what's waiting, then calls back with DONE, LEFT or APP. */
    static void run(Context context, Consumer<String> whenDone) {
        boolean first = running == null;
        if (first) running = new BackgroundWork(context);
        BackgroundWork w = running;
        w.callers.add(whenDone);
        w.calm = 0;
        w.until = SystemClock.elapsedRealtime() + (MainActivity.page() != null ? MAX_IN_APP_MS : MAX_MS);
        if (w.wake != null) w.wake.acquire(MAX_IN_APP_MS);
        if (first) {
            MAIN.postDelayed(w::poll, 1000);
            if (MainActivity.page() == null) w.open();
        }
        w.eval("window.__evPullInbox && window.__evPullInbox(); window.__evWriteWaiting && window.__evWriteWaiting()");
    }

    /** The app's window is opening: its page takes over. A note half done is still waiting there. */
    static void handOver() {
        if (running != null) running.close();
    }

    static boolean isRunning() {
        return running != null;
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void open() {
        Log.i(TAG, "starting the page with no window");
        try {
            web = new WebView(app);
            MainActivity.settings(web);
            web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
            bridge = new NativeBridge(app, null, web);
            web.addJavascriptInterface(bridge, "EchoVaultNative");
            web.setWebViewClient(new WebViewClient() {
                @Override
                public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                    WebResourceResponse local = LocalFiles.serve(app, request.getUrl());
                    return local != null ? local : unseen(request.getUrl());
                }

                @Override
                public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    return true; // it never leaves its own page
                }

                @Override
                public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                    if (view == web) finish(LEFT);
                    return true;
                }
            });
            web.loadUrl(MainActivity.START_URL + "?bg=1");
        } catch (RuntimeException e) { // WebView being updated, say
            Reminders.log(app, "couldn't write out in the background: " + e.getMessage());
            MAIN.post(() -> finish(LEFT));
        }
    }

    /** Styles and fonts nobody sees: not fetched. */
    private static WebResourceResponse unseen(Uri url) {
        String host = String.valueOf(url.getHost());
        boolean styles = host.equals("cdn.tailwindcss.com");
        if (!styles && !host.startsWith("fonts.")) return null;
        byte[] body = (styles ? "window.tailwind={}" : "").getBytes(StandardCharsets.UTF_8);
        return new WebResourceResponse(styles ? "application/javascript" : "text/css", "utf-8", 200, "OK",
                new HashMap<>(), new ByteArrayInputStream(body));
    }

    private void eval(String js) {
        WebView page = web != null ? web : MainActivity.page();
        if (page != null) page.evaluateJavascript(js, null);
    }

    private void poll() {
        if (running != this) return;
        if (SystemClock.elapsedRealtime() > until) {
            finish(LEFT);
            return;
        }
        WebView page = web != null ? web : MainActivity.page();
        if (page == null) { // the app's window was closed while its page was at it
            open();
        } else {
            page.evaluateJavascript("window.__evWork ? window.__evWork() : ''", v -> {
                if (running != this) return;
                String s = v == null ? "" : v.replace("\"", "");
                boolean rest = DONE.equals(s) || LEFT.equals(s) || APP.equals(s);
                calm = rest && s.equals(last) ? calm + 1 : rest ? 1 : 0;
                last = s;
                if (calm >= 3) finish(s); // what it just saved has reached the widget and the alarms
            });
        }
        MAIN.postDelayed(this::poll, 1000);
    }

    private void close() {
        if (bridge != null) bridge.shutdown();
        bridge = null;
        if (web != null) web.destroy();
        web = null;
        calm = 0;
    }

    private void finish(String how) {
        if (running != this) return;
        running = null;
        boolean own = web != null;
        close();
        Log.i(TAG, "finished: " + how + (own ? ", with no window" : ", in the app's window"));
        if (wake != null && wake.isHeld()) wake.release();
        for (Consumer<String> c : callers) c.accept(how);
    }
}
