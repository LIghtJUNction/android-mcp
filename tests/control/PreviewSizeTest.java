package io.github.lightjunction.androidmcp.core.control;

public final class PreviewSizeTest {
    public static void main(String[] args) {
        int count = 0;
        // Includes the zero and odd measurements reported during PiP transitions.
        for (int w : new int[]{0,1,217,289,360,393,720,1080,1440}) {
            for (int h : new int[]{0,1,360,434,540,579,720,786,1440,2291}) {
                PreviewSize view = PreviewSize.fit(w,h);
                if (view.width() < 0 || view.height() != 2*view.width() ||
                        view.width() > w || view.height() > h ||
                        view.width() < w && h - view.height() >= 2) throw new AssertionError(view);
                count++;
            }
        }
        // Portrait, immersive, landscape, reflow with IME, narrow multi-window.
        int[][] layouts = {
            {1092,2142,266,462,1876}, {1240,2555,0,0,2480},
            {2772,1023,0,0,1022}, {1092,612,322,462,462},
            {401,1251,140,264,802}, {0,0,0,0,0}, {1240,0,0,0,0}
        };
        for (int[] m : layouts) {
            int height = PreviewSize.stageHeight(m[0],m[1],m[2],m[3]);
            if (height != m[4] || height != PreviewSize.fit(m[0],height).height())
                throw new AssertionError("stage "+height+" expected "+m[4]);
        }
        System.out.println("PreviewSizeTest OK ("+count+" sizes, "+layouts.length+" layouts)");
    }
}
