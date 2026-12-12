package io.github.lightjunction.androidmcp.core.control;

/** Preserve the entire 720 x 1440 frame even on OEMs that constrain the PiP aspect. */
record PreviewSize(int width, int height) {
    static PreviewSize fit(int width, int height) {
        int side = Math.max(0,Math.min(width,height/2));
        return new PreviewSize(side,side*2);
    }
}
