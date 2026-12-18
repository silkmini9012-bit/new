package com.silk.flymove;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.location.Criteria;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** 가짜 위치를 계속 내보내는 포그라운드 서비스 + 조이스틱 오버레이 */
public class MockService extends Service {

    static final String A_TELEPORT = "com.silk.flymove.TELEPORT";
    static final String A_WALK = "com.silk.flymove.WALK";
    static final String A_STOP = "com.silk.flymove.STOP";
    static final String A_JOY = "com.silk.flymove.JOY";
    static final String X_LAT = "lat", X_LNG = "lng", X_START_LAT = "slat", X_START_LNG = "slng";

    private static final String CH = "flymove";
    private static final long TICK_MS = 200;
    private static final double M_PER_DEG = 111320.0;

    // 같은 프로세스 안에서 화면과 공유하는 상태
    static volatile boolean running;
    static volatile boolean walking;
    static volatile boolean joyShown;
    static volatile double lat = 37.5665, lng = 126.9780;
    static volatile double tLat, tLng;
    static volatile float joyX, joyY;
    static volatile int speedIdx = 0;

    private LocationManager lm;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final List<String> providers = new ArrayList<>();
    private final Random rnd = new Random();
    private long lastTick;
    private float bearing, speedNow;
    private WindowManager wm;
    private View overlay;
    private TextView speedBtn;

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("flymove", MODE_PRIVATE);
    }

    static void savePos(Context c) {
        prefs(c).edit()
                .putString("lat", Double.toString(lat))
                .putString("lng", Double.toString(lng))
                .putInt("speed", speedIdx)
                .apply();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        speedIdx = prefs(this).getInt("speed", speedIdx);
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent == null ? null : intent.getAction();
        if (A_STOP.equals(a)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!running) {
            if (!startFg()) {
                stopSelf();
                return START_NOT_STICKY;
            }
            if (intent != null && intent.hasExtra(X_START_LAT)) {
                lat = intent.getDoubleExtra(X_START_LAT, lat);
                lng = intent.getDoubleExtra(X_START_LNG, lng);
            }
            if (!addProviders()) {
                Toast.makeText(this, "모의 위치 앱으로 FlyMove를 선택해 주세요", Toast.LENGTH_LONG).show();
                stopSelf();
                return START_NOT_STICKY;
            }
            running = true;
            lastTick = SystemClock.elapsedRealtime();
            h.post(loop);
        }
        if (A_TELEPORT.equals(a)) {
            walking = false;
            lat = intent.getDoubleExtra(X_LAT, lat);
            lng = intent.getDoubleExtra(X_LNG, lng);
            savePos(this);
        } else if (A_WALK.equals(a)) {
            tLat = intent.getDoubleExtra(X_LAT, lat);
            tLng = intent.getDoubleExtra(X_LNG, lng);
            walking = true;
        } else if (A_JOY.equals(a)) {
            if (overlay == null) showJoystick();
            else hideJoystick();
        }
        return START_NOT_STICKY;
    }

    // ---------- 알림 ----------

    private boolean startFg() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(CH, "가짜 위치 실행", NotificationManager.IMPORTANCE_LOW));
            b = new Notification.Builder(this, CH);
        } else {
            b = new Notification.Builder(this);
        }
        int piFlags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), piFlags);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, MockService.class).setAction(A_STOP), piFlags);
        PendingIntent joy = PendingIntent.getService(this, 2,
                new Intent(this, MockService.class).setAction(A_JOY), piFlags);
        Notification n = b.setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("FlyMove 실행 중")
                .setContentText("가짜 위치를 보내고 있어요")
                .setOngoing(true)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "조이스틱", joy).build())
                .addAction(new Notification.Action.Builder(null, "정지", stop).build())
                .build();
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            } else {
                startForeground(1, n);
            }
            return true;
        } catch (Exception e) {
            Toast.makeText(this, "위치 권한을 허용해 주세요", Toast.LENGTH_LONG).show();
            return false;
        }
    }

    // ---------- 모의 위치 제공자 ----------

    @SuppressWarnings("deprecation")
    private boolean addProviders() {
        List<String> want = new ArrayList<>();
        want.add(LocationManager.GPS_PROVIDER);
        want.add(LocationManager.NETWORK_PROVIDER);
        if (Build.VERSION.SDK_INT >= 31) want.add("fused");
        for (String p : want) {
            try {
                lm.addTestProvider(p, false, false, false, false, true, true, true,
                        Criteria.POWER_LOW, Criteria.ACCURACY_FINE);
                lm.setTestProviderEnabled(p, true);
                providers.add(p);
            } catch (SecurityException e) {
                return false; // 모의 위치 앱으로 선택되지 않음
            } catch (Exception ignored) {
                // 이 기기에 없는 제공자는 건너뜀
            }
        }
        return !providers.isEmpty();
    }

    private void removeProviders() {
        for (String p : providers) {
            try { lm.setTestProviderEnabled(p, false); } catch (Exception ignored) {}
            try { lm.removeTestProvider(p); } catch (Exception ignored) {}
        }
        providers.clear();
    }

    // ---------- 이동 루프 ----------

    private final Runnable loop = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            long now = SystemClock.elapsedRealtime();
            double dt = Math.min(1.0, (now - lastTick) / 1000.0);
            lastTick = now;
            step(dt);
            push();
            h.postDelayed(this, TICK_MS);
        }
    };

    private void step(double dt) {
        double mps = Speeds.KMH[speedIdx] / 3.6;
        double jx = joyX, jy = joyY;
        double mag = Math.min(1.0, Math.hypot(jx, jy));
        double east = 0, north = 0;
        speedNow = 0;

        if (mag > 0.08) {
            walking = false; // 조이스틱이 자동 이동보다 우선
            east = jx * mps * dt;
            north = jy * mps * dt;
            speedNow = (float) (mps * mag);
        } else if (walking) {
            double cos = Math.cos(Math.toRadians(lat));
            double dN = (tLat - lat) * M_PER_DEG;
            double dE = (tLng - lng) * M_PER_DEG * cos;
            double dist = Math.hypot(dN, dE);
            double stepM = mps * dt;
            if (dist <= stepM || dist < 0.5) {
                lat = tLat;
                lng = tLng;
                walking = false;
                savePos(this);
            } else {
                north = dN / dist * stepM;
                east = dE / dist * stepM;
                speedNow = (float) mps;
            }
        }
        if (east != 0 || north != 0) {
            lat += north / M_PER_DEG;
            lng += east / (M_PER_DEG * Math.cos(Math.toRadians(lat)));
            bearing = (float) ((Math.toDegrees(Math.atan2(east, north)) + 360) % 360);
        }
    }

    private void push() {
        long now = System.currentTimeMillis();
        long nanos = SystemClock.elapsedRealtimeNanos();
        float acc = 3f + rnd.nextFloat() * 2f; // 정확도가 늘 똑같으면 부자연스러워 약간 흔듦
        for (String p : providers) {
            Location l = new Location(p);
            l.setLatitude(lat);
            l.setLongitude(lng);
            l.setAltitude(35.0);
            l.setAccuracy(acc);
            l.setSpeed(speedNow);
            l.setBearing(bearing);
            l.setTime(now);
            l.setElapsedRealtimeNanos(nanos);
            if (Build.VERSION.SDK_INT >= 26) {
                l.setVerticalAccuracyMeters(4f);
                l.setSpeedAccuracyMetersPerSecond(0.5f);
                l.setBearingAccuracyDegrees(5f);
            }
            try {
                lm.setTestProviderLocation(p, l);
            } catch (Exception ignored) {}
        }
    }

    // ---------- 조이스틱 오버레이 ----------

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void showJoystick() {
        if (overlay != null) return;
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "앱 화면에서 '다른 앱 위에 표시'를 허용해 주세요", Toast.LENGTH_LONG).show();
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(6), dp(4), dp(6), dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x88000000);
        bg.setCornerRadius(dp(16));
        box.setBackground(bg);

        TextView handle = new TextView(this);
        handle.setText("✥ 끌어서 옮기기");
        handle.setTextColor(0xFFFFFFFF);
        handle.setTextSize(11);
        handle.setPadding(dp(8), dp(4), dp(8), dp(4));
        box.addView(handle);

        speedBtn = new TextView(this);
        speedBtn.setText(Speeds.label(speedIdx));
        speedBtn.setTextColor(0xFFFFFFFF);
        speedBtn.setTextSize(13);
        speedBtn.setPadding(dp(8), dp(4), dp(8), dp(6));
        speedBtn.setOnClickListener(v -> {
            speedIdx = (speedIdx + 1) % Speeds.KMH.length;
            speedBtn.setText(Speeds.label(speedIdx));
            savePos(this);
        });
        box.addView(speedBtn);

        JoystickView joy = new JoystickView(this, dp(150));
        joy.setListener((x, y) -> {
            joyX = x;
            joyY = y;
        });
        box.addView(joy);

        TextView close = new TextView(this);
        close.setText("숨기기");
        close.setTextColor(0xCCFFFFFF);
        close.setTextSize(11);
        close.setPadding(dp(8), dp(6), dp(8), dp(2));
        close.setOnClickListener(v -> hideJoystick());
        box.addView(close);

        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        final WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = dp(16);
        lp.y = dp(320);

        handle.setOnTouchListener(new View.OnTouchListener() {
            float sx, sy;
            int ox, oy;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        sx = e.getRawX();
                        sy = e.getRawY();
                        ox = lp.x;
                        oy = lp.y;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        lp.x = ox + (int) (e.getRawX() - sx);
                        lp.y = oy + (int) (e.getRawY() - sy);
                        if (overlay != null) wm.updateViewLayout(overlay, lp);
                        return true;
                }
                return false;
            }
        });

        try {
            wm.addView(box, lp);
            overlay = box;
            joyShown = true;
        } catch (Exception e) {
            Toast.makeText(this, "조이스틱을 띄우지 못했어요", Toast.LENGTH_SHORT).show();
        }
    }

    private void hideJoystick() {
        if (overlay != null) {
            try { wm.removeView(overlay); } catch (Exception ignored) {}
            overlay = null;
        }
        joyX = 0;
        joyY = 0;
        joyShown = false;
    }

    @Override
    public void onDestroy() {
        boolean was = running;
        running = false;
        walking = false;
        h.removeCallbacks(loop);
        hideJoystick();
        removeProviders();
        if (was) savePos(this);
        super.onDestroy();
    }
}
