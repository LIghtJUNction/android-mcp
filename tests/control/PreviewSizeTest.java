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
        System.out.println("PreviewSizeTest OK ("+count+" sizes)");
    }
}
