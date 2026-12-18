package com.silk.flymove;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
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
import android.widget.Toast;

import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 카카오 연결 길잡이.
 * 앱은 아무것도 대신 누르거나 쓰지 않는다. 사용자가 지금 어느 화면에 있는지 알아내서
 * "지금 위치"와 "다음에 누를 곳"을 정확한 메뉴 이름으로 알려 준다.
 * (화면에 보이는 키 값은 읽어서 저장한다.)
 */
public class KakaoSetupActivity extends Activity {

    private static final String START = "https://developers.kakao.com/console/app";
    private static final String DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final Pattern APP_PATH = Pattern.compile("/console/app/(\\d+)");
    private static final Pattern HEX32 = Pattern.compile("^[0-9a-fA-F]{32}$");
    private static final String MENU = "왼쪽 메뉴(안 보이면 화면 오른쪽 위 ☰ 줄 세 개 버튼)";

    private static final int K_UNKNOWN = 0, K_OK = 1, K_NEED_MAP = 2, K_BAD = 3;

    private WebView web;
    private TextView whereView, nextView, checkView, detailView;
    private Button moreBtn;
    private LinearLayout card, copyRow;
    private TextView showChip;
    private boolean expanded, hidden;
    private SharedPreferences sp;
    private final Handler h = new Handler(Looper.getMainLooper());
    private String helperJs = "";
    private String key = "", nativeKey = "", hash = "", pkg = "";
    private volatile int keyState = K_UNKNOWN;
    private volatile boolean testing;
    private long lastTest;
    private boolean platformDone, done;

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
        pkg = getPackageName();
        platformDone = false; // 안내를 연 이상 등록을 다시 확인
        helperJs = readAsset("fm.js");
        setContentView(buildUi());
        show("화면 여는 중", "잠시만 기다려 주세요…", "");
        if (!key.isEmpty()) testKey();
        web.loadUrl(START);
        h.postDelayed(poll, 2000);
    }

    // ---------- 화면 ----------

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(8), dp(10), dp(8));
        card.setBackgroundColor(0xFFFFF59D);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        whereView = new TextView(this);
        whereView.setTextSize(15);
        whereView.setTypeface(Typeface.DEFAULT_BOLD);
        whereView.setTextColor(0xFF5D4037);
        head.addView(whereView, new LinearLayout.LayoutParams(0, -2, 1));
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

        nextView = new TextView(this);
        nextView.setTextSize(19);
        nextView.setTextColor(0xFF000000);
        nextView.setTypeface(Typeface.DEFAULT_BOLD);
        nextView.setLineSpacing(0, 1.1f);
        nextView.setPadding(0, dp(4), 0, dp(2));
        card.addView(nextView);

        copyRow = new LinearLayout(this);
        Button cp1 = smallBtn("패키지명 복사");
        cp1.setTextSize(16);
        cp1.setOnClickListener(v -> copy("패키지명", pkg));
        Button cp2 = smallBtn("키 해시 복사");
        cp2.setTextSize(16);
        cp2.setOnClickListener(v -> copy("키 해시", hash));
        copyRow.addView(cp1, new LinearLayout.LayoutParams(0, -2, 1));
        copyRow.addView(cp2, new LinearLayout.LayoutParams(0, -2, 1));
        copyRow.setVisibility(View.GONE);
        card.addView(copyRow);

        detailView = new TextView(this);
        detailView.setTextSize(17);
        detailView.setTextColor(0xFF222222);
        detailView.setLineSpacing(0, 1.1f);
        detailView.setPadding(0, dp(6), 0, dp(2));
        card.addView(detailView);

        checkView = new TextView(this);
        checkView.setTextSize(14);
        checkView.setTextColor(0xFF5D4037);
        checkView.setPadding(0, dp(6), 0, 0);
        card.addView(checkView);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.END);
        row.setTag("more");
        Button home = smallBtn("↻ 처음 화면으로");
        home.setOnClickListener(v -> web.loadUrl(START));
        Button quit = smallBtn("✕ 그만하기");
        quit.setOnClickListener(v -> finish());
        row.addView(home);
        row.addView(quit);
        card.addView(row);
        root.addView(card);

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

    private void render() {
        card.setVisibility(hidden ? View.GONE : View.VISIBLE);
        showChip.setVisibility(hidden ? View.VISIBLE : View.GONE);
        moreBtn.setText(expanded ? "접기 ▲" : "자세히 ▼");
        boolean hasDetail = detailView.getText().length() > 0;
        detailView.setVisibility(expanded && hasDetail ? View.VISIBLE : View.GONE);
        checkView.setVisibility(expanded ? View.VISIBLE : View.GONE);
        card.findViewWithTag("more").setVisibility(expanded ? View.VISIBLE : View.GONE);
    }

    /** where: 지금 화면 이름, next: 지금 누를 곳(한두 줄), detail: 자세한 설명 */
    private void show(String where, String next, String detail) {
        String w = "📍 지금 위치: " + where;
        if (!w.contentEquals(whereView.getText())) {
            whereView.setText(w);
            if (hidden) hidden = false; // 화면이 바뀌면 안내를 다시 보여 줌
        }
        String n = "👉 " + next;
        if (!n.contentEquals(nextView.getText())) nextView.setText(n);
        if (!detail.contentEquals(detailView.getText())) detailView.setText(detail);
        checkView.setText(checklist());
        render();
    }

    private String checklist() {
        String ok = "✅ ", no = "⬜ ";
        boolean restOk = keyState == K_OK || keyState == K_NEED_MAP;
        return "진행 상황\n"
                + (restOk ? ok : no) + "검색 키(REST API 키)\n"
                + (keyState == K_OK ? ok : no) + "카카오맵 사용 켜기\n"
                + (!nativeKey.isEmpty() ? ok : no) + "지도 키(네이티브 앱 키)\n"
                + (platformDone ? ok : no) + "패키지명·키 해시 등록";
    }

    private void copy(String what, String v) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("FlyMove", v));
        Toast.makeText(this, what + "을(를) 복사했어요.\n카카오 화면의 칸을 길게 누르고 [붙여넣기] 하세요.", Toast.LENGTH_LONG).show();
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void setupWeb() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setUserAgentString(DESKTOP_UA);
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
                h.postDelayed(poll, 800);
            }
        });
    }

    /** 누를 곳에 빨간 테두리만 표시 (화면을 움직이거나 누르지 않음) */
    private void mark(String re) {
        web.evaluateJavascript(helperJs + ";try{__fm.mark('" + re + "','a,button,[role=button],[role=tab],[role=menuitem],li,span')}catch(e){}", null);
    }

    private void unmark() {
        web.evaluateJavascript(helperJs + ";try{__fm.unmark()}catch(e){}", null);
    }

    // ---------- 화면 읽기 ----------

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
            h.postDelayed(this, 1500);
        }
    };

    private void handle(JSONObject s) {
        if (done) return;
        String url = s.optString("u", "");
        String t = s.optString("t", "");
        String iv = s.optString("iv", "");
        String lastClick = s.optString("lc", "");
        long sinceClick = s.optLong("la", 999999);

        Uri u = Uri.parse(url);
        String host = u.getHost() == null ? "" : u.getHost();
        String path = u.getPath() == null ? "" : u.getPath();
        Matcher m = APP_PATH.matcher(path);
        boolean inApp = host.endsWith("developers.kakao.com") && m.find();

        // 화면 종류 알아내기 (앱 안)
        boolean nativePage = inApp && t.contains("패키지명") && t.contains("키 해시");
        boolean restPage = inApp && !nativePage && (t.contains("호출 허용 IP") || t.contains("클라이언트 시크릿"));
        boolean keyList = inApp && !nativePage && !restPage && t.contains("REST API 키") && t.contains("네이티브 앱 키");
        boolean mapPage = inApp && !nativePage && !restPage && !keyList && t.contains("카카오맵")
                && t.contains("사용 설정") && t.contains("상태");

        // 화면에 보이는 키 값 읽기 (지금 화면에 맞는 것만)
        String k = s.optString("k", "");
        String nk = s.optString("n", "");
        if ((restPage || keyList) && !k.isEmpty() && !k.equalsIgnoreCase(key)) {
            key = k;
            keyState = K_UNKNOWN;
            sp.edit().putString("kakao_key", k).putBoolean("kakao_skip", false).apply();
            testKey();
        }
        if ((nativePage || keyList) && !nk.isEmpty() && !nk.equalsIgnoreCase(nativeKey)) {
            nativeKey = nk;
            sp.edit().putString("kakao_native", nk).apply();
        }
        checkClipboard(nativePage);
        if (keyState == K_NEED_MAP && SystemClock.elapsedRealtime() - lastTest > 6000) testKey();

        // 패키지명·키 해시 등록 확인: 칸에 둘 다 들어 있고 [저장]을 누른 뒤
        boolean valuesIn = nativePage && iv.contains(pkg) && iv.contains(hash);
        if (valuesIn && lastClick.contains("저장") && sinceClick < 15000 && !platformDone) {
            platformDone = true;
            sp.edit().putString("kakao_native_hash", hash).apply();
        }

        copyRow.setVisibility(View.GONE);

        if (keyState == K_OK && !nativeKey.isEmpty() && platformDone) {
            finishOk();
            return;
        }

        // ---- 로그인 ----
        if (host.contains("accounts.kakao.com") || host.startsWith("logins.") || path.contains("/login")) {
            if (t.contains("카카오톡") && (t.contains("인증") || t.contains("확인 요청")) && !t.contains("비밀번호")) {
                show("카카오 로그인 확인 화면",
                        "휴대폰 위쪽 카카오톡 알림을 눌러 [확인]을 누르고 이 화면으로 돌아오세요.", "");
            } else {
                show("카카오 로그인 화면",
                        "카카오 아이디·비밀번호를 쓰고 노란 [로그인]을 누르세요.",
                        "① 첫 번째 칸: 카카오 아이디 (이메일이나 전화번호)\n② 두 번째 칸: 비밀번호\n③ 노란색 [로그인] 버튼");
                mark("^로그인$");
            }
            return;
        }
        if (!host.endsWith("developers.kakao.com")) {
            show("카카오 개발자 사이트 밖", "[자세히 ▼] → [↻ 처음 화면으로]를 누르세요.", "");
            unmark();
            return;
        }

        // ---- 앱 밖 (목록·가입·앱 생성) ----
        if (!inApp) {
            if (t.contains("앱 이름") && t.contains("회사명") && t.contains("카테고리")) {
                show("앱 생성 화면",
                        "칸을 채우고 맨 아래 [저장]을 누르세요.",
                        "• 앱 이름: FlyMove\n• 회사명: 개인\n• 카테고리: 눌러서 아무거나 (예: 여행)\n"
                                + "• 맨 아래 운영 정책 확인 칸: 체크 ✔\n• 마지막으로 [저장]");
                mark("^저장$");
            } else if (t.contains("약관") && t.contains("동의")) {
                show("개발자 가입 화면",
                        "동의 칸을 모두 체크하고 아래 [가입]/[확인] 버튼을 누르세요.", "");
                mark("^(가입|회원가입|확인|동의하고 계속하기)$");
            } else if (t.contains("FlyMove")) {
                show("전체 앱 목록", "목록에서 [FlyMove]를 누르세요.", "");
                mark("^FlyMove");
            } else if (t.contains("회원가입") && !t.contains("앱 생성")) {
                show("카카오 개발자 첫 화면", "[회원가입]을 누르세요. (처음 한 번만)", "");
                mark("^회원가입$");
            } else {
                show("전체 앱 목록", "[앱 생성] 버튼을 누르세요.", "");
                mark("^[+]? ?앱 ?생성$");
            }
            return;
        }

        // ---- 앱 안: 지금 해야 할 일 정하기 ----
        String where = nativePage ? "네이티브 앱 키 설정 화면"
                : restPage ? "REST API 키 설정 화면"
                : keyList ? "[앱] > [플랫폼 키] 화면"
                : mapPage ? "[카카오맵] > [사용 설정] 화면"
                : t.contains("앱 기본 정보") ? "[앱] > [일반] 화면"
                : "FlyMove 앱 안의 다른 화면";

        // 1) 검색 키
        if (key.isEmpty() || keyState == K_BAD) {
            if (restPage) {
                show(where, "맨 위 REST API 키 옆 [복사]를 누르세요.", "복사하면 앱이 키를 알아서 가져가요.");
                mark("^복사$");
            } else if (keyList) {
                show(where, "[REST API 키] 줄의 키 이름을 누르세요.", "");
                mark("^REST API 키$");
            } else {
                show(where, MENU + "에서 [앱] → [플랫폼 키]를 누르세요.", "");
                mark("^플랫폼 키$");
            }
            return;
        }
        if (keyState == K_UNKNOWN) {
            show(where, "검색 키를 확인하는 중이에요… 잠시만요.", "");
            return;
        }
        // 2) 카카오맵 켜기
        if (keyState == K_NEED_MAP) {
            if (mapPage) {
                show(where, "[상태]를 눌러 ON으로 바꾸세요. 창이 뜨면 [확인]을 누르세요.",
                        "켠 뒤 1~2분 기다리면 앱이 저절로 확인해요.");
                mark("^(OFF|ON|사용 안 함)$");
            } else {
                show(where, MENU + "에서 [카카오맵] → [사용 설정]을 누르세요.", "");
                mark("^카카오맵$");
            }
            return;
        }
        // 3) 지도 키 + 패키지명·키 해시 등록
        if (nativePage) {
            copyRow.setVisibility(View.VISIBLE);
            String detail = "넣을 값 (위 버튼으로 복사)\n• [C] 패키지명: " + pkg + "\n• [E] 키 해시: " + hash
                    + "\n\n칸을 길게 누르면 [붙여넣기]가 나와요.\n이미 다른 키 해시가 있으면 지우지 말고 다음 줄에 추가하세요.";
            if (!iv.contains(pkg)) {
                show(where, "[패키지명 복사]를 누르고, [C] 패키지명 칸에 붙여넣으세요.", detail);
                mark("^패키지명$");
            } else if (!iv.contains(hash)) {
                show(where, "[키 해시 복사]를 누르고, [E] 키 해시 칸에 붙여넣으세요.", detail);
                mark("^키 해시$");
            } else {
                show(where, "둘 다 들어갔어요! 맨 아래 [저장]을 누르세요.", detail);
                mark("^저장$");
            }
            return;
        }
        if (keyList) {
            show(where, "[네이티브 앱 키] 줄의 키 이름을 누르세요.",
                    "키 이름이 안 눌리면 그 줄 오른쪽 [⋮] 또는 [설정]을 누르세요.");
            mark("^네이티브 앱 키$");
            return;
        }
        show(where, MENU + "에서 [앱] → [플랫폼 키]를 누르세요.", "");
        mark("^플랫폼 키$");
    }

    // ---------- 키 확인 ----------

    private void checkClipboard(boolean onNativePage) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return;
            ClipData cd = cm.getPrimaryClip();
            if (cd == null || cd.getItemCount() == 0) return;
            CharSequence cs = cd.getItemAt(0).coerceToText(this);
            if (cs == null) return;
            String c = cs.toString().trim();
            if (!HEX32.matcher(c).matches() || c.equalsIgnoreCase(key) || c.equalsIgnoreCase(nativeKey)) return;
            if (onNativePage) {
                nativeKey = c;
                sp.edit().putString("kakao_native", c).apply();
            } else {
                key = c;
                keyState = K_UNKNOWN;
                sp.edit().putString("kakao_key", c).putBoolean("kakao_skip", false).apply();
                testKey();
            }
        } catch (Exception ignored) {}
    }

    private void testKey() {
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
                if (fc == 200 || (fc == 400 && fb.contains("-10"))) keyState = K_OK;
                else if (fc == 401) keyState = K_BAD;
                else if (fc == 403) keyState = K_NEED_MAP;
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
        tv.setText("✅ 등록이 끝났어요!\n\n지도로 돌아가면 카카오맵이 열려요.\n"
                + "카카오 쪽 반영에 몇 분 걸릴 수 있어서, 바로 안 되면\n잠시 뒤 [다시 시도]를 누르세요.");
        tv.setTextSize(20);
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
