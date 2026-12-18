package com.silk.flymove;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Build;
import android.util.Base64;

import java.security.MessageDigest;

/** 지도 표시용 그림과 앱 서명 키 해시 */
final class Pins {

    private static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    /** 지금 가짜 위치: 흰 테두리 파란 점 */
    static Bitmap dot(Context c) {
        int s = dp(c, 24);
        Bitmap bm = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bm);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0x33000000);
        cv.drawCircle(s / 2f, s / 2f + 1, s / 2f - 1, p);
        p.setColor(0xFFFFFFFF);
        cv.drawCircle(s / 2f, s / 2f, s / 2f - 1, p);
        p.setColor(0xFF1E88E5);
        cv.drawCircle(s / 2f, s / 2f, s / 2f - dp(c, 4), p);
        return bm;
    }

    /** 목표 지점: 빨간 핀 */
    static Bitmap pin(Context c) {
        int w = dp(c, 34), h = dp(c, 46);
        Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bm);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float r = w / 2f - dp(c, 2);
        float cx = w / 2f, cy = r + dp(c, 2);
        Path path = new Path();
        path.addCircle(cx, cy, r, Path.Direction.CW);
        path.moveTo(cx - r * 0.62f, cy + r * 0.78f);
        path.lineTo(cx, h - dp(c, 1));
        path.lineTo(cx + r * 0.62f, cy + r * 0.78f);
        path.close();
        p.setColor(0xFFE53935);
        cv.drawPath(path, p);
        p.setColor(0xFFFFFFFF);
        cv.drawCircle(cx, cy, r * 0.42f, p);
        return bm;
    }

    /** 카카오 콘솔에 등록할 키 해시 (Base64(SHA-1(서명 인증서))) */
    @SuppressWarnings("deprecation")
    static String keyHash(Context c) {
        try {
            PackageManager pm = c.getPackageManager();
            Signature[] sigs;
            if (Build.VERSION.SDK_INT >= 28) {
                PackageInfo pi = pm.getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
                sigs = pi.signingInfo.getApkContentsSigners();
            } else {
                PackageInfo pi = pm.getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNATURES);
                sigs = pi.signatures;
            }
            MessageDigest md = MessageDigest.getInstance("SHA");
            md.update(sigs[0].toByteArray());
            return Base64.encodeToString(md.digest(), Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        }
    }

    private Pins() {}
}
