package my.echovault.recorder;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * EchoVault itself: the web app (bundled in assets/web) in a WebView, plus the native pieces
 * WebView lacks (speech, read aloud, calendar, other apps) and the widget's inbox.
 */
public class MainActivity extends Activity {
    static final String HOST = "appassets.androidplatform.net";

    private android.net.ConnectivityManager.NetworkCallback netCallback;

    // Tells the page when the phone goes online or offline (WebView's own events aren't reliable),
    // so waiting notes are written out with Gemini as soon as the connection is back.
    private void watchNetwork() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return;
            netCallback = new android.net.ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(android.net.Network network) { netEvent("online"); }
                @Override public void onLost(android.net.Network network) { netEvent("offline"); }
            };
            cm.registerDefaultNetworkCallback(netCallback);
        } catch (RuntimeException ignored) {
            netCallback = null;
        }
    }

    private void netEvent(String type) {
        runOnUiThread(() -> {
            if (web != null) web.evaluateJavascript("window.dispatchEvent(new Event('" + type + "'))", null);
        });
    }
    static final String START_URL = "https://" + HOST + "/index.html";
    private static final int REQ_PERMS = 1;
    private static final int REQ_FILES = 2;
    private static final String PREFS = "echovault_app";
    private static final String KEY_WIDGET_OFFERED = "widgetOffered";

    /** The app's window, also while it's in the background; null when it's closed. */
    private static MainActivity current;

    static WebView page() {
        return current == null ? null : current.web;
    }

    private WebView web;
    private NativeBridge bridge;
    private PermissionRequest pendingWebPermission;
    private ValueCallback<Uri[]> pendingFileCallback;
    private boolean pageReady = false;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        current = this;
        BackgroundWork.handOver();
        RecorderService.createChannels(this);
        Reminders.createChannel(this);
        MorningBrief.schedule(this);
        // Redraw home-screen widgets with this version's look (also covers an update that the
        // package-replaced broadcast missed).
        try { RecordWidgetProvider.updateAll(this); } catch (Exception ignored) {}
        try { RemindersWidgetProvider.updateAll(this); } catch (Exception ignored) {}

        FrameLayout root = new FrameLayout(this);
        rootView = root;
        int startBg = ThemeColors.isDark(this) ? 0xFF121316 : 0xFFF8F9FB;
        root.setBackgroundColor(startBg);
        web = new WebView(this);
        web.setBackgroundColor(startBg);
        root.addView(web, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        applyInsets(root);
        setContentView(root);

        settings(web);

        NetCache.cleanPartials(this);
        watchNetwork();
        bridge = new NativeBridge(this, this, web);
        web.addJavascriptInterface(bridge, "EchoVaultNative");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                WebResourceResponse local = LocalFiles.serve(MainActivity.this, request.getUrl());
                if (local != null) return local;
                return NetCache.serve(MainActivity.this, request);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri url = request.getUrl();
                if (HOST.equals(url.getHost())) return false;
                openExternal(url.toString());
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                pageReady = true;
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(PermissionRequest request) {
                runOnUiThread(() -> handleWebPermission(request));
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (pendingFileCallback != null) pendingFileCallback.onReceiveValue(null);
                pendingFileCallback = callback;
                try {
                    Intent pick = params.createIntent();
                    if (params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) {
                        pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    }
                    startActivityForResult(pick, REQ_FILES);
                    return true;
                } catch (ActivityNotFoundException e) {
                    pendingFileCallback = null;
                    return false;
                }
            }
        });

        // Not when Android brings the screen back by itself or from Recents: that repeats an old tap.
        if (savedInstanceState == null && (getIntent().getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) {
            noteWidgetOpen(getIntent());
        }
        if (savedInstanceState != null) {
            web.restoreState(savedInstanceState);
        } else {
            web.loadUrl(START_URL);
        }
        askPermissionsIfNeeded();
    }

    // ---- Opened from the Reminders widget ----

    @SuppressLint("SetJavaScriptEnabled")
    static void settings(WebView web) {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setSupportMultipleWindows(false);
    }

    private String widgetOpen = "";

    private synchronized void noteWidgetOpen(Intent intent) {
        String what = intent == null ? null : intent.getStringExtra(RemindersWidgetProvider.EXTRA_OPEN_NOTE);
        if (what != null) widgetOpen = what;
    }

    /** Called by the page (on its own thread) when it's ready to show something. */
    synchronized String takeWidgetOpen() {
        String what = widgetOpen;
        widgetOpen = "";
        return what;
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        noteWidgetOpen(intent);
        // If the page is still loading, it asks by itself once its notes are in.
        web.evaluateJavascript("window.__evOpenFromWidget && window.__evOpenFromWidget()", null);
    }

    /** On the screen now; the page can also be writing out a note in the background. */
    static volatile boolean visible = false;

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        web.onResume();
        RecordWidgetProvider.updateAll(this);
        if (pageReady) {
            pullInbox();
            web.evaluateJavascript("window.__evApplyWidgetDone && window.__evApplyWidgetDone()", null);
        }
    }

    @Override
    protected void onPause() {
        visible = false;
        web.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (netCallback != null) {
            try {
                ((android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE)).unregisterNetworkCallback(netCallback);
            } catch (RuntimeException ignored) {}
            netCallback = null;
        }
        if (current == this) current = null;
        if (bridge != null) bridge.shutdown();
        if (web != null) web.destroy();
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        web.saveState(outState);
    }

    private void pullInbox() {
        web.evaluateJavascript("window.__evPullInbox && window.__evPullInbox()", null);
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        web.evaluateJavascript("(window.__evBack && window.__evBack()) ? 1 : 0", value -> {
            if ("1".equals(value)) return;
            moveTaskToBack(true);
        });
    }

    void openExternal(String url) {
        try {
            Intent i = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
            i.addCategory(Intent.CATEGORY_BROWSABLE);
            i.setComponent(null);
            i.setSelector(null);
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "No app can open this link.", Toast.LENGTH_SHORT).show();
        }
    }

    // ---- Permissions ----

    private void askPermissionsIfNeeded() {
        List<String> need = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!need.isEmpty()) {
            requestPermissions(need.toArray(new String[0]), REQ_PERMS);
        } else {
            offerWidgetOnce();
        }
    }

    private void handleWebPermission(PermissionRequest request) {
        boolean wantsMic = false;
        for (String r : request.getResources()) {
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)) wantsMic = true;
        }
        if (!wantsMic) {
            request.deny();
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            request.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
        } else {
            if (pendingWebPermission != null) pendingWebPermission.deny();
            pendingWebPermission = request;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERMS);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        boolean mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        if (pendingWebPermission != null) {
            if (mic) pendingWebPermission.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
            else pendingWebPermission.deny();
            pendingWebPermission = null;
        }
        RecordWidgetProvider.updateAll(this);
        if (mic) {
            offerWidgetOnce();
        } else {
            Toast.makeText(this, "EchoVault needs the microphone to record. You can allow it in Settings > Apps > EchoVault.", Toast.LENGTH_LONG).show();
        }
    }

    // ---- Widget ----

    private void offerWidgetOnce() {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (prefs.getBoolean(KEY_WIDGET_OFFERED, false)) return;
        AppWidgetManager mgr = getSystemService(AppWidgetManager.class);
        if (mgr == null || !mgr.isRequestPinAppWidgetSupported()) return;
        int[] existing = mgr.getAppWidgetIds(new ComponentName(this, RecordWidgetProvider.class));
        if (existing != null && existing.length > 0) return;
        prefs.edit().putBoolean(KEY_WIDGET_OFFERED, true).apply();
        new AlertDialog.Builder(this)
                .setTitle("Add the Record widget?")
                .setMessage("Tap it on your home screen to record a note without opening EchoVault. Tap again to stop. It's written out and its reminder set even when EchoVault is closed.")
                .setPositiveButton("Add widget", (d, w) -> pinWidget())
                .setNegativeButton("Not now", null)
                .show();
    }

    void pinWidget() {
        pin(RecordWidgetProvider.class);
    }

    void pinRemindersWidget() {
        pin(RemindersWidgetProvider.class);
    }

    private void pin(Class<?> provider) {
        AppWidgetManager mgr = getSystemService(AppWidgetManager.class);
        if (mgr != null && mgr.isRequestPinAppWidgetSupported()) {
            mgr.requestPinAppWidget(new ComponentName(this, provider), null, null);
        } else {
            Toast.makeText(this, "Long-press the home screen, tap Widgets, and find EchoVault.", Toast.LENGTH_LONG).show();
        }
    }

    // ---- File picker (EchoVault's Import button) ----

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_FILES || pendingFileCallback == null) return;
        Uri[] result = null;
        if (resultCode == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                int n = data.getClipData().getItemCount();
                result = new Uri[n];
                for (int i = 0; i < n; i++) result[i] = data.getClipData().getItemAt(i).getUri();
            } else if (data.getData() != null) {
                result = new Uri[]{data.getData()};
            }
        }
        pendingFileCallback.onReceiveValue(result);
        pendingFileCallback = null;
    }

    private View rootView;

    /** Called from the page once it has picked its colours. */
    void setSystemBars(String color, boolean lightBars) {
        try {
            int c = Color.parseColor(color);
            if (rootView != null) rootView.setBackgroundColor(c);
            if (web != null) web.setBackgroundColor(c);
        } catch (IllegalArgumentException ignored) {
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && getWindow().getInsetsController() != null) {
            int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            getWindow().getInsetsController().setSystemBarsAppearance(lightBars ? mask : 0, mask);
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // Dark theme switched on or off (uiMode is handled here, so the page isn't reloaded).
        if (web != null) web.evaluateJavascript("window.__evApplyTheme && window.__evApplyTheme()", null);
        try { RecordWidgetProvider.updateAll(this); } catch (Exception ignored) {}
        try { RemindersWidgetProvider.updateAll(this); } catch (Exception ignored) {}
    }

    private void applyInsets(View root) {
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top, bottom, left, right;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                top = i.top; bottom = i.bottom; left = i.left; right = i.right;
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
                left = insets.getSystemWindowInsetLeft();
                right = insets.getSystemWindowInsetRight();
            }
            v.setPadding(left, top, right, bottom);
            return insets;
        });
    }
}
