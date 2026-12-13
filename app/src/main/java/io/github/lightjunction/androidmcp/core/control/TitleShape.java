package io.github.lightjunction.androidmcp.core.control;

import java.util.ArrayList;
import java.util.List;

/** Compare one user-supplied Han title to a toolbar. No text extraction or action target. */
final class TitleShape {
    enum Result { SIMILAR, NO_MATCH, UNCERTAIN }
    private record Box(int left, int top, int right, int bottom) {
        int width() { return right - left; }
        int height() { return bottom - top; }
    }
    private record Image(int width, int height, boolean[] ink) {
        private boolean at(int x, int y) { return ink[y * width + x]; }

        private Box bounds(int first, int end) {
            int left = width, right = -1, top = height, bottom = -1;
            for (int y = first; y < end; y++) for (int x = 0; x < width; x++) {
                if (!at(x,y)) continue;
                left = Math.min(x,left);
                right = Math.max(x,right);
                top = Math.min(y,top);
                bottom = Math.max(y,bottom);
            }
            return right < left ? null : new Box(left,top,right + 1,bottom + 1);
        }

        private List<Box> lines() {
            var lines = new ArrayList<Box>();
            int start = -1, last = -1;
            for (int y = 0; y < height; y++) {
                int pixels = 0;
                for (int x = 0; x < width; x++) if (at(x,y)) pixels++;
                if (pixels >= 2) {
                    if (start < 0) start = y;
                    last = y;
                }
                if (start >= 0 && (y - last > 4 || y == height - 1)) {
                    if (last - start >= 15) lines.add(bounds(start,last + 1));
                    start = -1;
                }
            }
            return lines;
        }
    }

    static boolean supports(String s) {
        if (s == null || s.length() < 2 || s.length() > 8) return false;
        for (int i = 0; i < s.length(); i++)
            if (s.charAt(i) < 0x4e00 || s.charAt(i) > 0x9fff) return false;
        return true;
    }

    private static int gray(int p) {
        return (77 * (p >> 16 & 255) + 150 * (p >> 8 & 255) + 29 * (p & 255)) >> 8;
    }

    private static Image mask(int[] pixels, int w, int h) {
        if (w < 40 || h < 24 || w > 800 || h > 256 || pixels.length != w*h) return null;
        int[] bins = new int[32];
        int peak = 0;
        for (int p : pixels) {
            if ((p >>> 24) != 255) return null;
            int bin = gray(p) >> 3;
            if (++bins[bin] > bins[peak]) peak = bin;
        }
        if (bins[peak] < pixels.length * .55) return null;
        int base = peak * 8 + 4;
        boolean[] ink = new boolean[pixels.length];
        for (int i = 0; i < pixels.length; i++) {
            int delta = gray(pixels[i]) - base;
            ink[i] = base < 128 ? delta > 85 : delta < -85;
        }
        return new Image(w,h,ink);
    }

    // Compare every character separately. A long common prefix cannot compensate
    // for an incorrect last glyph. Each cell stores area coverage, not a color.
    private static final int GRID = 24;
    private static float[] grid(Image image, Box box, int chars) {
        int cols = GRID * chars;
        float[] coverage = new float[cols * GRID];
        for (int y = box.top; y < box.bottom; y++) {
            float v = ((y - box.top + .5f) / box.height()) * GRID - .5f;
            int row = (int)Math.floor(v);
            for (int x = box.left; x < box.right; x++) {
                if (!image.at(x,y)) continue;
                float u = ((x - box.left + .5f) / box.width()) * cols - .5f;
                int col = (int)Math.floor(u);
                for (int j = row; j <= row + 1; j++) for (int i = col; i <= col + 1; i++)
                    if (i >= 0 && j >= 0 && i < cols && j < GRID)
                        coverage[j * cols + i] += (1 - Math.abs(i - u)) * (1 - Math.abs(j - v));
            }
        }
        return coverage;
    }

    private static boolean similar(float[] actual, float[] expected, int chars) {
        for (int k = 0; k < chars; k++) {
            double aa = 0, ee = 0, ae = 0;
            for (int y = 0; y < GRID; y++) for (int x = 0; x < GRID; x++) {
                int i = (y * chars + k) * GRID + x;
                aa += actual[i] * actual[i];
                ee += expected[i] * expected[i];
                ae += actual[i] * expected[i];
            }
            if (aa == 0 || ee == 0 || ae < .87 * Math.sqrt(aa * ee)) return false;
        }
        return true;
    }

    static Result compare(int[] area, int w, int h, int[] reference, int rw, int rh, int chars) {
        if (chars < 2 || chars > 8) return Result.UNCERTAIN;
        Image frame = mask(area,w,h), sample = mask(reference,rw,rh);
        if (frame == null || sample == null) return Result.UNCERTAIN;
        Box ref = sample.bounds(0,rh);
        List<Box> lines = frame.lines();
        if (ref == null || lines.size() != 1) return Result.UNCERTAIN;
        Box line = lines.get(0);
        if (line.top < 3 || line.bottom > h - 3 || line.height() < 22 || line.height() > 84
                || line.left < 6 || line.right > w - 6
                || Math.abs(line.left + line.right - w) > w / 10) return Result.UNCERTAIN;
        double ratio = (double)line.width() * ref.height() / (line.height() * ref.width());
        if (ratio < .91 || ratio > 1.09) return Result.NO_MATCH;
        return similar(grid(frame,line,chars),grid(sample,ref,chars),chars)
                ? Result.SIMILAR : Result.NO_MATCH;
    }
    private TitleShape() {}
}
