package com.issayazan.shop;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.core.graphics.Insets;
import androidx.core.splashscreen.SplashScreen;
import androidx.core.view.OnApplyWindowInsetsListener;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import android.webkit.RenderProcessGoneDetail;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import android.webkit.WebResourceResponse;
import android.widget.ImageView;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.io.OutputStream;

public class MainActivity extends ComponentActivity {
    private static final int PICK = 1, SAVE = 2;
    private WebView web;
    private FrameLayout root;
    private View error, fullView;
    private WebChromeClient.CustomViewCallback fullCallback;
    private ValueCallback<Uri[]> fileCallback;
    private String startUrl, pendingJson;
    private boolean admin;
    private View splash;
    private boolean usedFallback;
    private final Runnable slow = new Runnable() {
        @Override
        public void run() { web.stopLoading(); fallback(); }
    };

    @Override
    protected void onCreate(Bundle state) {
        SplashScreen.installSplashScreen(this);
        super.onCreate(state);
        startUrl = getString(R.string.start_url);
        admin = startUrl.endsWith("admin.html");
        root = new FrameLayout(this);
        web = new WebView(this);
        root.addView(web);
        error = errorView();
        root.addView(error);
        splash = splashView();
        root.addView(splash);
        setContentView(root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setSupportZoom(false);
        s.setTextZoom(100);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        int bar = Color.parseColor(admin ? "#0f3d3e" : "#f7f7fb");
        // Android 16 draws edge to edge: keep the page clear of the system bars and keyboard
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        root.setBackgroundColor(bar);
        WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(getWindow(), root);
        bars.setAppearanceLightStatusBars(!admin);
        bars.setAppearanceLightNavigationBars(!admin);
        ViewCompat.setOnApplyWindowInsetsListener(root, new OnApplyWindowInsetsListener() {
            @Override
            public WindowInsetsCompat onApplyWindowInsets(View v, WindowInsetsCompat in) {
                Insets i = in.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
                v.setPadding(i.left, i.top, i.right, i.bottom);
                return WindowInsetsCompat.CONSUMED;
            }
        });
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (fullView != null) leaveFullscreen();
                else if (web.canGoBack()) web.goBack();
                else finish();
            }
        });
        if (admin) web.addJavascriptInterface(new Saver(), "AndroidSaver");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
                root.removeView(web);
                web.destroy();
                recreate();
                return true;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("wa.me".equals(u.getHost())) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, u)); }
                    catch (ActivityNotFoundException e) { toast("لا يوجد تطبيق لفتح واتساب"); }
                    return true;
                }
                String scheme = u.getScheme();
                if (!"https".equals(scheme)) return true;
                return r.isForMainFrame() && !u.toString().startsWith(base());
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return local(r.getUrl());
            }

            @Override
            public void onPageStarted(WebView v, String url, android.graphics.Bitmap icon) {
                error.setVisibility(View.GONE);
                root.removeCallbacks(slow);
                if (!usedFallback) root.postDelayed(slow, 10000);
            }

            @Override
            public void onPageCommitVisible(WebView v, String url) { loaded(); }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (!r.isForMainFrame()) return;
                root.post(new Runnable() {
                    @Override
                    public void run() { fallback(); }
                });
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                loaded();
                if (!admin) return;
                // export button: hand the blob to Android, since WebView cannot download blob links
                v.evaluateJavascript("(function(){if(window._saver)return;window._saver=1;"
                    + "var c=HTMLAnchorElement.prototype.click;HTMLAnchorElement.prototype.click=function(){"
                    + "if(this.download&&this.href.indexOf('blob:')===0){var n=this.download;"
                    + "fetch(this.href).then(function(r){return r.text()}).then(function(t){AndroidSaver.save(n,t)});return;}"
                    + "return c.apply(this,arguments);};})()", null);
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                String[] types = p.getAcceptTypes();
                boolean images = types.length > 0 && types[0].startsWith("image");
                i.setType(images ? "image/*" : "*/*");
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
                try { startActivityForResult(i, PICK); }
                catch (ActivityNotFoundException e) { fileCallback = null; return false; }
                return true;
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback cb) {
                if (fullView != null) { cb.onCustomViewHidden(); return; }
                fullView = view;
                fullCallback = cb;
                view.setBackgroundColor(Color.BLACK);
                root.addView(view);
                WindowCompat.getInsetsController(getWindow(), root).hide(WindowInsetsCompat.Type.systemBars());
            }

            @Override
            public void onHideCustomView() { leaveFullscreen(); }
        });

        if (state == null || web.restoreState(state) == null) web.loadUrl(startUrl);
    }

    private void loaded() {
        root.removeCallbacks(slow);
        splash.setVisibility(View.GONE);
    }

    /* the link is unreachable or slow: open the copy shipped inside the app */
    private void fallback() {
        root.removeCallbacks(slow);
        if (usedFallback) { loaded(); error.setVisibility(View.VISIBLE); return; }
        usedFallback = true;
        try {
            InputStream in = getAssets().open(admin ? "admin.html" : "index.html");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            in.close();
            web.loadDataWithBaseURL(startUrl, out.toString("UTF-8"), "text/html", "UTF-8", startUrl);
        } catch (IOException e) {
            loaded();
            error.setVisibility(View.VISIBLE);
        }
    }

    /* Firebase libraries and fonts come from inside the app */
    private WebResourceResponse local(Uri u) {
        String host = u.getHost(), name = u.getLastPathSegment();
        try {
            if ("www.gstatic.com".equals(host) && u.getPath().startsWith("/firebasejs/10.12.2/"))
                return asset("text/javascript", getAssets().open(name));
            if ("fonts.googleapis.com".equals(host)) {
                StringBuilder css = new StringBuilder();
                for (String w : new String[] {"400", "500", "700", "800", "900"})
                    for (String set : new String[] {"arabic", "latin"})
                        css.append("@font-face{font-family:Tajawal;font-weight:").append(w)
                           .append(";font-display:swap;src:url(https://fonts.gstatic.com/local/tajawal-")
                           .append(set).append('-').append(w).append("-normal.woff2) format('woff2');unicode-range:")
                           .append(set.equals("arabic") ? "U+0600-06FF,U+0750-077F,U+08A0-08FF,U+200C-200E,U+FB50-FDFF,U+FE70-FEFF"
                               : "U+0000-00FF,U+2000-206F,U+20AC,U+2122").append("}");
                return asset("text/css", new ByteArrayInputStream(css.toString().getBytes("UTF-8")));
            }
            if ("fonts.gstatic.com".equals(host) && u.getPath().startsWith("/local/"))
                return asset("font/woff2", getAssets().open(name));
        } catch (IOException e) {
            return null;
        }
        return null;
    }

    private WebResourceResponse asset(String type, InputStream data) {
        Map<String, String> headers = new HashMap<String, String>();
        headers.put("Access-Control-Allow-Origin", "*");
        return new WebResourceResponse(type, "UTF-8", 200, "OK", headers, data);
    }

    private View splashView() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(Color.WHITE);
        box.setClickable(true);
        int dp = (int) getResources().getDisplayMetrics().density;
        ImageView logo = new ImageView(this);
        logo.setImageResource(getApplicationInfo().icon);
        box.addView(logo, new LinearLayout.LayoutParams(96 * dp, 96 * dp));
        TextView name = new TextView(this);
        name.setText(getApplicationInfo().loadLabel(getPackageManager()));
        name.setTextColor(Color.BLACK);
        name.setTextSize(22);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, 16 * dp, 0, 24 * dp);
        box.addView(name);
        box.addView(new ProgressBar(this), new LinearLayout.LayoutParams(32 * dp, 32 * dp));
        return box;
    }

    private String base() {
        return startUrl.substring(0, startUrl.lastIndexOf('/') + 1);
    }

    private View errorView() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(Color.WHITE);
        TextView t = new TextView(this);
        t.setText("تعذّر الاتصال. تأكد من الإنترنت.");
        t.setTextColor(Color.BLACK);
        t.setTextSize(18);
        t.setGravity(Gravity.CENTER);
        Button b = new Button(this);
        b.setText("إعادة المحاولة");
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { usedFallback = false; error.setVisibility(View.GONE); splash.setVisibility(View.VISIBLE); web.loadUrl(startUrl); }
        });
        box.addView(t);
        box.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT));
        box.setVisibility(View.GONE);
        return box;
    }

    private class Saver {
        @JavascriptInterface
        public void save(final String name, final String text) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    pendingJson = text;
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("application/json");
                    i.putExtra(Intent.EXTRA_TITLE, name);
                    try { startActivityForResult(i, SAVE); }
                    catch (ActivityNotFoundException e) { toast("تعذّر حفظ الملف"); }
                }
            });
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request == PICK && fileCallback != null) {
            Uri[] uris = null;
            if (result == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    uris = new Uri[data.getClipData().getItemCount()];
                    for (int i = 0; i < uris.length; i++) uris[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    uris = new Uri[] { data.getData() };
                }
            }
            fileCallback.onReceiveValue(uris);
            fileCallback = null;
        } else if (request == SAVE && result == RESULT_OK && data != null && pendingJson != null) {
            try {
                OutputStream out = getContentResolver().openOutputStream(data.getData());
                out.write(pendingJson.getBytes("UTF-8"));
                out.close();
                toast("تم حفظ النسخة الاحتياطية");
            } catch (Exception e) {
                toast("تعذّر حفظ الملف");
            }
            pendingJson = null;
        }
    }

    private void toast(String m) { Toast.makeText(this, m, Toast.LENGTH_LONG).show(); }

    private void leaveFullscreen() {
        if (fullView == null) return;
        root.removeView(fullView);
        fullView = null;
        WindowCompat.getInsetsController(getWindow(), root).show(WindowInsetsCompat.Type.systemBars());
        fullCallback.onCustomViewHidden();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); web.saveState(out); }
    @Override
    protected void onPause() { web.onPause(); super.onPause(); }
    @Override
    protected void onResume() { super.onResume(); web.onResume(); }
    @Override
    protected void onDestroy() { root.removeCallbacks(slow); root.removeView(web); web.destroy(); super.onDestroy(); }
}
