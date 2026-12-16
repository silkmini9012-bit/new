package com.mhlee.drivelog;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/** DriveLog 주행 기록 앱. 기본은 클라우드 서버(BuildConfig.SERVER_URL), 개인 서버는 QR/링크로 주소를 바꿀 수 있다. */
public class MainActivity extends Activity {
    private WebView web;
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("drivelog", MODE_PRIVATE);
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#111214"));
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setUserAgentString(s.getUserAgentString() + " DriveLogApp/1");
        android.webkit.CookieManager.getInstance().setAcceptCookie(true);
        web.addJavascriptInterface(new Bridge(), "DL");
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                Uri h = Uri.parse(home());
                // 테슬라 로그인은 외부 브라우저에서 (로그인 후 drivelog://auth 로 돌아옴)
                if (h.getHost() != null && h.getHost().equals(u.getHost()) && !"/auth/login".equals(u.getPath())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                return true;
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError err) {
                if (!req.isForMainFrame()) return;
                page("<h2>서버에 연결할 수 없어요</h2>"
                        + "<p class='s'>인터넷 연결을 확인한 뒤 다시 시도해 주세요.</p>"
                        + "<button onclick=\"location.href='" + home() + "'\">다시 시도</button>"
                        + "<button class='g' onclick='DL.reset()'>연결 주소 바꾸기</button>");
            }
        });

        if (!handle(getIntent())) {
            if (home().isEmpty()) showConnect();
            else if (savedInstanceState != null) web.restoreState(savedInstanceState);
            else web.loadUrl(home());
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handle(intent);
    }

    /** drivelog://connect?u=https://... 로 열리면 주소를 저장하고 연다 */
    private boolean handle(Intent intent) {
        Uri data = intent != null ? intent.getData() : null;
        if (data == null || !"drivelog".equals(data.getScheme())) return false;
        if ("auth".equals(data.getHost())) {           // 테슬라 로그인 완료 → 세션을 WebView 쿠키로
            String sess = data.getQueryParameter("s");
            if (sess != null && !home().isEmpty()) web.loadUrl(home().replaceAll("/+$", "") + "/auth/session?s=" + Uri.encode(sess));
            return true;
        }
        String u = data.getQueryParameter("u");
        if (u == null || !u.startsWith("https://")) return false;
        prefs.edit().putString("url", u).apply();
        web.loadUrl(u);
        return true;
    }

    private String home() { return prefs.getString("url", BuildConfig.SERVER_URL); }

    private void page(String body) {
        String html = "<html><head><meta name='viewport' content='width=device-width'><style>"
                + "body{background:#111214;color:#eceef1;font-family:sans-serif;padding:40px 24px;text-align:center}"
                + ".s{color:#9aa0a8;line-height:1.6}button{display:block;width:100%;margin:12px 0;padding:14px;border:0;border-radius:12px;background:#3e7bfa;color:#fff;font-size:16px}"
                + ".g{background:#2a2d33}input{width:100%;padding:12px;border-radius:10px;border:1px solid #2a2d33;background:#1b1d21;color:#fff;font-size:14px}</style></head><body>"
                + body + "</body></html>";
        web.loadDataWithBaseURL(null, html, "text/html", "utf-8", null);
    }

    private void showConnect() {
        page("<h2>🚗 주행 기록</h2>"
                + "<p class='s'>휴대폰에 온 <b>\"📱 주행 기록 앱 연결\"</b> 알림을 누르거나,<br>"
                + "PC의 <b>DriveLog 설정</b> 화면 마지막 단계의<br><b>QR 코드</b>를 카메라로 찍으면 연결돼요.</p>"
                + "<p class='s' style='margin-top:32px'>또는 주소를 직접 붙여 넣기</p>"
                + "<input id='u' placeholder='https://drivelog.xxxx.ts.net:10000/?k=...'>"
                + "<button onclick='DL.save(document.getElementById(\"u\").value)'>연결</button>");
    }

    private class Bridge {
        @JavascriptInterface
        public void save(String u) {
            final String url = u == null ? "" : u.trim();
            if (!url.startsWith("https://")) return;
            prefs.edit().putString("url", url).apply();
            runOnUiThread(() -> web.loadUrl(url));
        }

        @JavascriptInterface
        public void reset() {
            prefs.edit().remove("url").apply();
            runOnUiThread(MainActivity.this::showConnect);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }
}
