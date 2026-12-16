// SPDX-License-Identifier: MIT
package io.github.lightjunction.androidmcp.plugin.android.display;

/** One portrait pixel grid per virtual display. Keep a stable 360 dp content width. */
record DisplayLayout(int width, int height, int densityDpi) {
    static DisplayLayout portrait(int widthPx, int heightPx, boolean concurrent) {
        int shortEdge = Math.min(widthPx, heightPx);
        if (shortEdge <= 0) return new DisplayLayout(720, 1440, 320);
        int cap = concurrent ? 720 : 960;
        int width = Math.max(720, Math.min(cap, shortEdge) & ~7);
        double ratio = (double) Math.max(widthPx, heightPx) / shortEdge;
        // Bound memory on ultra-tall screens and keep landscape hosts in portrait mode.
        ratio = Math.min(2.30, Math.max(16.0 / 9, ratio));
        int height = (int) Math.round(width * ratio * 0.5) * 2;
        return new DisplayLayout(width, height, (width * 160 + 180) / 360);
    }

    boolean contains(int x, int y, int w, int h) {
        return x >= 0 && y >= 0 && w > 0 && h > 0 && x <= width - w && y <= height - h;
    }

    int[] labelSizes() {
        // Retain the two legacy sizes for widgets that ignore display density.
        var sizes = new java.util.LinkedHashSet<Integer>();
        for (int sp : new int[]{11, 12, 14, 18}) sizes.add((sp * densityDpi + 80) / 160);
        sizes.add(22);
        sizes.add(36);
        return sizes.stream().mapToInt(Integer::intValue).toArray();
    }
}
