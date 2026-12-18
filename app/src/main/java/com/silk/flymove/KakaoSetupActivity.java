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
    private TextView stepView, msgView, showChip;
    private Button moreBtn;
    private LinearLayout card;
    private boolean expanded, hidden, typing;
    private String shortMsg = "", longMsg = "";
    private SharedPreferences sp;
    private final Handler h = new Handler(Looper.getMainLooper());
    private String helperJs = "";
    private String key = "";
    private String nativeKey = "", hash = "";
    private boolean platformDone;
    private LinearLayout copyRow;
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
        nativeKey = sp.getString("kakao_native", "");
        hash = Pins.keyHash(this);
        platformDone = !nativeKey.isEmpty() && hash.equals(sp.getString("kakao_native_hash", ""));
        helperJs = readAsset("fm.js");
        setContentView(buildUi());
        say("준비 중", "카카오 화면을 여는 중이에요. 잠시만요…");
        if (!key.isEmpty()) testKey(true);
        web.loadUrl(START);
        h.postDelayed(poll, 2500);
    }

    // ---------- 화면 ----------

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        // 안내 칸: 기본은 2~3줄만. [자세히]로 펼치고, [숨기기]로 완전히 접을 수 있음
        card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(8), dp(10), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFFFF59D);
        card.setBackground(bg);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        stepView = new TextView(this);
        stepView.setTextSize(15);
        stepView.setTypeface(Typeface.DEFAULT_BOLD);
        stepView.setTextColor(0xFF6D4C41);
        head.addView(stepView, new LinearLayout.LayoutParams(0, -2, 1));
        moreBtn = smallBtn("자세히 ▼");
        moreBtn.setOnClickListener(v -> {
            expanded = !expanded;
            render();
        });
        head.addView(moreBtn);
        Button hide = smallBtn("숨기기");
        hide.setOnClickListener(v -> {
            hidden = true;
            render();
        });
        head.addView(hide);
        card.addView(head);

        msgView = new TextView(this);
        msgView.setTextSize(19);
        msgView.setTextColor(0xFF000000);
        msgView.setLineSpacing(0, 1.1f);
        msgView.setPadding(0, dp(2), 0, dp(2));
        card.addView(msgView);

        // 지도 등록 단계에서만 보이는 복사 버튼들
        copyRow = new LinearLayout(this);
        copyRow.setOrientation(LinearLayout.VERTICAL);
        Button cp1 = smallBtn("① 패키지명 복사");
        cp1.setTextSize(16);
        cp1.setOnClickListener(v -> copy(getPackageName()));
        Button cp2 = smallBtn("② 키 해시 복사");
        cp2.setTextSize(16);
        cp2.setOnClickListener(v -> copy(hash));
        Button doneBtn = smallBtn("✔ 저장까지 다 했어요");
        doneBtn.setTextSize(16);
        doneBtn.setOnClickListener(v -> {
            platformDone = true;
            if (keyState == K_OK) finishOk();
        });
        LinearLayout cpr = new LinearLayout(this);
        cpr.addView(cp1, new LinearLayout.LayoutParams(0, -2, 1));
        cpr.addView(cp2, new LinearLayout.LayoutParams(0, -2, 1));
        copyRow.addView(cpr);
        copyRow.addView(doneBtn);
        copyRow.setVisibility(View.GONE);
        card.addView(copyRow);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.END);
        Button reload = smallBtn("↻ 처음부터 다시");
        reload.setOnClickListener(v -> {
            tries.clear();
            web.loadUrl(START);
        });
        Button quit = smallBtn("✕ 그만하기");
        quit.setOnClickListener(v -> finish());
        row.addView(reload);
        row.addView(quit);
        row.setTag("more");
        card.addView(row);
        root.addView(card);

        // 숨겼을 때 보이는 작은 띠
        showChip = new TextView(this);
        showChip.setText("💬 안내 다시 보기 (여기를 누르세요)");
        showChip.setTextSize(16);
        showChip.setTextColor(0xFF000000);
        showChip.setBackgroundColor(0xFFFFF59D);
        showChip.setPadding(dp(14), dp(8), dp(14), dp(8));
        showChip.setOnClickListener(v -> {
            hidden = false;
            render();
        });
        root.addView(showChip);

        web = new WebView(this);
        setupWeb();
        root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
        render();
        return root;
    }

    private Button smallBtn(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(14);
        b.setAllCaps(false);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(10), dp(4), dp(10), dp(4));
        return b;
    }

    private void copy(String v) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("FlyMove", v));
        android.widget.Toast.makeText(this, "복사했어요. 이제 카카오 화면의 칸을 길게 눌러 [붙여넣기] 하세요.",
                android.widget.Toast.LENGTH_LONG).show();
    }

    private void render() {
        card.setVisibility(hidden ? View.GONE : View.VISIBLE);
        showChip.setVisibility(hidden ? View.VISIBLE : View.GONE);
        moreBtn.setText(expanded ? "접기 ▲" : "자세히 ▼");
        String m = expanded && !longMsg.isEmpty() ? longMsg : shortMsg;
        if (!m.contentEquals(msgView.getText())) msgView.setText(m);
        card.findViewWithTag("more").setVisibility(expanded ? View.VISIBLE : View.GONE);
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
        // 첫 줄(빈 줄 전)은 짧은 안내, 전체는 [자세히]에서
        // 짧은 안내: 사용자가 눌러야 할 게 있으면 그 문단, 없으면 첫 문단
        String[] parts = msg.split("\n\n");
        String pick = parts[0];
        for (String p : parts) if (p.contains("눌러") || p.contains("누르")) pick = p;
        say(step, pick, msg);
    }

    private void say(String step, String shortText, String longText) {
        if (!step.contentEquals(stepView.getText())) {
            stepView.setText(step);
            if (hidden) { // 단계가 바뀌면 안내를 다시 보여 줌
                hidden = false;
            }
        }
        shortMsg = shortText;
        longMsg = longText;
        copyRow.setVisibility(step.startsWith("5/5") ? View.VISIBLE : View.GONE);
        render();
    }

    private void js(String code) {
        if (typing) return; // 사용자가 글자를 쓰는 중에는 화면을 건드리지 않음
        web.evaluateJavascript(helperJs + ";try{" + code + "}catch(e){}", null);
    }

    /**
     * 같은 동작을 너무 자주 반복하지 않도록: 처음 몇 번은 앱이 직접 누르고(clickJs),
     * 그래도 안 넘어가면 빨간 테두리만 표시(markJs)해서 사용자가 누르게 한다.
     */
    private void auto(String name, String clickJs, String markJs) {
        auto(name, clickJs, markJs, 3);
    }

    private void auto(String name, String clickJs, String markJs, int max) {
        long now = SystemClock.elapsedRealtime();
        Long last = lastTry.get(name);
        int n = tries.containsKey(name) ? tries.get(name) : 0;
        if (n < max && (last == null || now - last > 3500)) {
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
        typing = s.optBoolean("f");

        String nk = s.optString("n", "");
        if (!nk.isEmpty() && !nk.equalsIgnoreCase(nativeKey)) {
            nativeKey = nk;
            sp.edit().putString("kakao_native", nk).apply();
        }
        if (!platformDone && !nativeKey.isEmpty() && !hash.isEmpty() && t.contains(hash)
                && t.contains(getPackageName())) {
            platformDone = true; // 등록된 키 해시·패키지명이 화면 글자로 보이면 저장 완료
        }
        if (!k.isEmpty() && !k.equalsIgnoreCase(key)) {
            key = k;
            keyState = K_UNKNOWN;
            testKey(true);
        }
        checkClipboard();
        if (keyState == K_OK && !nativeKey.isEmpty() && platformDone) {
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
                say("1/5 · 로그인 확인",
                        "휴대폰 위쪽에 온 카카오톡 알림을 눌러 주세요.\n\n"
                                + "카카오톡이 열리면 [확인] 버튼을 누르고,\n이 화면으로 다시 돌아오세요.\n\n돌아오면 저절로 다음으로 넘어가요.");
            } else {
                say("1/5 · 로그인 (이것만 해 주세요)",
                        "아래에서 카카오 아이디·비밀번호를 쓰고 노란 [로그인]을 누르세요.",
                        "① 아래 칸을 누르고 카카오 아이디(이메일이나 전화번호)를 쓰세요.\n"
                                + "② 두 번째 칸에 비밀번호를 쓰세요.\n"
                                + "③ 노란색 [로그인] 버튼을 누르세요.\n\n"
                                + "로그인 뒤에는 앱이 알아서 진행해요.\n안내 칸이 거슬리면 [숨기기]를 누르세요.");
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
            say("2/5 · 처음 한 번만 하는 가입",
                    "동의 칸을 확인하고 빨간 테두리 버튼을 눌러 주세요.\n\n"
                            + "앱이 동의 칸을 체크해 두었어요. 빈 칸이 있으면 직접 눌러 체크해 주세요.\n"
                            + "화면에서 빨갛게 깜빡이는 버튼을 눌러 주세요.\n"
                            + "(보통 [동의하고 계속하기] 또는 [확인]이에요)");
            auto("terms", "__fm.checkAll()", null, 1);
            js("__fm.mark('^(동의하고 계속하기|동의하고 시작하기|가입하기|가입 완료|시작하기|확인|다음)$','button,a,[role=button]')");
            return;
        }

        // ③ 앱 만들기 입력창
        if (!inApp && t.contains("앱 이름") && (t.contains("저장") || t.contains("추가") || t.contains("생성"))
                && (dlg || path.contains("new") || path.contains("create") || path.contains("regist"))) {
            say("2/5 · 검색용 앱 만들기",
                    "빈 칸을 채우고 빨간 테두리 [저장]을 눌러 주세요.",
                    "앱이 아래처럼 써 두었어요. 틀리거나 빈 칸이 있으면 직접 고쳐 주세요.\n"
                            + "• 앱 이름: FlyMove\n"
                            + "• 회사명(사업자명): 개인\n"
                            + "• 카테고리: 눌러서 아무거나 (예: 여행)\n"
                            + "• 맨 아래 동의 칸: 체크 ✔\n\n"
                            + "다 됐으면 빨갛게 깜빡이는 [저장]을 눌러 주세요.\n"
                            + "‘필수 항목’ 오류가 뜨면 빨간 글씨가 있는 칸을 채우면 돼요.");
            auto("formfill", "__fm.fill('앱 ?이름','FlyMove');__fm.fill('(회사|사업자)','개인');__fm.pickSelects();__fm.checkAll()", null, 1);
            js("__fm.mark('^(저장|추가|생성|만들기)$','button,[role=button]',true)");
            return;
        }

        // ④ 앱 목록
        if (!inApp && path.startsWith("/console")) {
            if (t.contains("FlyMove")) {
                say("2/5 · 앱 열기", "만들어 둔 ‘FlyMove’ 앱을 여는 중이에요…\n\n"
                        + (manual("open") ? "빨갛게 깜빡이는 ‘FlyMove’를 눌러 주세요." : "잠시만 기다려 주세요."));
                auto("open", "__fm.click('^FlyMove')", "__fm.mark('^FlyMove')");
            } else {
                say("2/5 · 검색용 앱 만들기", "검색에 쓸 ‘앱’을 하나 만드는 중이에요…\n\n"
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
        if (key.isEmpty() || keyState == K_BAD || nativeKey.isEmpty()) {
            boolean keysVisible = t.contains("REST API") && t.contains("키");
            if (keysVisible) {
                say("3/5 · 앱 키 가져오기",
                        "검색 키가 화면에 가려져 있어요.\n\n"
                                + "빨갛게 깜빡이는 [복사] 버튼을 한 번 눌러 주세요.\n"
                                + "앱이 복사된 키를 알아서 가져가요.");
                js(key.isEmpty() || keyState == K_BAD
                        ? "__fm.markNear('REST ?API ?키','(복사|Copy)')"
                        : "__fm.markNear('네이티브 ?앱 ?키','(복사|Copy)')");
            } else {
                say("3/5 · 앱 키 가져오기", "앱 키를 찾는 중이에요…\n\n"
                        + (manual("keys") ? "왼쪽 메뉴에서 빨갛게 깜빡이는 [앱 키]를 눌러 주세요." : "잠시만 기다려 주세요."));
                auto("keys", "__fm.click('^(앱 키|플랫폼 키|키|요약 정보)$','a,li,span,button,[role=menuitem],[role=tab]')",
                        "__fm.mark('^(앱 키|플랫폼 키|키|요약 정보)$','a,li,span,button,[role=menuitem],[role=tab]')");
            }
            return;
        }

        // 검색 키 확인됨 → 지도용 앱 등록 (패키지명 + 키 해시)
        if (keyState == K_OK) {
            boolean form = t.contains("패키지") && (t.contains("키 해시") || t.contains("키해시"));
            String longText = "카카오맵 지도를 이 휴대폰 앱에서 쓰도록 등록하는 단계예요.\n\n"
                    + "적을 내용 (아래 버튼으로 복사돼요)\n"
                    + "• 패키지명: " + getPackageName() + "\n"
                    + "• 키 해시: " + hash + "\n\n"
                    + "① 빈 칸을 누르고 길게 눌러 [붙여넣기]\n"
                    + "② 빨간 테두리 [저장]을 누르세요.\n"
                    + "다 했으면 [✔ 저장까지 다 했어요]를 누르세요.";
            if (form) {
                say("5/5 · 지도 등록 (마지막!)",
                        "앱이 칸을 채웠어요. 빨간 테두리 [저장]을 눌러 주세요.", longText);
                auto("platfill", "__fm.fill('패키지','" + getPackageName() + "');__fm.fill('키 ?해시','" + hash + "')", null, 1);
                js("__fm.mark('^(저장|등록|추가|확인)$','button,[role=button]',true)");
            } else if (!manual("plat1")) {
                say("5/5 · 지도 등록 (마지막!)", "지도 등록 화면으로 가는 중이에요… 잠시만요.", longText);
                auto("plat1", "__fm.click('^(플랫폼 키|플랫폼)$','a,li,span,button,[role=menuitem],[role=tab]')",
                        "__fm.mark('^(플랫폼 키|플랫폼)$','a,li,span,button,[role=menuitem],[role=tab]')");
            } else if (!manual("plat2")) {
                say("5/5 · 지도 등록 (마지막!)", "안드로이드 등록 칸을 여는 중이에요… 잠시만요.", longText);
                auto("plat2", "__fm.click('(Android|안드로이드).{0,12}(등록|추가|정보)|^(Android|안드로이드)$','button,a,[role=button],span,div,li')",
                        "__fm.mark('(Android|안드로이드).{0,12}(등록|추가|정보)|^(Android|안드로이드)$','button,a,[role=button],span,div,li')");
            } else {
                say("5/5 · 지도 등록 (마지막!)",
                        "왼쪽 메뉴 [플랫폼 키] → 네이티브 앱 키 → [Android] 칸을 눌러 주세요.", longText);
                js("__fm.mark('(Android|안드로이드)','button,a,[role=button],span,li')");
            }
            return;
        }

        // 키는 있음 → 카카오맵 사용 설정 ON
        boolean mapPage = t.contains("카카오맵") && (t.contains("사용 설정") || t.contains("활성화")) && t.contains("상태");
        if (!mapPage) {
            say("4/5 · 카카오맵 켜기", "마지막 단계예요!\n‘카카오맵’ 설정 화면으로 가는 중이에요…\n\n"
                    + (manual("mapmenu") ? "왼쪽 메뉴에서 빨갛게 깜빡이는 [카카오맵]을 눌러 주세요." : "잠시만 기다려 주세요."));
            auto("mapmenu", "__fm.click('^카카오맵$','a,li,span,button,[role=menuitem]')",
                    "__fm.mark('^카카오맵$','a,li,span,button,[role=menuitem]')");
            return;
        }
        if (dlg) {
            say("4/5 · 카카오맵 켜기", "확인 창이 떴어요.\n\n빨갛게 깜빡이는 [확인] 버튼을 눌러 주세요.");
            auto("mapok", "__fm.click('^(확인|사용|사용하기|활성화|설정|저장|동의)$','button,[role=button]',true)",
                    "__fm.mark('^(확인|사용|사용하기|활성화|설정|저장|동의)$','button,[role=button]',true)");
            return;
        }
        if (keyState == K_NEED_MAP || keyState == K_UNKNOWN) {
            boolean looksOn = t.contains("ON") && !t.contains("OFF");
            if (looksOn) {
                say("4/5 · 거의 끝났어요!",
                        "카카오맵이 켜졌어요.\n\n카카오 쪽에 반영되기까지 1~2분쯤 걸려요.\n이 화면을 그대로 두고 잠시만 기다려 주세요.\n끝나면 저절로 알려 드려요.");
            } else {
                say("4/5 · 카카오맵 켜기",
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
            if (HEX32.matcher(c).matches() && keyState == K_OK && nativeKey.isEmpty() && !c.equalsIgnoreCase(key)) {
                nativeKey = c;
                sp.edit().putString("kakao_native", c).apply();
                return;
            }
            if (HEX32.matcher(c).matches() && !c.equalsIgnoreCase(key) && !c.equalsIgnoreCase(nativeKey)) {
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
                if (keyState == K_OK && !nativeKey.isEmpty() && platformDone) finishOk();
            });
        }).start();
    }

    private void finishOk() {
        if (done) return;
        done = true;
        h.removeCallbacks(poll);
        sp.edit().putString("kakao_key", key).putBoolean("kakao_skip", false)
                .putString("kakao_native", nativeKey).putString("kakao_native_hash", hash).apply();
        TextView tv = new TextView(this);
        tv.setText("✅ 연결이 끝났어요!\n\n이제 지도가 카카오맵으로 바뀌고,\n검색창에 장소 이름을 쓰고 🔍를 누르면 돼요.\n\n(예: 강동구청, 스타벅스 천호)");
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
