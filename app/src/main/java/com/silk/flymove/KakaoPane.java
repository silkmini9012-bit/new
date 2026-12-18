package com.silk.flymove;

import android.app.Activity;
import android.graphics.PointF;
import android.view.View;

import com.kakao.vectormap.KakaoMap;
import com.kakao.vectormap.KakaoMapReadyCallback;
import com.kakao.vectormap.LatLng;
import com.kakao.vectormap.MapLifeCycleCallback;
import com.kakao.vectormap.MapView;
import com.kakao.vectormap.Poi;
import com.kakao.vectormap.camera.CameraAnimation;
import com.kakao.vectormap.camera.CameraPosition;
import com.kakao.vectormap.camera.CameraUpdateFactory;
import com.kakao.vectormap.label.Label;
import com.kakao.vectormap.label.LabelLayer;
import com.kakao.vectormap.label.LabelOptions;
import com.kakao.vectormap.label.LabelStyle;
import com.kakao.vectormap.label.LabelStyles;

/** 카카오맵 SDK 지도 */
class KakaoPane implements MapPane {

    private final Activity act;
    private final MapView mapView;
    private KakaoMap kmap;
    private TapListener tap;
    private final ErrorListener err;
    private Label curLabel, tgtLabel;
    private LabelStyles curStyle, tgtStyle;

    // 지도가 준비되기 전에 들어온 요청을 기억
    private double cLat, cLng, tLat, tLng, mLat, mLng;
    private boolean hasTarget, pendingMove;
    private int mZoom = 17;

    KakaoPane(Activity a, double lat, double lng, ErrorListener onError) {
        act = a;
        err = onError;
        cLat = mLat = lat;
        cLng = mLng = lng;
        mapView = new MapView(a);
        mapView.start(new MapLifeCycleCallback() {
            @Override
            public void onMapDestroy() {}

            @Override
            public void onMapError(Exception e) {
                String why = describe(e);
                act.runOnUiThread(() -> err.onMapFailed(why));
            }
        }, new KakaoMapReadyCallback() {
            @Override
            public void onMapReady(KakaoMap map) {
                kmap = map;
                ready();
            }

            @Override
            public LatLng getPosition() {
                return LatLng.from(mLat, mLng);
            }

            @Override
            public int getZoomLevel() {
                return 17;
            }
        });
    }

    /** 오류 내용 + (있으면) 오류 코드 */
    static String describe(Exception e) {
        if (e == null) return "알 수 없는 오류";
        StringBuilder sb = new StringBuilder(e.getClass().getSimpleName());
        try {
            Object code = e.getClass().getMethod("getErrorCode").invoke(e);
            sb.append(" (코드 ").append(code).append(")");
        } catch (Exception ignored) {}
        if (e.getMessage() != null) sb.append(": ").append(e.getMessage());
        return sb.toString();
    }

    private void ready() {
        curStyle = LabelStyles.from(LabelStyle.from(Pins.dot(act)).setAnchorPoint(0.5f, 0.5f));
        tgtStyle = LabelStyles.from(LabelStyle.from(Pins.pin(act)).setAnchorPoint(0.5f, 1.0f));
        LabelLayer layer = kmap.getLabelManager().getLayer();
        curLabel = layer.addLabel(LabelOptions.from(LatLng.from(cLat, cLng)).setStyles(curStyle));
        if (hasTarget) placeTarget();
        kmap.setOnMapClickListener(new KakaoMap.OnMapClickListener() {
            @Override
            public void onMapClicked(KakaoMap m, LatLng pos, PointF screen, Poi poi) {
                if (tap != null) tap.onTap(pos.getLatitude(), pos.getLongitude());
            }
        });
        if (pendingMove) {
            pendingMove = false;
            moveTo(mLat, mLng, mZoom, false);
        }
    }

    private void placeTarget() {
        LatLng p = LatLng.from(tLat, tLng);
        if (tgtLabel == null) {
            tgtLabel = kmap.getLabelManager().getLayer().addLabel(LabelOptions.from(p).setStyles(tgtStyle));
        } else {
            tgtLabel.moveTo(p);
        }
    }

    @Override
    public View view() {
        return mapView;
    }

    @Override
    public void setTapListener(TapListener l) {
        tap = l;
    }

    @Override
    public void moveTo(double lat, double lng, int zoom, boolean animate) {
        mLat = lat;
        mLng = lng;
        if (zoom > 0) mZoom = zoom;
        if (kmap == null) {
            pendingMove = true;
            return;
        }
        if (animate) {
            kmap.moveCamera(CameraUpdateFactory.newCenterPosition(LatLng.from(lat, lng), mZoom),
                    CameraAnimation.from(400));
        } else {
            kmap.moveCamera(CameraUpdateFactory.newCenterPosition(LatLng.from(lat, lng), mZoom));
        }
    }

    @Override
    public double[] center() {
        if (kmap == null) return new double[]{mLat, mLng};
        CameraPosition cp = kmap.getCameraPosition();
        if (cp == null) return new double[]{mLat, mLng};
        LatLng p = cp.getPosition();
        mZoom = cp.getZoomLevel();
        return new double[]{p.getLatitude(), p.getLongitude()};
    }

    @Override
    public void setCurrent(double lat, double lng) {
        if (lat == cLat && lng == cLng && curLabel != null) return;
        cLat = lat;
        cLng = lng;
        if (curLabel != null) curLabel.moveTo(LatLng.from(lat, lng));
    }

    @Override
    public void setTarget(double lat, double lng) {
        tLat = lat;
        tLng = lng;
        hasTarget = true;
        if (kmap != null) placeTarget();
    }

    @Override
    public void onResume() {
        mapView.resume();
    }

    @Override
    public void onPause() {
        mapView.pause();
    }

    @Override
    public void onDestroy() {
        try {
            mapView.finish();
        } catch (Exception ignored) {}
    }
}
