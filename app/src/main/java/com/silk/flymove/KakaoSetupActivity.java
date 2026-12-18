package com.silk.flymove;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 카카오 검색 키 자동 연결.
 * 사용자는 로그인만 하고, 앱 만들기 → 카카오맵 켜기 → REST API 키 가져오기는 앱이 처리한다.
 * 자동으로 못 누르는 곳은 빨간 테두리로 깜빡이게 하고 큰 글씨로 무엇을 누를지 알려 준다.
 */
public class KakaoSetupActivity extends Activity {

    private static final String START = "https://developers.kakao.com/console/app";
    private static final String DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final Pattern APP_PATH = Pattern.compile("/console/app/(\\d+)");
    private static final Pattern HEX32 = Pattern.compile("^[0-9a-fA-F]{32}$");

    // 키 확인 결과
    private static final int K_UNKNOWN = 0, K_OK = 1, K_NEED_MAP = 2, K_BAD = 3;

    private WebView web;
    private TextView stepView, msgView;
    private SharedPreferences sp;
    private final Handler h = new Handler(Looper.getMainLooper());
    private String helperJs = "";
    private String key = "";
    private volatile int keyState = K_UNKNOWN;
    private volatile boolean testing;
    private long lastTest;
    private boolean done;
    private String appId;
    private final Map<String, Integer> tries = new HashMap<>();
    private final Map<String, Long> lastTry = new HashMap<>();
    private long offSiteSince;

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = MockService.prefs(this);
        key = sp.getString("kakao_key", "");
        helperJs = readAsset("fm.js");
        setContentView(buildUi());
        say("시작", "잠시만 기다려 주세요…\n카카오 화면을 여는 중이에요.");
        if (!key.isEmpty()) testKey(true);
        web.loadUrl(START);
        h.postDelayed(poll, 2500);
    }

    // ---------- 화면 ----------

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(14), dp(18), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFFFF59D);
        card.setBackground(bg);

        stepView = new TextView(this);
        stepView.setTextSize(17);
        stepView.setTypeface(Typeface.DEFAULT_BOLD);
        stepView.setTextColor(0xFF6D4C41);
        card.addView(stepView);

        msgView = new TextView(this);
        msgView.setTextSize(21);
        msgView.setTextColor(0xFF000000);
        msgView.setLineSpacing(0, 1.15f);
        msgView.setPadding(0, dp(6), 0, dp(8));
        card.addView(msgView);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.END);
        Button reload = new Button(this);
        reload.setText("↻ 처음부터 다시");
        reload.setTextSize(16);
        reload.setOnClickListener(v -> {
            tries.clear();
            web.loadUrl(START);
        });
        Button quit = new Button(this);
        quit.setText("✕ 그만하기");
        quit.setTextSize(16);
        quit.setOnClickListener(v -> finish());
        row.addView(reload);
        row.addView(quit);
        card.addView(row);
        root.addView(card);

        web = new WebView(this);
        setupWeb();
        root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
        return root;
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void setupWeb() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setUserAgentString(DESKTOP_UA); // 개발자 콘솔은 PC 화면 기준
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                String sc = u.getScheme();
                if ("http".equals(sc) || "https".equals(sc)) return false;
                // 카카오톡 앱으로 로그인 확인 등
                try {
                    Intent i = "intent".equals(sc)
                            ? Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME)
                            : new Intent(Intent.ACTION_VIEW, u);
                    startActivity(i);
                } catch (Exception e) {
                    try {
                        Intent i = Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME);
                        String fb = i.getStringExtra("browser_fallback_url");
                        if (fb != null) v.loadUrl(fb);
                    } catch (Exception ignored) {}
                }
                return true;
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                v.evaluateJavascript(helperJs, null);
                h.removeCallbacks(poll);
                h.postDelayed(poll, 1200);
            }
        });
    }

    private void say(String step, String msg) {
        stepView.setText(step);
        if (!msg.contentEquals(msgView.getText())) msgView.setText(msg);
    }

    private void js(String code) {
        web.evaluateJavascript(helperJs + ";try{" + code + "}catch(e){}", null);
    }

    /**
     * 같은 동작을 너무 자주 반복하지 않도록: 처음 몇 번은 앱이 직접 누르고(clickJs),
     * 그래도 안 넘어가면 빨간 테두리만 표시(markJs)해서 사용자가 누르게 한다.
     */
    private void auto(String name, String clickJs, String markJs) {
        long now = SystemClock.elapsedRealtime();
        Long last = lastTry.get(name);
        int n = tries.containsKey(name) ? tries.get(name) : 0;
        if (n < 3 && (last == null || now - last > 3500)) {
            tries.put(name, n + 1);
            lastTry.put(name, now);
            js(clickJs);
        } else if (markJs != null) {
            js(markJs);
        }
    }

    private boolean manual(String name) {
        Integer n = tries.get(name);
        return n != null && n >= 3;
    }

    // ---------- 주기적으로 화면을 읽고 다음 할 일 결정 ----------

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (done || isFinishing()) return;
            web.evaluateJavascript(helperJs + ";JSON.stringify(window.__fm?__fm.state():{})", r -> {
                try {
                    Object v = new JSONTokener(r).nextValue();
                    if (v instanceof String) handle(new JSONObject((String) v));
                } catch (Exception ignored) {}
            });
            h.postDelayed(this, 1600);
        }
    };

    private void handle(JSONObject s) {
        if (done) return;
        String url = s.optString("u", "");
        String t = s.optString("t", "");
        String k = s.optString("k", "");
        boolean dlg = s.optBoolean("dlg");

        if (!k.isEmpty() && !k.equalsIgnoreCase(key)) {
            key = k;
            keyState = K_UNKNOWN;
            testKey(true);
        }
        checkClipboard();
        if (keyState == K_OK) {
            finishOk();
            return;
        }
        if (keyState == K_NEED_MAP && SystemClock.elapsedRealtime() - lastTest > 6000) testKey(false);

        Uri u = Uri.parse(url);
        String host = u.getHost() == null ? "" : u.getHost();
        String path = u.getPath() == null ? "" : u.getPath();

        // ① 로그인
        if (host.contains("accounts.kakao.com") || host.startsWith("logins.") || path.contains("/login")) {
            offSiteSince = 0;
            if (t.contains("카카오톡") && (t.contains("인증") || t.contains("확인 요청") || t.contains("알림"))
                    && !t.contains("비밀번호")) {
                say("1단계 / 4단계  ·  로그인 확인",
                        "휴대폰 위쪽에 온 카카오톡 알림을 눌러 주세요.\n\n"
                                + "카카오톡이 열리면 [확인] 버튼을 누르고,\n이 화면으로 다시 돌아오세요.\n\n돌아오면 저절로 다음으로 넘어가요.");
            } else {
                say("1단계 / 4단계  ·  로그인 (이것만 해 주세요!)",
                        "카카오 계정으로 로그인해 주세요.\n\n"
                                + "① 아래 첫 번째 칸을 누르고 카카오 아이디(이메일이나 전화번호)를 쓰세요.\n"
                                + "② 두 번째 칸에 비밀번호를 쓰세요.\n"
                                + "③ 노란색 [로그인] 버튼을 누르세요.\n\n"
                                + "로그인만 하시면 나머지는 앱이 알아서 해요.");
                js("__fm.mark('^로그인$','button')");
            }
            return;
        }

        // 다른 사이트로 빠졌으면 잠시 뒤 되돌림
        if (!host.endsWith("developers.kakao.com")) {
            if (offSiteSince == 0) offSiteSince = SystemClock.elapsedRealtime();
            say("이동 중", "카카오 화면으로 이동하는 중이에요.\n잠시만 기다려 주세요…");
            if (SystemClock.elapsedRealtime() - offSiteSince > 12000) {
                offSiteSince = 0;
                web.loadUrl(START);
            }
            return;
        }
        offSiteSince = 0;

        Matcher m = APP_PATH.matcher(path);
        boolean inApp = m.find();
        if (inApp) appId = m.group(1);

        // ② 처음 한 번: 개발자 가입·약관 동의
        if (!inApp && t.contains("약관") && t.contains("동의") && !t.contains("앱 이름")) {
            say("2단계 / 4단계  ·  처음 한 번만 하는 가입",
                    "카카오 개발자 가입 화면이에요.\n\n"
                            + "동의 칸은 앱이 모두 체크해 두었어요.\n"
                            + "화면에서 빨갛게 깜빡이는 버튼을 눌러 주세요.\n"
                            + "(보통 [동의하고 계속하기] 또는 [확인]이에요)");
            js("__fm.checkAll();__fm.mark('^(동의하고 계속하기|동의하고 시작하기|가입하기|가입 완료|시작하기|확인|다음)$','button,a,[role=button]')");
            return;
        }

        // ③ 앱 만들기 입력창
        if (!inApp && t.contains("앱 이름") && (t.contains("저장") || t.contains("추가") || t.contains("생성"))
                && (dlg || path.contains("new") || path.contains("create") || path.contains("regist"))) {
            say("2단계 / 4단계  ·  검색용 앱 만들기",
                    "앱 이름(FlyMove)과 회사 이름(개인)은 앱이 미리 써 두었어요.\n\n"
                            + "① 아직 비어 있는 칸이나 ‘선택하세요’ 칸이 있으면 눌러서 아무거나 골라 주세요.\n"
                            + "   (분류는 ‘여행’이나 ‘라이프스타일’ 등 아무거나 괜찮아요)\n"
                            + "② 빨갛게 깜빡이는 [저장] 버튼을 눌러 주세요.");
            js("__fm.fill('앱 ?이름','FlyMove');__fm.fill('(회사|사업자)','개인');__fm.pickSelects();__fm.checkAll();"
                    + "__fm.mark('^(저장|추가|생성|만들기|확인)$','button,[role=button]',true)");
            return;
        }

        // ④ 앱 목록
        if (!inApp && path.startsWith("/console")) {
            if (t.contains("FlyMove")) {
                say("2단계 / 4단계  ·  앱 열기", "만들어 둔 ‘FlyMove’ 앱을 여는 중이에요…\n\n"
                        + (manual("open") ? "빨갛게 깜빡이는 ‘FlyMove’를 눌러 주세요." : "잠시만 기다려 주세요."));
                auto("open", "__fm.click('^FlyMove')", "__fm.mark('^FlyMove')");
            } else {
                say("2단계 / 4단계  ·  검색용 앱 만들기", "검색에 쓸 ‘앱’을 하나 만드는 중이에요…\n\n"
                        + (manual("add") ? "빨갛게 깜빡이는 [앱 추가] 버튼을 눌러 주세요." : "잠시만 기다려 주세요."));
                auto("add", "__fm.click('^[+]? ?(앱|애플리케이션) ?(추가|만들기|생성)','button,a,[role=button],span,div')",
                        "__fm.mark('^[+]? ?(앱|애플리케이션) ?(추가|만들기|생성)','button,a,[role=button],span,div')");
            }
            return;
        }

        if (!inApp) {
            say("이동 중", "카카오 개발자 화면으로 이동하는 중이에요…");
            auto("home", "location.href='" + START + "'", null);
            return;
        }

        // ⑤ 앱 안: 키 → 카카오맵 켜기
        if (key.isEmpty() || keyState == K_BAD) {
            boolean keysVisible = t.contains("REST API") && t.contains("키");
            if (keysVisible) {
                say("3단계 / 4단계  ·  검색 키 가져오기",
                        "검색 키가 화면에 가려져 있어요.\n\n"
                                + "빨갛게 깜빡이는 [복사] 버튼을 한 번 눌러 주세요.\n"
                                + "앱이 복사된 키를 알아서 가져가요.");
                js("__fm.markNear('REST ?API ?키','(복사|Copy)')");
            } else {
                say("3단계 / 4단계  ·  검색 키 가져오기", "검색 키(REST API 키)를 찾는 중이에요…\n\n"
                        + (manual("keys") ? "왼쪽 메뉴에서 빨갛게 깜빡이는 [앱 키]를 눌러 주세요." : "잠시만 기다려 주세요."));
                auto("keys", "__fm.click('^(앱 키|플랫폼 키|키|요약 정보)$','a,li,span,button,[role=menuitem],[role=tab]')",
                        "__fm.mark('^(앱 키|플랫폼 키|키|요약 정보)$','a,li,span,button,[role=menuitem],[role=tab]')");
            }
            return;
        }

        // 키는 있음 → 카카오맵 사용 설정 ON
        boolean mapPage = t.contains("카카오맵") && (t.contains("사용 설정") || t.contains("활성화")) && t.contains("상태");
        if (!mapPage) {
            say("4단계 / 4단계  ·  카카오맵 켜기", "마지막 단계예요!\n‘카카오맵’ 설정 화면으로 가는 중이에요…\n\n"
                    + (manual("mapmenu") ? "왼쪽 메뉴에서 빨갛게 깜빡이는 [카카오맵]을 눌러 주세요." : "잠시만 기다려 주세요."));
            auto("mapmenu", "__fm.click('^카카오맵$','a,li,span,button,[role=menuitem]')",
                    "__fm.mark('^카카오맵$','a,li,span,button,[role=menuitem]')");
            return;
        }
        if (dlg) {
            say("4단계 / 4단계  ·  카카오맵 켜기", "확인 창이 떴어요.\n\n빨갛게 깜빡이는 [확인] 버튼을 눌러 주세요.");
            auto("mapok", "__fm.click('^(확인|사용|사용하기|활성화|설정|저장|동의)$','button,[role=button]',true)",
                    "__fm.mark('^(확인|사용|사용하기|활성화|설정|저장|동의)$','button,[role=button]',true)");
            return;
        }
        if (keyState == K_NEED_MAP || keyState == K_UNKNOWN) {
            boolean looksOn = t.contains("ON") && !t.contains("OFF");
            if (looksOn) {
                say("4단계 / 4단계  ·  거의 끝났어요!",
                        "카카오맵이 켜졌어요.\n\n카카오 쪽에 반영되기까지 1~2분쯤 걸려요.\n이 화면을 그대로 두고 잠시만 기다려 주세요.\n끝나면 저절로 알려 드려요.");
            } else {
                say("4단계 / 4단계  ·  카카오맵 켜기",
                        "카카오맵 사용을 켜는 중이에요.\n\n"
                                + (manual("mapon")
                                ? "빨갛게 깜빡이는 스위치를 눌러 [ON]으로 바꿔 주세요.\n창이 뜨면 [확인]을 눌러 주세요."
                                : "잠시만 기다려 주세요…"));
                auto("mapon", "__fm.switchOn()", "__fm.markSwitch()");
            }
        }
    }

    // ---------- 키 확인 ----------

    private void checkClipboard() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return;
            ClipData cd = cm.getPrimaryClip();
            if (cd == null || cd.getItemCount() == 0) return;
            CharSequence cs = cd.getItemAt(0).coerceToText(this);
            if (cs == null) return;
            String c = cs.toString().trim();
            if (HEX32.matcher(c).matches() && !c.equalsIgnoreCase(key)) {
                key = c;
                keyState = K_UNKNOWN;
                testKey(true);
            }
        } catch (Exception ignored) {}
    }

    private void testKey(boolean save) {
        if (testing || key.isEmpty()) return;
        testing = true;
        lastTest = SystemClock.elapsedRealtime();
        final String k = key;
        new Thread(() -> {
            int code;
            String body = "";
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(
                        "https://dapi.kakao.com/v2/local/search/keyword.json?size=1&query="
                                + URLEncoder.encode("서울역", "UTF-8")).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                c.setRequestProperty("Authorization", "KakaoAK " + k);
                code = c.getResponseCode();
                InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
                if (in != null) {
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                    in.close();
                    body = bo.toString("UTF-8");
                }
                c.disconnect();
            } catch (Exception e) {
                code = -1;
            }
            final int fc = code;
            final String fb = body;
            runOnUiThread(() -> {
                testing = false;
                if (!k.equals(key)) return;
                if (fc == 200 || (fc == 400 && fb.contains("-10"))) {
                    keyState = K_OK; // -10 = 오늘 무료 한도 소진, 키 자체는 정상
                } else if (fc == 401) {
                    keyState = K_BAD;
                    key = "";
                } else if (fc == 403) {
                    keyState = K_NEED_MAP;
                }
                if (save && keyState != K_BAD && fc > 0) {
                    sp.edit().putString("kakao_key", k).putBoolean("kakao_skip", false).apply();
                }
                if (keyState == K_OK) finishOk();
            });
        }).start();
    }

    private void finishOk() {
        if (done) return;
        done = true;
        h.removeCallbacks(poll);
        sp.edit().putString("kakao_key", key).putBoolean("kakao_skip", false).apply();
        TextView tv = new TextView(this);
        tv.setText("✅ 연결이 끝났어요!\n\n이제 지도 위 검색창에 장소 이름을 쓰고\n🔍 버튼을 누르면 돼요.\n\n(예: 강동구청, 스타벅스 천호)");
        tv.setTextSize(22);
        tv.setTextColor(0xFF000000);
        tv.setPadding(dp(24), dp(24), dp(24), dp(8));
        new AlertDialog.Builder(this)
                .setView(tv)
                .setCancelable(false)
                .setPositiveButton("지도로 돌아가기", (d, w) -> {
                    setResult(RESULT_OK);
                    finish();
                })
                .show();
    }

    private String readAsset(String name) {
        try (InputStream in = getAssets().open(name)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toString("UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onResume() {
        super.onResume();
        checkClipboard();
        if (!done) {
            h.removeCallbacks(poll);
            h.postDelayed(poll, 800);
        }
    }

    @Override
    protected void onDestroy() {
        h.removeCallbacks(poll);
        web.destroy();
        super.onDestroy();
    }
}
