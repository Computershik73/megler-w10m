// Megler: new in the overlay. A browser's Custom Tab as a screen of the app that opens it, in Android's System WebView.
//
// Why. An app that signs its user in on a web page opens it in a Custom Tab (androidx.browser: ACTION_VIEW with the tab's
// extras), and the page ends on an address of the app's own scheme (fbconnect://cct.<package>), with which the browser brings
// the user back. On BlackBerry 10 that was the phone's own browser: it is of 2015, most sign-in pages do not work in it, and
// the phone knows no scheme of the apps here -- Spotify's "Continue with Facebook" opened it, and nobody came back (a
// BlackBerry Passport, 2026-12-28). Where the shell says so (megler_system_host.web_tabs) the tab is this activity, on top of
// the app's own as Chrome's is in their task:
//
//  - The page is in the Android root's WebView, Chromium, under a bar with a cross that closes the tab, the page's title and its
//    site, and a menu: load it again, copy its link, open it in the phone's browser. The bar's colour is the one the app asks
//    for (CustomTabsIntent.setToolbarColor).
//  - It is a browser's page and not the app's: nothing of the app's is in it, and it calls itself what a browser on Android
//    does, WebView's name for itself without its marks of an app's embedded page ("; wv", "Version/4.0").
//  - What is no web page leaves it, as from Chrome: the app's own scheme, intent:, market:, mailto:, tel: -- as a BROWSABLE
//    intent, never to a component the page names, with the page's own fallback where nobody takes it. So does a web link an app
//    is approved for (megler.Resolver). What it opens covers the tab, which closes then; an app's redirect activity mostly has
//    cleared it away by itself (FLAG_ACTIVITY_CLEAR_TOP).
//  - An Auth Tab (androidx.browser.auth.AuthTabIntent) has the address it waits for as its result.
//  - Back goes back in the page; from its first one it closes the tab, as the cross does: RESULT_CANCELED.
//
// Who chose a browser of Android's for links (Settings, Default apps) has the tab there, as before (megler.PhoneApps). The
// cookies are the app's own WebViews': Chromium keeps one store for a process, and each app here is one, so a sign-in in one
// app's tab is not another's. The log names the page's site alone: its address may carry a code or a token.
package megler;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import java.util.HashMap;
import java.util.Locale;

public final class BrowserTab extends Activity {
    static final String NAME = BrowserTab.class.getName();
    /* androidx.browser's CustomTabsIntent and AuthTabIntent. */
    private static final String TAB = "android.support.customtabs.extra.", AUTH = "androidx.browser.auth.extra.";
    /* The configuration changes it takes itself, all of them: a page half filled in is not loaded again for a turned screen. */
    static final int TAKES = 0x0001 | 0x0002 | 0x0004 | 0x0008 | 0x0010 | 0x0020 | 0x0040 | 0x0080 | 0x0100 | 0x0200 | 0x0400 | 0x0800 | 0x1000 | 0x2000 | 0x4000 | 0x40000000;

    private WebView web;
    private TextView title, site;
    private ProgressBar loading;
    private boolean leaving;

    /** Whether the intent opens a page in a browser's tab -- a Custom Tab's or an Auth Tab's extras, which the libraries always put -- that is to be this one. */
    static boolean takes(Intent i) {
        if (i == null || !Intent.ACTION_VIEW.equals(i.getAction()) || !isWeb(i.getData()) || !Native.webTabs()) return false;
        Bundle e = i.getExtras();
        return e != null && (e.containsKey(TAB + "SESSION") || e.containsKey(TAB + "SESSION_ID") || e.getBoolean(AUTH + "LAUNCH_AUTH_TAB"));
    }

    private static boolean isWeb(Uri u) {
        String s = scheme(u);
        return s.equals("http") || s.equals("https");
    }
    private static String scheme(Uri u) { return u == null || u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT); }

    /** WebView's name for itself as the browser of the same Chromium has it: Google's and Facebook's sign-in take no page an app holds in its hands, which this is not. */
    static String agent(String webView) { return webView.replace("; wv)", ")").replace(" Version/4.0 ", " "); }

    @Override protected void onCreate(Bundle state) {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        super.onCreate(state);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        final Intent i = getIntent();
        final String url = i.getDataString();
        android.util.Log.i("Megler", "a browser's tab of Megler's: " + Resolver.said(i));
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.addView(bar(i), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));
        loading = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        column.addView(loading, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));
        try {
            web = new WebView(this);
        } catch (RuntimeException e) {
            android.util.Log.w("Megler", "a browser's tab: no WebView (" + e + "): the phone's browser has it");
            Native.openUrl(url);
            finish();
            return;
        }
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setUserAgentString(agent(s.getUserAgentString()));
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setWebViewClient(new Pages());
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView v, int percent) {
                loading.setProgress(percent);
                loading.setVisibility(percent < 100 ? View.VISIBLE : View.INVISIBLE);
            }
            @Override public void onReceivedTitle(WebView v, String t) { title.setText(t); }
        });
        // (A file a page offers is the phone's browser's to keep.)
        web.setDownloadListener((address, agent, disposition, type, length) -> Native.openUrl(address));
        column.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(column);
        at(i.getData());
        HashMap<String, String> headers = new HashMap<>();
        Bundle asked = i.getBundleExtra("com.android.browser.headers");
        if (asked != null) for (String k : asked.keySet()) { String v = asked.getString(k); if (v != null) headers.put(k, v); }
        web.loadUrl(url, headers);
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    // ---- the bar

    private View bar(Intent i) {
        int colour = i.getIntExtra(TAB + "TOOLBAR_COLOR", 0);
        colour = colour != 0 ? colour | 0xFF000000 : Look.night() ? 0xFF202124 : 0xFFFFFFFF;
        final int ink = Color.luminance(colour) > 0.45f ? 0xFF202124 : 0xFFFFFFFF;
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(colour);
        View close = new Sign(this, true, ink), more = new Sign(this, false, ink);
        close.setContentDescription(Words.of("Close"));
        close.setOnClickListener(v -> close());
        more.setContentDescription(Words.of("More options"));
        more.setOnClickListener(this::menu);
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        title = line(ink, 16);
        site = line(ink & 0xB3FFFFFF, 12);
        names.addView(title);
        names.addView(site);
        bar.addView(close, new LinearLayout.LayoutParams(dp(52), dp(52)));
        bar.addView(names, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(more, new LinearLayout.LayoutParams(dp(52), dp(52)));
        return bar;
    }

    private TextView line(int colour, int size) {
        TextView t = new TextView(this);
        t.setTextColor(colour);
        t.setTextSize(size);
        t.setSingleLine();
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    /* The cross and the three dots, drawn: a font of the phone's may have neither. */
    private static final class Sign extends View {
        private final boolean cross;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Sign(android.content.Context c, boolean cross, int colour) {
            super(c);
            this.cross = cross;
            paint.setColor(colour);
            paint.setStrokeWidth(2 * getResources().getDisplayMetrics().density);
            paint.setStrokeCap(Paint.Cap.ROUND);
            setClickable(true);
            setFocusable(true);
        }
        @Override protected void onDraw(Canvas c) {
            final float d = getResources().getDisplayMetrics().density, x = getWidth() / 2f, y = getHeight() / 2f, r = 6.5f * d;
            paint.setAlpha(isPressed() || isFocused() ? 0x99 : 0xFF);
            if (cross) {
                c.drawLine(x - r, y - r, x + r, y + r, paint);
                c.drawLine(x - r, y + r, x + r, y - r, paint);
            } else for (int k = -1; k <= 1; k++) c.drawCircle(x, y + k * 6 * d, 2 * d, paint);
        }
        @Override protected void drawableStateChanged() {
            super.drawableStateChanged();
            invalidate();
        }
    }

    private void menu(View at) {
        PopupMenu m = new PopupMenu(this, at);
        m.getMenu().add(0, 1, 0, Words.of("Reload"));
        m.getMenu().add(0, 2, 1, Words.of("Copy link"));
        m.getMenu().add(0, 3, 2, Words.of("Open in the phone's browser"));
        m.setOnMenuItemClickListener(item -> {
            String url = web.getUrl() != null ? web.getUrl() : getIntent().getDataString();
            switch (item.getItemId()) {
                case 1: web.reload(); break;
                case 2:
                    ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(android.content.ClipData.newPlainText(null, url));
                    Toast.makeText(this, Words.of("Link copied"), Toast.LENGTH_SHORT).show();
                    break;
                default: Native.openUrl(url);
            }
            return true;
        });
        m.show();
    }

    private void at(Uri u) {
        String host = u != null ? u.getHost() : null;
        if (host == null) return;
        // (Only what is not encrypted says its scheme, as browsers have it now.)
        site.setText(scheme(u).equals("https") ? host : scheme(u) + "://" + host);
        if (title.length() == 0) title.setText(host);
    }

    // ---- the pages

    private final class Pages extends WebViewClient {
        @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            // (A frame in the page may show web pages and send nobody away.)
            if (!r.isForMainFrame()) return !isWeb(r.getUrl()) && !inside(scheme(r.getUrl()));
            return leaves(r.getUrl());
        }
        @Override public void onPageStarted(WebView v, String url, Bitmap icon) { at(Uri.parse(url)); }
        @Override public void doUpdateVisitedHistory(WebView v, String url, boolean again) { at(Uri.parse(url)); }
        @Override public boolean onRenderProcessGone(WebView v, android.webkit.RenderProcessGoneDetail d) {
            close();
            return true;
        }
    }

    /* The schemes that are pages of the WebView's own. */
    private static boolean inside(String scheme) {
        return scheme.isEmpty() || scheme.equals("about") || scheme.equals("data") || scheme.equals("blob") || scheme.equals("javascript");
    }

    /** An address that is not for this tab to show, given to whoever takes it; false for a page. */
    private boolean leaves(Uri u) {
        final String scheme = scheme(u);
        if (awaited(u, scheme)) {
            android.util.Log.i("Megler", "a browser's tab: the address it was opened to wait for has come (" + scheme + ")");
            setResult(RESULT_OK, new Intent().setData(u));
            finish();
            return true;
        }
        if (inside(scheme)) return false;
        // (No page opens a file of the phone's.)
        if (scheme.equals("file") || scheme.equals("content")) return true;
        Intent i = new Intent(Intent.ACTION_VIEW, u);
        String fallback = null;
        if (scheme.equals("intent") || scheme.equals("android-app")) {
            try {
                i = Intent.parseUri(u.toString(), scheme.equals("intent") ? Intent.URI_INTENT_SCHEME : Intent.URI_ANDROID_APP_SCHEME);
            } catch (java.net.URISyntaxException e) {
                android.util.Log.w("Megler", "a browser's tab: an intent: address that is none");
                return true;
            }
            fallback = i.getStringExtra("browser_fallback_url");
            i.removeExtra("browser_fallback_url");
            i.setComponent(null);
            i.setSelector(null);
            i.setFlags(0);
        }
        i.addCategory(Intent.CATEGORY_BROWSABLE);
        if (isWeb(i.getData())) {
            // A web link: an app's that is approved for it, as from any browser; else a page.
            if (!Resolver.isForApp(i)) return false;
        } else if (!taken(i)) {
            if (fallback != null && isWeb(Uri.parse(fallback))) {
                android.util.Log.i("Megler", "a browser's tab: nobody here takes " + Resolver.said(i) + ": the page's fallback");
                web.loadUrl(fallback);
                return true;
            }
            // (The phone itself may know a scheme that no app here does: tel:, mailto:, one of its own apps'.)
            android.util.Log.i("Megler", "a browser's tab: nobody here takes " + Resolver.said(i) + ": the phone is asked");
            Native.openUrl(u.toString());
            return true;
        }
        android.util.Log.i("Megler", "a browser's tab: left with " + Resolver.said(i));
        leaving = true;
        try {
            startActivity(i);
        } catch (RuntimeException e) {
            leaving = false;
            android.util.Log.w("Megler", "a browser's tab: " + Resolver.said(i) + " was not opened: " + e);
        }
        return true;
    }

    /* An Auth Tab's redirect: the scheme it names, or the https address. */
    private boolean awaited(Uri u, String scheme) {
        Intent i = getIntent();
        if (!i.getBooleanExtra(AUTH + "LAUNCH_AUTH_TAB", false)) return false;
        String own = i.getStringExtra(AUTH + "REDIRECT_SCHEME"), host = i.getStringExtra(AUTH + "HTTPS_REDIRECT_HOST"), path = i.getStringExtra(AUTH + "HTTPS_REDIRECT_PATH");
        if (own != null && own.equalsIgnoreCase(scheme)) return true;
        return host != null && scheme.equals("https") && host.equalsIgnoreCase(u.getHost()) && (path == null || path.equals(u.getPath()));
    }

    private boolean taken(Intent i) {
        return getPackageManager().resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY) != null;
    }

    // ---- its life

    private void close() {
        setResult(RESULT_CANCELED);
        finish();
    }

    @Override public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else close();
    }

    @Override protected void onResume() {
        super.onResume();
        leaving = false;
        if (web != null) web.onResume();
    }

    @Override protected void onPause() {
        if (web != null) web.onPause();
        super.onPause();
    }

    /* What the page sent the user to covers it: the tab has done its work, as Chrome closes one whose page only led to an app. */
    @Override protected void onStop() {
        super.onStop();
        if (leaving && !isFinishing()) finish();
    }

    @Override protected void onDestroy() {
        if (web != null) {
            ((ViewGroup) web.getParent()).removeView(web);
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
