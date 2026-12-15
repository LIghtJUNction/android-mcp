package io.github.lightjunction.androidmcp.core.control;

/** Preserve the entire 720 x 1440 frame even on OEMs that constrain the PiP aspect. */
record PreviewSize(int width, int height) {
    // A ScrollView measures its content with an unbounded height. Use its actual
    // viewport and the measured controls, including wrapped labels and insets.
    static int stageHeight(int width, int viewport, int controls, int minimum) {
        int available = Math.max(minimum, viewport - controls);
        return fit(width, available).height();
    }

    static PreviewSize fit(int width, int height) {
        int side = Math.max(0,Math.min(width,height/2));
        return new PreviewSize(side,side*2);
    }
}
