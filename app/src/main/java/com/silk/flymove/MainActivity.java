package com.silk.flymove;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.BitmapDrawable;
import android.location.Criteria;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.osmdroid.config.Configuration;
import org.osmdroid.config.IConfigurationProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private MapPane map;
    private android.widget.FrameLayout mapHolder;
    private TextView mapBadge;
    private double[] picked; // {위도, 경도}
    private boolean usingKakao, kakaoBlocked;
    private TextView status;
    private EditText searchBox;
    private SharedPreferences sp;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh();
            h.postDelayed(this, 400);
        }
    };

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = MockService.prefs(this);
        if (!MockService.running) {
            MockService.lat = Double.parseDouble(sp.getString("lat", "37.5665"));
            MockService.lng = Double.parseDouble(sp.getString("lng", "126.9780"));
        }
        MockService.speedIdx = sp.getInt("speed", 0);

        IConfigurationProvider cfg = Configuration.getInstance();
        cfg.load(this, sp);
        cfg.setUserAgentValue(getPackageName());
        File base = new File(getCacheDir(), "osmdroid");
        cfg.setOsmdroidBasePath(base);
        cfg.setOsmdroidTileCache(new File(base, "tiles"));

        setContentView(buildUi());
        askBasicPermissions();
        // 카카오 검색은 연결됐는데 지도는 아직이면 한 번 권하기
        if (!usingKakao && !sp.getBoolean("map_offer_shown", false)) {
            sp.edit().putBoolean("map_offer_shown", true).apply();
            h.postDelayed(() -> offerKakaoSetup(null), 600);
        }
    }

    // ---------- 화면 ----------

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        // 검색줄 (장소·주소 또는 좌표)
        LinearLayout top = new LinearLayout(this);
        top.setPadding(dp(8), dp(6), dp(8), dp(2));
        top.setGravity(Gravity.CENTER_VERTICAL);
        searchBox = new EditText(this);
        searchBox.setHint("장소·주소 검색 (예: 강남역) 또는 좌표");
        searchBox.setTextSize(15);
        searchBox.setSingleLine(true);
        searchBox.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        top.addView(searchBox, new LinearLayout.LayoutParams(0, -2, 1));
        Button go = new Button(this);
        go.setText("🔍");
        go.setOnClickListener(v -> search(searchBox.getText().toString()));
        go.setOnLongClickListener(v -> {
            offerKakaoSetup(null);
            return true;
        });
        searchBox.setOnEditorActionListener((v, id, e) -> {
            search(searchBox.getText().toString());
            return true;
        });
        top.addView(go, new LinearLayout.LayoutParams(dp(56), -2));
        root.addView(top);

        // 지도: 카카오맵(연결돼 있으면) 또는 OpenStreetMap
        mapHolder = new android.widget.FrameLayout(this);
        mapBadge = new TextView(this);
        mapBadge.setTextSize(14);
        mapBadge.setTextColor(0xFF000000);
        mapBadge.setBackgroundColor(0xEEFFF59D);
        mapBadge.setPadding(dp(12), dp(8), dp(12), dp(8));
        mapBadge.setText("🗺 카카오맵으로 바꾸려면 여기를 누르세요");
        mapBadge.setOnClickListener(v -> offerKakaoSetup(null));
        root.addView(mapHolder, new LinearLayout.LayoutParams(-1, 0, 1));
        buildMap();

        // 상태
        status = new TextView(this);
        status.setPadding(dp(12), dp(6), dp(12), dp(2));
        status.setTextSize(13);
        root.addView(status);

        // 속도
        LinearLayout row1 = new LinearLayout(this);
        row1.setGravity(Gravity.CENTER_VERTICAL);
        row1.setPadding(dp(8), 0, dp(8), 0);
        TextView sl = new TextView(this);
        sl.setText("속도");
        sl.setPadding(dp(4), 0, dp(8), 0);
        row1.addView(sl);
        Spinner speed = new Spinner(this);
        String[] labels = new String[Speeds.KMH.length];
        for (int i = 0; i < labels.length; i++) labels[i] = Speeds.label(i);
        speed.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, labels));
        speed.setSelection(MockService.speedIdx);
        speed.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> a, View v, int pos, long id) {
                MockService.speedIdx = pos;
                sp.edit().putInt("speed", pos).apply();
            }

            @Override
            public void onNothingSelected(AdapterView<?> a) {}
        });
        row1.addView(speed, new LinearLayout.LayoutParams(0, -2, 1));
        Button joy = new Button(this);
        joy.setText("🕹 조이스틱");
        joy.setOnClickListener(v -> toggleJoystick());
        row1.addView(joy);
        root.addView(row1);

        // 동작 버튼
        LinearLayout row2 = new LinearLayout(this);
        row2.setPadding(dp(8), 0, dp(8), dp(8));
        Button tp = new Button(this);
        tp.setText("순간이동");
        tp.setOnClickListener(v -> teleport());
        Button walk = new Button(this);
        walk.setText("걸어가기");
        walk.setOnClickListener(v -> walk());
        Button stop = new Button(this);
        stop.setText("정지");
        stop.setOnClickListener(v -> stopMock());
        LinearLayout.LayoutParams w = new LinearLayout.LayoutParams(0, -2, 1);
        row2.addView(tp, w);
        row2.addView(walk, new LinearLayout.LayoutParams(0, -2, 1));
        row2.addView(stop, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(row2);
        return root;
    }

    private void buildMap() {
        if (map != null) {
            map.onPause();
            map.onDestroy();
        }
        mapHolder.removeAllViews();
        double[] c = {MockService.lat, MockService.lng};
        String nk = sp.getString("kakao_native", "");
        boolean hashOk = Pins.keyHash(this).equals(sp.getString("kakao_native_hash", ""));
        usingKakao = false;
        if (!nk.isEmpty() && hashOk && !kakaoBlocked) {
            try {
                com.kakao.vectormap.KakaoMapSdk.init(getApplicationContext(), nk);
                map = new KakaoPane(this, c[0], c[1], why -> kakaoFailed(why));
                usingKakao = true;
            } catch (Throwable e) {
                map = null;
            }
        }
        if (map == null || !usingKakao) map = new OsmPane(this, c[0], c[1]);
        map.setTapListener(this::pick);
        mapHolder.addView(map.view(), new android.widget.FrameLayout.LayoutParams(-1, -1));
        if (!usingKakao) {
            android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(-2, -2,
                    Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            lp.topMargin = dp(8);
            mapHolder.addView(mapBadge, lp);
        }
        if (picked != null) map.setTarget(picked[0], picked[1]);
        map.onResume();
    }

    private void kakaoFailed(String why) {
        if (!usingKakao || isFinishing()) return;
        usingKakao = false;
        kakaoBlocked = true; // 이번 실행에서는 기본 지도로
        buildMap();

        String nk = sp.getString("kakao_native", "");
        String reason;
        if (why.contains("401") || why.toLowerCase(Locale.ROOT).contains("unauthorized")
                || why.contains("Auth")) {
            reason = "카카오가 이 앱을 아직 알아보지 못했어요.\n"
                    + "보통 ‘키 해시’ 등록이 안 됐거나, 등록한 지 얼마 안 돼서예요.\n"
                    + "등록했다면 5~10분 뒤 [다시 시도]를 눌러 보세요.";
        } else if (why.contains("403")) {
            reason = "카카오맵 사용이 꺼져 있거나 사용 권한이 없어요.\n[다시 연결하기]로 카카오맵 켜기를 확인해 주세요.";
        } else {
            reason = "카카오맵을 여는 중에 문제가 생겼어요.";
        }
        TextView tv = new TextView(this);
        tv.setTextSize(17);
        tv.setTextColor(0xFF000000);
        tv.setPadding(dp(24), dp(12), dp(24), 0);
        tv.setTextIsSelectable(true);
        tv.setText(reason + "\n\n"
                + "── 확인용 정보 (이 화면을 캡처해 주세요) ──\n"
                + "오류: " + why + "\n"
                + "패키지명: " + getPackageName() + "\n"
                + "키 해시: " + Pins.keyHash(this) + "\n"
                + "네이티브 앱 키: " + (nk.length() > 8 ? nk.substring(0, 6) + "…" + nk.substring(nk.length() - 4) : "(없음)"));
        new AlertDialog.Builder(this)
                .setTitle("카카오맵이 열리지 않았어요")
                .setView(tv)
                .setPositiveButton("다시 시도", (d, w) -> {
                    kakaoBlocked = false;
                    buildMap();
                })
                .setNeutralButton("다시 연결하기", (d, w) -> offerKakaoSetup(null))
                .setNegativeButton("닫기", null)
                .show();
    }

    private void pick(double lat, double lng) {
        picked = new double[]{lat, lng};
        map.setTarget(lat, lng);
    }

    // ---------- 장소 검색 (OpenStreetMap Nominatim → 없으면 Photon) ----------

    private static class Place {
        String name, addr, cat = "";
        double lat, lng;
    }

    private void search(String q) {
        final String query = q.trim();
        if (query.isEmpty()) return;
        if (query.matches("^-?\\d+(\\.\\d+)?[,\\s]+-?\\d+(\\.\\d+)?$")) {
            jumpTo(query);
            return;
        }
        lastQuery = query;
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(searchBox.getWindowToken(), 0);
        Toast.makeText(this, "검색 중…", Toast.LENGTH_SHORT).show();
        final double cLat = map.center()[0];
        final double cLng = map.center()[1];
        final String key = sp.getString("kakao_key", "");
        if (key.isEmpty() && !sp.getBoolean("kakao_skip", false)) {
            offerKakaoSetup(query);
            return;
        }
        new Thread(() -> {
            List<Place> res = new ArrayList<>();
            String err = null;
            if (!key.isEmpty()) {
                try {
                    res = kakao(key, query, cLat, cLng);
                } catch (KakaoError e) {
                    err = e.getMessage();
                } catch (Exception ignored) {}
            }
            final String kakaoErr = err;
            if (kakaoErr != null) runOnUiThread(() -> Toast.makeText(this, kakaoErr, Toast.LENGTH_LONG).show());
            if (res.isEmpty()) try { res = nominatim(query, cLat, cLng); } catch (Exception ignored) {}
            if (res.isEmpty()) {
                try { res = photon(query, cLat, cLng); } catch (Exception ignored) {}
            }
            final List<Place> out = res;
            runOnUiThread(() -> showResults(out));
        }).start();
    }

    private static String httpGet(String url) throws IOException {
        return httpGet(url, null);
    }

    static class HttpError extends IOException {
        final int code;
        final String body;

        HttpError(int code, String body) {
            super("HTTP " + code);
            this.code = code;
            this.body = body;
        }
    }

    static class KakaoError extends Exception {
        KakaoError(String m) {
            super(m);
        }
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toString("UTF-8");
    }

    private static String httpGet(String url, String auth) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(10000);
        c.setRequestProperty("User-Agent", "FlyMove/1.0 (personal Android app)");
        c.setRequestProperty("Accept-Language", "ko,en");
        if (auth != null) c.setRequestProperty("Authorization", auth);
        try {
            int code = c.getResponseCode();
            if (code >= 400) throw new HttpError(code, readAll(c.getErrorStream()));
            return readAll(c.getInputStream());
        } finally {
            c.disconnect();
        }
    }

    // ---------- 카카오 로컬 API ----------

    private static List<Place> kakao(String key, String q, double lat, double lng) throws Exception {
        String auth = "KakaoAK " + key;
        String enc = URLEncoder.encode(q, "UTF-8");
        List<Place> out = new ArrayList<>();
        try {
            // 1) 키워드(가게·장소) 검색: 지금 보는 지도 중심에 가까운 결과를 함께 고려
            JSONObject kw = new JSONObject(httpGet("https://dapi.kakao.com/v2/local/search/keyword.json?size=15"
                    + "&x=" + lng + "&y=" + lat + "&query=" + enc, auth));
            JSONArray docs = kw.getJSONArray("documents");
            for (int i = 0; i < docs.length(); i++) {
                JSONObject d = docs.getJSONObject(i);
                Place p = new Place();
                p.name = d.optString("place_name");
                String road = d.optString("road_address_name", "");
                p.addr = road.isEmpty() ? d.optString("address_name", "") : road;
                String cat = d.optString("category_group_name", "");
                if (cat.isEmpty()) {
                    String full = d.optString("category_name", "");
                    int gt = full.lastIndexOf('>');
                    cat = gt >= 0 ? full.substring(gt + 1).trim() : full.trim();
                }
                p.cat = cat;
                p.lng = Double.parseDouble(d.getString("x"));
                p.lat = Double.parseDouble(d.getString("y"));
                out.add(p);
            }
            // 2) 결과가 없으면 주소 검색
            if (out.isEmpty()) {
                JSONObject ad = new JSONObject(httpGet(
                        "https://dapi.kakao.com/v2/local/search/address.json?size=15&query=" + enc, auth));
                JSONArray a = ad.getJSONArray("documents");
                for (int i = 0; i < a.length(); i++) {
                    JSONObject d = a.getJSONObject(i);
                    Place p = new Place();
                    p.name = d.optString("address_name");
                    JSONObject road = d.optJSONObject("road_address");
                    p.addr = road != null ? road.optString("address_name", "") : "";
                    p.lng = Double.parseDouble(d.getString("x"));
                    p.lat = Double.parseDouble(d.getString("y"));
                    out.add(p);
                }
            }
        } catch (HttpError e) {
            if (e.code == 401) throw new KakaoError("카카오 연결이 풀렸어요. 🔍 버튼을 길게 누르고 [연결 안내 시작]을 눌러 주세요.");
            if (e.code == 403) {
                throw new KakaoError("카카오맵 사용이 아직 꺼져 있어요. 🔍 버튼을 길게 누르고 [연결 안내 시작]을 눌러 주세요."
                        + " (지금은 간단 검색으로 찾아요)");
            }
            if (e.code == 429) throw new KakaoError("카카오 검색 하루 한도를 넘었어요. OpenStreetMap으로 검색합니다.");
            throw e;
        }
        return out;
    }

    private String pendingQuery;
    private static final int REQ_KAKAO = 7;

    /** 처음 검색할 때: 큰 글씨로 '자동 연결' 권하기 */
    private void offerKakaoSetup(final String thenSearch) {
        TextView tv = new TextView(this);
        tv.setText("카카오맵 지도와 카카오 검색을 쓰려면\n카카오에 한 번 연결해야 해요.\n\n"
                + "카카오 개발자 화면을 열고, 지금 어디에 있는지\n"
                + "어디를 눌러야 하는지 한 단계씩 알려 드려요.\n(5분쯤 걸려요)");
        tv.setTextSize(20);
        tv.setTextColor(0xFF000000);
        tv.setPadding(dp(24), dp(20), dp(24), dp(4));
        new AlertDialog.Builder(this)
                .setTitle("카카오맵 연결")
                .setView(tv)
                .setPositiveButton("연결 안내 시작", (d, w) -> {
                    pendingQuery = thenSearch;
                    startActivityForResult(new Intent(this, KakaoSetupActivity.class), REQ_KAKAO);
                })
                .setNeutralButton("나중에", (d, w) -> {
                    sp.edit().putBoolean("kakao_skip", true).apply();
                    if (thenSearch != null) search(thenSearch);
                })
                .setNegativeButton("키 직접 넣기", (d, w) -> askKakaoKey(thenSearch))
                .show();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_KAKAO && res == RESULT_OK) {
            Toast.makeText(this, "카카오 연결이 끝났어요", Toast.LENGTH_SHORT).show();
            kakaoBlocked = false;
            buildMap();
            if (pendingQuery != null) {
                String q = pendingQuery;
                pendingQuery = null;
                search(q);
            }
        }
    }

    private void askKakaoKey(final String thenSearch) {
        final EditText in = new EditText(this);
        in.setSingleLine(true);
        in.setHint("REST API 키 (32자리)");
        in.setText(sp.getString("kakao_key", ""));
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(20), dp(4), dp(20), 0);
        box.addView(in, new LinearLayout.LayoutParams(-1, -2));
        new AlertDialog.Builder(this)
                .setTitle("카카오 검색 키")
                .setMessage("가게·장소까지 잘 찾으려면 카카오 REST API 키가 필요해요.\n\n"
                        + "1) developers.kakao.com 로그인 → 내 애플리케이션 → 애플리케이션 추가\n"
                        + "2) 앱 키 → ‘REST API 키’ 복사\n"
                        + "3) 제품 설정 → 카카오맵 → 사용 설정 ON\n\n"
                        + "키는 이 휴대폰에만 저장돼요. 나중에 바꾸려면 🔍 버튼을 길게 누르세요.")
                .setView(box)
                .setPositiveButton("저장", (d, w) -> {
                    sp.edit().putString("kakao_key", in.getText().toString().trim())
                            .putBoolean("kakao_skip", false).apply();
                    if (thenSearch != null) search(thenSearch);
                })
                .setNeutralButton("키 없이 검색", (d, w) -> {
                    sp.edit().putBoolean("kakao_skip", true).apply();
                    if (thenSearch != null) search(thenSearch);
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private static List<Place> nominatim(String q, double lat, double lng) throws Exception {
        // 현재 지도 주변(±1도)을 우선으로 하되 밖의 결과도 허용
        String url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=15&accept-language=ko"
                + "&viewbox=" + (lng - 1) + "," + (lat + 1) + "," + (lng + 1) + "," + (lat - 1)
                + "&q=" + URLEncoder.encode(q, "UTF-8");
        JSONArray arr = new JSONArray(httpGet(url));
        List<Place> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            Place p = new Place();
            p.lat = Double.parseDouble(o.getString("lat"));
            p.lng = Double.parseDouble(o.getString("lon"));
            String disp = o.optString("display_name", "");
            p.name = o.optString("name", "");
            if (p.name.isEmpty()) p.name = disp.split(",")[0].trim();
            p.addr = shortAddr(disp, p.name);
            out.add(p);
        }
        return out;
    }

    private static List<Place> photon(String q, double lat, double lng) throws Exception {
        String url = "https://photon.komoot.io/api/?limit=15&lat=" + lat + "&lon=" + lng
                + "&q=" + URLEncoder.encode(q, "UTF-8");
        JSONArray feats = new JSONObject(httpGet(url)).getJSONArray("features");
        List<Place> out = new ArrayList<>();
        for (int i = 0; i < feats.length(); i++) {
            JSONObject f = feats.getJSONObject(i);
            JSONArray xy = f.getJSONObject("geometry").getJSONArray("coordinates");
            JSONObject pr = f.getJSONObject("properties");
            Place p = new Place();
            p.lng = xy.getDouble(0);
            p.lat = xy.getDouble(1);
            p.name = pr.optString("name", pr.optString("street", q));
            StringBuilder a = new StringBuilder();
            for (String k : new String[]{"city", "district", "street", "housenumber"}) {
                String v = pr.optString(k, "");
                if (!v.isEmpty()) a.append(a.length() > 0 ? " " : "").append(v);
            }
            p.addr = a.toString();
            out.add(p);
        }
        return out;
    }

    /** "강남역, 강남대로, 역삼동, 강남구, 서울특별시, 06232, 대한민국" → "서울특별시 강남구 역삼동 강남대로" */
    private static String shortAddr(String disp, String name) {
        String[] parts = disp.split(",");
        List<String> keep = new ArrayList<>();
        for (String raw : parts) {
            String t = raw.trim();
            if (t.isEmpty() || t.equals(name) || t.equals("대한민국") || t.matches("\\d{5}")) continue;
            keep.add(0, t); // 큰 단위부터
        }
        StringBuilder sb = new StringBuilder();
        for (String t : keep) sb.append(sb.length() > 0 ? " " : "").append(t);
        String s = sb.toString();
        return s.length() > 60 ? s.substring(0, 60) + "…" : s;
    }

    private String lastQuery = "";

    private static double distM(double la1, double lo1, double la2, double lo2) {
        double r = 6371000, dLa = Math.toRadians(la2 - la1), dLo = Math.toRadians(lo2 - lo1);
        double h = Math.sin(dLa / 2) * Math.sin(dLa / 2)
                + Math.cos(Math.toRadians(la1)) * Math.cos(Math.toRadians(la2)) * Math.sin(dLo / 2) * Math.sin(dLo / 2);
        return 2 * r * Math.asin(Math.sqrt(h));
    }

    private static String distText(double m) {
        if (m < 1000) return Math.round(m) + "m";
        if (m < 100000) return String.format(Locale.US, "%.1fkm", m / 1000);
        return Math.round(m / 1000) + "km";
    }

    /** 검색 결과: 큰 글씨 카드 목록. 카드를 누르면 지도에서 보기, [순간이동]은 바로 이동 */
    private void showResults(final List<Place> res) {
        if (isFinishing()) return;
        if (res.isEmpty()) {
            Toast.makeText(this, "검색 결과가 없어요. 지역 이름을 함께 넣어 보세요. (예: 강남 스타벅스)", Toast.LENGTH_LONG).show();
            return;
        }
        final android.app.Dialog dlg = new android.app.Dialog(this, android.R.style.Theme_Material_Light_NoActionBar);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFF2F3F5);

        // 머리말
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setBackgroundColor(0xFFFFFFFF);
        head.setPadding(dp(18), dp(14), dp(8), dp(14));
        TextView title = new TextView(this);
        title.setText("‘" + lastQuery + "’ 검색 결과 " + res.size() + "곳");
        title.setTextSize(20);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFF111111);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button close = new Button(this);
        close.setText("닫기");
        close.setTextSize(16);
        close.setOnClickListener(v -> dlg.dismiss());
        head.addView(close);
        root.addView(head);
        TextView hint = new TextView(this);
        hint.setText("정확한 순서예요 · 거리는 지금 보는 지도 가운데 기준이에요");
        hint.setTextSize(14);
        hint.setTextColor(0xFF666666);
        hint.setPadding(dp(18), dp(8), dp(18), dp(4));
        root.addView(hint);

        // 거리는 지금 보는 지도 가운데 기준
        final double cLa = map.center()[0], cLo = map.center()[1];

        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(12), dp(4), dp(12), dp(16));
        for (int i = 0; i < res.size(); i++) {
            final Place p = res.get(i);
            LinearLayout cardV = new LinearLayout(this);
            cardV.setOrientation(LinearLayout.VERTICAL);
            cardV.setPadding(dp(16), dp(14), dp(12), dp(12));
            android.graphics.drawable.GradientDrawable cbg = new android.graphics.drawable.GradientDrawable();
            cbg.setColor(0xFFFFFFFF);
            cbg.setCornerRadius(dp(14));
            cardV.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x22000000), cbg, null));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
            clp.topMargin = dp(10);

            // 1줄: 번호 + 이름 + 거리
            LinearLayout r1 = new LinearLayout(this);
            r1.setGravity(Gravity.CENTER_VERTICAL);
            TextView num = new TextView(this);
            num.setText(String.valueOf(i + 1));
            num.setTextSize(14);
            num.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            num.setTextColor(0xFFFFFFFF);
            num.setGravity(Gravity.CENTER);
            android.graphics.drawable.GradientDrawable nb = new android.graphics.drawable.GradientDrawable();
            nb.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            nb.setColor(0xFF1E88E5);
            num.setBackground(nb);
            r1.addView(num, new LinearLayout.LayoutParams(dp(28), dp(28)));
            TextView nm = new TextView(this);
            nm.setText(p.name);
            nm.setTextSize(20);
            nm.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            nm.setTextColor(0xFF111111);
            nm.setPadding(dp(10), 0, dp(8), 0);
            r1.addView(nm, new LinearLayout.LayoutParams(0, -2, 1));
            TextView ds = new TextView(this);
            ds.setText(distText(distM(cLa, cLo, p.lat, p.lng)));
            ds.setTextSize(15);
            ds.setTextColor(0xFF1E88E5);
            r1.addView(ds);
            cardV.addView(r1);

            // 2줄: 분류 꼬리표 + 주소
            LinearLayout r2 = new LinearLayout(this);
            r2.setGravity(Gravity.CENTER_VERTICAL);
            r2.setPadding(dp(38), dp(6), 0, 0);
            if (!p.cat.isEmpty()) {
                TextView cat = new TextView(this);
                cat.setText(p.cat);
                cat.setTextSize(13);
                cat.setTextColor(0xFF37474F);
                cat.setPadding(dp(8), dp(2), dp(8), dp(2));
                android.graphics.drawable.GradientDrawable tb = new android.graphics.drawable.GradientDrawable();
                tb.setColor(0xFFE3EBF0);
                tb.setCornerRadius(dp(8));
                cat.setBackground(tb);
                r2.addView(cat);
            }
            TextView ad = new TextView(this);
            ad.setText(p.addr);
            ad.setTextSize(15);
            ad.setTextColor(0xFF555555);
            ad.setPadding(p.cat.isEmpty() ? 0 : dp(8), 0, 0, 0);
            r2.addView(ad, new LinearLayout.LayoutParams(0, -2, 1));
            cardV.addView(r2);

            // 3줄: 버튼
            LinearLayout r3 = new LinearLayout(this);
            r3.setGravity(Gravity.END);
            r3.setPadding(0, dp(8), 0, 0);
            Button see = new Button(this);
            see.setText("📍 지도에서 보기");
            see.setTextSize(15);
            see.setOnClickListener(v -> {
                dlg.dismiss();
                goPlace(p);
            });
            Button tp = new Button(this);
            tp.setText("⚡ 여기로 순간이동");
            tp.setTextSize(15);
            tp.setTextColor(0xFFFFFFFF);
            tp.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF1E88E5));
            tp.setOnClickListener(v -> {
                dlg.dismiss();
                goPlace(p);
                teleport();
            });
            r3.addView(see);
            r3.addView(tp);
            cardV.addView(r3);

            cardV.setOnClickListener(v -> {
                dlg.dismiss();
                goPlace(p);
            });
            list.addView(cardV, clp);
        }
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        dlg.setContentView(root);
        dlg.show();
    }

    private void goPlace(Place p) {
        map.moveTo(p.lat, p.lng, 17, true);
        pick(p.lat, p.lng);
    }

    private void jumpTo(String s) {
        String[] parts = s.trim().split("[,\\s]+");
        try {
            double la = Double.parseDouble(parts[0]);
            double lo = Double.parseDouble(parts[1]);
            if (Math.abs(la) > 90 || Math.abs(lo) > 180) throw new IllegalArgumentException();
            map.moveTo(la, lo, 0, true);
            pick(la, lo);
        } catch (Exception e) {
            Toast.makeText(this, "좌표 형식: 37.5665,126.9780", Toast.LENGTH_SHORT).show();
        }
    }

    private static String fmt(double la, double lo) {
        return String.format(Locale.US, "%.6f, %.6f", la, lo);
    }

    private void refresh() {
        map.setCurrent(MockService.lat, MockService.lng);
        if (MockService.running) {
            String mode = MockService.walking ? "목표로 이동 중" : (MockService.joyShown ? "조이스틱 켜짐" : "제자리");
            status.setText("● 실행 중 · " + mode + "\n" + fmt(MockService.lat, MockService.lng));
        } else {
            status.setText("○ 정지됨 · 지도를 눌러 목표를 고른 뒤 ‘순간이동’\n" + fmt(MockService.lat, MockService.lng));
        }
    }

    // ---------- 동작 ----------

    private double[] targetOrCenter() {
        if (picked != null) return picked;
        return map.center();
    }

    private void send(Intent i) {
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
    }

    private void teleport() {
        if (!ready()) return;
        double[] p = targetOrCenter();
        send(new Intent(this, MockService.class).setAction(MockService.A_TELEPORT)
                .putExtra(MockService.X_LAT, p[0])
                .putExtra(MockService.X_LNG, p[1]));
    }

    private void walk() {
        if (picked == null) {
            Toast.makeText(this, "먼저 지도에서 목표 지점을 눌러 주세요", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!ready()) return;
        send(new Intent(this, MockService.class).setAction(MockService.A_WALK)
                .putExtra(MockService.X_START_LAT, MockService.lat)
                .putExtra(MockService.X_START_LNG, MockService.lng)
                .putExtra(MockService.X_LAT, picked[0])
                .putExtra(MockService.X_LNG, picked[1]));
    }

    private void stopMock() {
        stopService(new Intent(this, MockService.class));
    }

    private void toggleJoystick() {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("다른 앱 위에 표시")
                    .setMessage("게임 화면 위에 조이스틱을 띄우려면 이 권한이 필요해요.")
                    .setPositiveButton("설정 열기", (d, w) -> startActivity(new Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName()))))
                    .setNegativeButton("닫기", null)
                    .show();
            return;
        }
        if (!ready()) return;
        // 아직 실행 전이면 지금 위치에서 시작
        send(new Intent(this, MockService.class).setAction(MockService.A_JOY)
                .putExtra(MockService.X_START_LAT, MockService.lat)
                .putExtra(MockService.X_START_LNG, MockService.lng));
    }

    // ---------- 권한·설정 확인 ----------

    private void askBasicPermissions() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.POST_NOTIFICATIONS}, 1);
        } else if (Build.VERSION.SDK_INT >= 23) {
            requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, 1);
        }
    }

    private boolean ready() {
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "위치 권한을 허용해 주세요", Toast.LENGTH_SHORT).show();
            askBasicPermissions();
            return false;
        }
        if (MockService.running) return true;
        if (!isMockApp()) {
            new AlertDialog.Builder(this)
                    .setTitle("모의 위치 앱 설정 필요")
                    .setMessage("설정 → 개발자 옵션 → ‘모의 위치 앱 선택’에서 FlyMove를 골라 주세요.\n\n"
                            + "개발자 옵션이 안 보이면: 설정 → 휴대전화 정보 → 소프트웨어 정보에서 ‘빌드번호’를 7번 누르세요.")
                    .setPositiveButton("개발자 옵션 열기", (d, w) -> {
                        try {
                            startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
                        } catch (Exception e) {
                            startActivity(new Intent(Settings.ACTION_SETTINGS));
                        }
                    })
                    .setNegativeButton("닫기", null)
                    .show();
            return false;
        }
        return true;
    }

    @SuppressWarnings("deprecation")
    private boolean isMockApp() {
        LocationManager lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        String test = "flymove_check";
        try {
            lm.addTestProvider(test, false, false, false, false, true, true, true,
                    Criteria.POWER_LOW, Criteria.ACCURACY_FINE);
        } catch (SecurityException e) {
            return false;
        } catch (Exception e) {
            return true; // 다른 이유의 실패는 서비스 쪽에서 다시 확인
        }
        try { lm.removeTestProvider(test); } catch (Exception ignored) {}
        return true;
    }

    // ---------- 생명주기 ----------

    @Override
    protected void onResume() {
        super.onResume();
        map.onResume();
        h.post(tick);
    }

    @Override
    protected void onPause() {
        h.removeCallbacks(tick);
        map.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (map != null) map.onDestroy();
        super.onDestroy();
    }
}
