package com.silk.flymove;

/** 이동 속도 프리셋 */
final class Speeds {
    static final double[] KMH = {5, 10, 20, 60};
    static final String[] NAMES = {"🚶 걷기", "🏃 달리기", "🚲 자전거", "🚗 자동차"};

    static String label(int i) {
        return NAMES[i] + " " + (int) KMH[i] + "km/h";
    }

    private Speeds() {}
}
