package com.vale.filtrotinder;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

/**
 * Guscio minimo: mostra la parte web (GitHub Pages) e le dà accesso al servizio.
 * Grafica e regole si cambiano sul web, senza reinstallare l'app.
 */
public class MainActivity extends Activity {

    private WebView web;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        try { getWindow().setStatusBarColor(Color.rgb(250, 247, 244)); } catch (Exception ignored) { }

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setCacheMode(online() ? WebSettings.LOAD_NO_CACHE : WebSettings.LOAD_CACHE_ELSE_NETWORK);
        web.addJavascriptInterface(new Bridge(), "Android");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String u = r.getUrl().toString();
                if (u.startsWith(Store.BASE_URL)) return false;
                startActivity(new Intent(Intent.ACTION_VIEW, r.getUrl()));   // link esterni → browser
                return true;
            }
        });
        setContentView(web);
        web.loadUrl(Store.BASE_URL + "?t=" + System.currentTimeMillis());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.evaluateJavascript("window.onAppResume && window.onAppResume()", null);
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    private boolean online() {
        try {
            ConnectivityManager cm = getSystemService(ConnectivityManager.class);
            NetworkCapabilities nc = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
            return nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Exception e) {
            return true;
        }
    }

    /** Funzioni chiamabili dalla pagina web come Android.nome(). */
    public class Bridge {
        @JavascriptInterface public boolean serviceOn() { return SwipeService.instance != null; }

        @JavascriptInterface public boolean tinderInstalled() {
            return getPackageManager().getLaunchIntentForPackage("com.tinder") != null;
        }

        @JavascriptInterface public int nativeVersion() { return Store.NATIVE_VERSION; }

        @JavascriptInterface public void openAccessibility() {
            runOnUiThread(() -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        }

        @JavascriptInterface public void openAppInfo() {
            runOnUiThread(() -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()))));
        }

        @JavascriptInterface public String start() {
            SwipeService sv = SwipeService.instance;
            if (sv == null) return "Prima attiva il servizio";
            if (!tinderInstalled()) return "Tinder non trovato su questo telefono";
            runOnUiThread(sv::startRun);
            return "";
        }

        @JavascriptInterface public String getKeywords() { return Store.get(MainActivity.this, Store.KEYWORDS); }

        @JavascriptInterface public void setKeywords(String json) { Store.put(MainActivity.this, Store.KEYWORDS, json); }

        @JavascriptInterface public String getSetting(String k, String def) { return Store.setting(MainActivity.this, k, def); }

        @JavascriptInterface public void setSetting(String k, String v) { Store.setSetting(MainActivity.this, k, v); }

        @JavascriptInterface public void testSound() { runOnUiThread(() -> Sound.play(MainActivity.this)); }

        @JavascriptInterface public String getDump() { return Store.get(MainActivity.this, Store.DUMP); }

        @JavascriptInterface public String getStats() { return Store.get(MainActivity.this, Store.STATS); }

        @JavascriptInterface public void copy(String text) {
            runOnUiThread(() -> {
                ClipboardManager cm = getSystemService(ClipboardManager.class);
                cm.setPrimaryClip(ClipData.newPlainText("filtro", text));
                Toast.makeText(MainActivity.this, "Copiato", Toast.LENGTH_SHORT).show();
            });
        }

        @JavascriptInterface public void openUrl(String url) {
            runOnUiThread(() -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))));
        }
    }
}
