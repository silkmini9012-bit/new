package com.silk.flymove;

import android.view.View;

/** 지도 화면 공통 동작 (카카오맵 / OpenStreetMap) */
interface MapPane {

    interface TapListener {
        void onTap(double lat, double lng);
    }

    interface ErrorListener {
        void onMapFailed(String why);
    }

    View view();

    void setTapListener(TapListener l);

    void moveTo(double lat, double lng, int zoom, boolean animate);

    /** {위도, 경도} */
    double[] center();

    void setCurrent(double lat, double lng);

    void setTarget(double lat, double lng);

    void onResume();

    void onPause();

    void onDestroy();
}
