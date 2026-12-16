package io.github.lightjunction.androidmcp.core.control;

/** Fit the full source frame inside the viewport, including constrained PiP windows. */
record PreviewSize(int width, int height) {
    static final PreviewSize DEFAULT = new PreviewSize(720,1440);

    PreviewSize inside(int maxWidth,int maxHeight) {
        if (width<=0 || height<=0 || maxWidth<=0 || maxHeight<=0) return new PreviewSize(0,0);
        // Round to the nearest column at the limiting height. Derive the height
        // from that column so a second measure with the same constraints is stable.
        int w = (int)Math.min(maxWidth, ((long)maxHeight*width+(height-1)/2)/height);
        int h = (int)Math.min(maxHeight, ((long)w*height+width/2)/width);
        return new PreviewSize(w,h);
    }

    // A ScrollView measures its content with an unbounded height. Use its actual
    // viewport and the measured controls, including wrapped labels and insets.
    static int stageHeight(int width, int viewport, int controls, int minimum) {
        return DEFAULT.stage(width, viewport, controls, minimum);
    }

    int stage(int width, int viewport, int controls, int minimum) {
        return inside(width, Math.max(minimum,viewport-controls)).height();
    }

    static PreviewSize fit(int width, int height) {
        return DEFAULT.inside(width,height);
    }
}
