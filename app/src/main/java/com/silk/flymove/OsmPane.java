package com.silk.flymove;

import android.app.Activity;
import android.graphics.drawable.BitmapDrawable;
import android.view.View;

import org.osmdroid.events.MapEventsReceiver;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.CustomZoomButtonsController;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.CopyrightOverlay;
import org.osmdroid.views.overlay.MapEventsOverlay;
import org.osmdroid.views.overlay.Marker;

/** 카카오맵을 못 쓸 때 쓰는 OpenStreetMap 지도 */
class OsmPane implements MapPane {

    private final MapView map;
    private final Marker current, target;
    private TapListener tap;

    OsmPane(Activity a, double lat, double lng) {
        map = new MapView(a);
        map.setTileSource(TileSourceFactory.MAPNIK);
        map.setTilesScaledToDpi(true);
        map.setMultiTouchControls(true);
        map.getZoomController().setVisibility(CustomZoomButtonsController.Visibility.SHOW_AND_FADEOUT);
        map.getOverlays().add(new CopyrightOverlay(a));
        map.getController().setZoom(17.0);
        GeoPoint start = new GeoPoint(lat, lng);
        map.getController().setCenter(start);

        current = new Marker(map);
        current.setIcon(new BitmapDrawable(a.getResources(), Pins.dot(a)));
        current.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);
        current.setInfoWindow(null);
        current.setPosition(start);

        target = new Marker(map);
        target.setIcon(new BitmapDrawable(a.getResources(), Pins.pin(a)));
        target.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
        target.setInfoWindow(null);

        map.getOverlays().add(new MapEventsOverlay(new MapEventsReceiver() {
            @Override
            public boolean singleTapConfirmedHelper(GeoPoint p) {
                if (tap != null) tap.onTap(p.getLatitude(), p.getLongitude());
                return true;
            }

            @Override
            public boolean longPressHelper(GeoPoint p) {
                return singleTapConfirmedHelper(p);
            }
        }));
        map.getOverlays().add(current);
    }

    @Override
    public View view() {
        return map;
    }

    @Override
    public void setTapListener(TapListener l) {
        tap = l;
    }

    @Override
    public void moveTo(double lat, double lng, int zoom, boolean animate) {
        GeoPoint g = new GeoPoint(lat, lng);
        if (zoom > 0) map.getController().setZoom((double) zoom);
        if (animate) map.getController().animateTo(g);
        else map.getController().setCenter(g);
    }

    @Override
    public double[] center() {
        return new double[]{map.getMapCenter().getLatitude(), map.getMapCenter().getLongitude()};
    }

    @Override
    public void setCurrent(double lat, double lng) {
        current.setPosition(new GeoPoint(lat, lng));
        map.invalidate();
    }

    @Override
    public void setTarget(double lat, double lng) {
        target.setPosition(new GeoPoint(lat, lng));
        if (!map.getOverlays().contains(target)) map.getOverlays().add(target);
        map.invalidate();
    }

    @Override
    public void onResume() {
        map.onResume();
    }

    @Override
    public void onPause() {
        map.onPause();
    }

    @Override
    public void onDestroy() {
        map.onDetach();
    }
}
