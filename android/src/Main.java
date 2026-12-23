package io.github.surmofficial.snowstake;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ServiceWorkerClient;
import android.webkit.ServiceWorkerController;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import org.json.JSONException;
import org.json.JSONObject;

/** Shows the Snow Stake page over the whole screen. Everything else is in the page itself. */
public class Main extends Activity {
    static final String HOME = "https://snowstake.github.io/ski/", OLD = "https://surmofficial.github.io/caltopo-snowfall/ski/";
    static final int SAVE = 1, OPEN = 2;
    WebView page;
    String saving;                  // the text of a file the page asked to save
    Keep keep;                      // the copies for when there is no connection
    ValueCallback<Uri[]> choosing;  // the page waiting for a file
    boolean failed;
    boolean full;                   // the map is showing, which fills the whole screen
    volatile String going;          // where a tap on a widget leads, until the page has asked
    volatile int top, left, right;  // room the camera needs on each side then, in the page's pixels

    static boolean ours(Uri to) {
        String at = to.toString();
        return at.startsWith(HOME) || at.startsWith(OLD);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) WebView.setWebContentsDebuggingEnabled(true);
        keep = Keep.in(this);
        ServiceWorkerController.getInstance().setServiceWorkerClient(new ServiceWorkerClient() {   // the page's sw.js asks for most files
            @Override public WebResourceResponse shouldInterceptRequest(WebResourceRequest request) { return keep.answer(request.getUrl(), request.getMethod()); }
        });
        if (state == null) going = target(getIntent());
        page = new WebView(this);
        page.setBackgroundColor(getColor(R.color.night));
        WebSettings s = page.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setTextZoom(100);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        page.addJavascriptInterface(new Bridge(), "SnowStakeApp");
        page.setWebViewClient(new Client());
        page.setWebChromeClient(new Chrome());
        FrameLayout frame = new FrameLayout(this);
        frame.addView(page);
        // The page stays clear of the bars, the camera and the keyboard. Its map goes up to every edge,
        // and there the page itself keeps its buttons clear of the camera, see room()
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams w = getWindow().getAttributes();
            w.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30 ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(w);
        }
        frame.setOnApplyWindowInsetsListener((v, in) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(full ? 0 : i.left, full ? 0 : i.top, full ? 0 : i.right, i.bottom);
                if (full) room(i.top, i.left, i.right); else room(0, 0, 0);
                return WindowInsets.CONSUMED;
            }
            boolean camera = Build.VERSION.SDK_INT >= 28 && in.getDisplayCutout() != null;
            int above = Math.max(camera ? in.getDisplayCutout().getSafeInsetTop() : 0, in.getSystemWindowInsetTop());
            int before = Math.max(camera ? in.getDisplayCutout().getSafeInsetLeft() : 0, in.getSystemWindowInsetLeft());
            int after = Math.max(camera ? in.getDisplayCutout().getSafeInsetRight() : 0, in.getSystemWindowInsetRight());
            v.setPadding(full ? 0 : before, full ? 0 : above, full ? 0 : after, in.getSystemWindowInsetBottom());
            if (full) room(above, before, after); else room(0, 0, 0);
            return in.consumeSystemWindowInsets();
        });
        setContentView(frame);
        setBars();
        if (state == null || page.restoreState(state) == null) page.loadUrl(first());
    }

    /** A tap on a widget, while the app is open already */
    @Override protected void onNewIntent(Intent what) {
        super.onNewIntent(what);
        setIntent(what);
        String to = target(what);
        if (to == null) return;
        going = to;
        page.evaluateJavascript("globalThis.fromWidget?.()", null);
    }

    static String target(Intent what) {
        Uri to = what == null ? null : what.getData();
        if (to == null || !"snowstake".equals(to.getScheme()) || !"widget".equals(to.getAuthority())) return null;
        try { return new JSONObject().put("list", to.getQueryParameter("list")).put("place", to.getQueryParameter("place")).toString(); } catch (JSONException never) { return null; }
    }

    /** An app that was updated opens the old address once, which sends the lists kept there on to the new one. */
    String first() {
        SharedPreferences kept = getPreferences(MODE_PRIVATE);
        if (kept.getBoolean("moved", false)) return HOME;
        try {
            PackageInfo me = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (me.firstInstallTime != me.lastUpdateTime) return OLD;
        } catch (PackageManager.NameNotFoundException never) { }
        return HOME;
    }

    /** Hides the status and navigation bars over the map, where a swipe from the edge shows them for a moment. */
    void setBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController bars = getWindow().getInsetsController();
            if (bars == null) return;
            bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            if (full) bars.hide(WindowInsets.Type.systemBars()); else bars.show(WindowInsets.Type.systemBars());
        } else getWindow().getDecorView().setSystemUiVisibility((full ? View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION : 0) | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    /** They can come back with the keyboard or another window */
    @Override public void onWindowFocusChanged(boolean here) { super.onWindowFocusChanged(here); if (here && full) setBars(); }

    void room(int above, int before, int after) {
        float d = getResources().getDisplayMetrics().density;
        int t = (int) Math.ceil(above / d), l = (int) Math.ceil(before / d), r = (int) Math.ceil(after / d);
        if (t == top && l == left && r == right) return;
        top = t; left = l; right = r;
        page.evaluateJavascript("globalThis.cameraRoom?.(" + t + "," + l + "," + r + ")", null);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        page.saveState(state);
    }

    @Override protected void onPause() { super.onPause(); page.onPause(); }
    @Override protected void onResume() { super.onResume(); page.onResume(); keep.resume(); }
    @Override protected void onDestroy() { super.onDestroy(); page.destroy(); }

    /** Back closes an open window of the page first, then goes back in it, then leaves the app. */
    @Override public void onBackPressed() {
        page.evaluateJavascript("(()=>{const d=[...document.querySelectorAll('dialog[open]')].pop();d?.close();return !!d})()", closed -> {
            if ("true".equals(closed)) return;
            if (page.canGoBack()) page.goBack(); else moveTaskToBack(true);
        });
    }

    class Client extends WebViewClient {
        @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) { return keep.answer(request.getUrl(), request.getMethod()); }

        @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri to = request.getUrl();
            if (ours(to)) return false;
            String scheme = to.getScheme();
            if ("https".equals(scheme) || "http".equals(scheme) || "mailto".equals(scheme) || "tel".equals(scheme)) {
                try { startActivity(new Intent(Intent.ACTION_VIEW, to)); }
                catch (RuntimeException none) { say("No app can open that link."); }
            }
            return true;
        }

        @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (!request.isForMainFrame()) return;
            failed = true;
            view.loadDataWithBaseURL(null, "<meta name=viewport content='width=device-width'><body style='margin:0;height:100vh;display:grid;place-content:center;"
                + "gap:20px;background:#070d18;color:#eaf2ff;font:17px/1.5 sans-serif;text-align:center'><div>Snow Stake could not load.<br>Check your connection.</div>"
                + "<a style='color:#06121f;background:#4cc9ff;padding:12px;border-radius:12px;text-decoration:none;font-weight:bold' href='" + first() + "'>Try again</a>", "text/html", "utf-8", null);
        }

        @Override public void onPageFinished(WebView view, String url) {
            if (url == null || !url.startsWith(HOME)) return;
            if (!failed) getPreferences(MODE_PRIVATE).edit().putBoolean("moved", true).apply();
            if (failed) { failed = false; view.clearHistory(); }
        }

        @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            recreate();
            return true;
        }
    }

    class Chrome extends WebChromeClient {
        @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> result, FileChooserParams params) {
            if (choosing != null) choosing.onReceiveValue(null);
            choosing = result;
            Intent pick = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            try { startActivityForResult(pick, OPEN); }
            catch (RuntimeException none) { choosing = null; say("No app can open files."); return false; }
            return true;
        }
    }

    /** What the page can ask of the app. Only the page itself is ever shown here, see ours(). */
    class Bridge {
        /** Tells forward/page.html that this version can go on to the new address */
        @JavascriptInterface public boolean moves() { return true; }
        /** Of the app itself, so that the page can say when there is a newer one */
        @JavascriptInterface public int version() {
            try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionCode; } catch (PackageManager.NameNotFoundException never) { return 0; }
        }
        /** The lists and the unit for snow, for the widgets: see WidgetData */
        @JavascriptInterface public void lists(String text) {
            WidgetData data = new WidgetData(Main.this);
            try { new JSONObject(text); } catch (JSONException e) { return; }
            if (text.equals(data.kept.getString("page", ""))) return;
            data.kept.edit().putString("page", text).apply();
            if (WidgetData.all(Main.this).length > 0) WidgetData.WORK.execute(data::refresh);
        }
        /** For the tests only: asks the home screen to add a widget */
        @JavascriptInterface public boolean tryWidget() {
            return (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0
                && AppWidgetManager.getInstance(Main.this).requestPinAppWidget(new ComponentName(Main.this, Widget.class), null, null);
        }
        /** Where a tap on a widget leads, once: {"list","place"}, or nothing */
        @JavascriptInterface public String going() { String to = going; going = null; return to == null ? "" : to; }
        @JavascriptInterface public int top() { return top; }
        @JavascriptInterface public int left() { return left; }
        @JavascriptInterface public int right() { return right; }

        /** The files to keep for offline use, see Keep. False when it cannot be done */
        @JavascriptInterface public boolean keep(String plan) {
            try { keep.plan(plan); return true; } catch (JSONException | IOException e) { return false; }
        }
        @JavascriptInterface public String kept() {
            keep.resume();
            try { return keep.state().toString(); } catch (JSONException e) { return "{}"; }
        }
        /** Downloads parts of the base map, or deletes them; only when the reader asks */
        @JavascriptInterface public boolean keepMap(String sets) {
            runOnUiThread(Main.this::askNotes);
            try { keep.map(sets); return true; } catch (JSONException | IOException e) { return false; }
        }
        @JavascriptInterface public void dropMap(String start) { keep.unmap(start); }
        /** Ends a download, and leaves what was there before. Versions that have this go on with the screen off */
        @JavascriptInterface public void stopMap(String start) { keep.unask(start); }
        /** Downloads now, whatever the connection */
        @JavascriptInterface public void keepNow() { runOnUiThread(Main.this::askNotes); keep.begin(true); }

        @JavascriptInterface public void full(boolean on) {
            runOnUiThread(() -> {
                if (on == full) return;
                full = on;
                setBars();
                getWindow().getDecorView().requestApplyInsets();
            });
        }

        @JavascriptInterface public void save(String name, String type, String text) {
            runOnUiThread(() -> {
                saving = text;
                Intent to = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("text/csv".equals(type) ? type : "application/octet-stream").putExtra(Intent.EXTRA_TITLE, name);
                try { startActivityForResult(to, SAVE); }
                catch (RuntimeException none) { say("No app can save files."); }
            });
        }
    }

    /** Asked once, with the first large download: its progress shows as a notification. It downloads without that too */
    void askNotes() {
        if (Build.VERSION.SDK_INT < 33 || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED || getPreferences(MODE_PRIVATE).getBoolean("notes", false)) return;
        getPreferences(MODE_PRIVATE).edit().putBoolean("notes", true).apply();
        requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 0);
    }

    @Override protected void onActivityResult(int what, int result, Intent data) {
        Uri at = result == RESULT_OK && data != null ? data.getData() : null;
        if (what == OPEN && choosing != null) {
            choosing.onReceiveValue(at == null ? null : new Uri[]{at});
            choosing = null;
        } else if (what == SAVE) {
            String text = saving;
            saving = null;
            if (at == null || text == null) return;
            try (OutputStream out = getContentResolver().openOutputStream(at, "wt")) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
                say("Saved");
            } catch (Exception e) { say("Could not save the file."); }
        }
    }

    void say(String text) { Toast.makeText(this, text, Toast.LENGTH_SHORT).show(); }
}
