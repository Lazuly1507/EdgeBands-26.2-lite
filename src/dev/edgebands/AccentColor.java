package dev.edgebands;

import java.awt.Color;

final class AccentColor {
    private AccentColor() {}

    static int pick(int[] pixels) {
        return pick(pixels, .45);
    }

    static int pickAnimated(int[] pixels) {
        return pick(pixels, .70);
    }

    private static int pick(int[] pixels, double maxAccentCoverage) {
        long[] brightness = new long[256];
        long total = 0;
        for (int pixel : pixels) {
            int alpha = pixel >>> 24;
            brightness[luminance(pixel)] += alpha;
            total += alpha;
        }
        if (total == 0) return -1;

        // Find recurring accent hues across the whole texture first.
        long[] coverage = new long[13];
        double[] saturation = new double[13];
        double[] light = new double[13];
        int reference = 255;
        long upper = brightness[reference];
        while (reference > 0 && upper * 4 < total) upper += brightness[--reference];
        float[] hsb = new float[3];
        for (int pixel : pixels) {
            int alpha = pixel >>> 24;
            if (alpha == 0) continue;
            int hue = hue(pixel, hsb);
            coverage[hue] += alpha;
            saturation[hue] += hsb[1] * alpha;
            light[hue] += luminance(pixel) * alpha;
        }
        int accent = -1;
        double best = 0;
        for (int hue = 0; hue < 12; hue++) {
            double fraction = coverage[hue] / (double) total;
            if (fraction < 0.05 || fraction > maxAccentCoverage) continue;
            if (light[hue] / coverage[hue] < Math.max(8, reference * 0.65)) continue;
            double score = saturation[hue] / coverage[hue] * (1 - fraction);
            if (score > best) {
                best = score;
                accent = hue;
            }
        }
        if (accent >= 0) {
            java.util.Arrays.fill(brightness, 0);
            total = coverage[accent];
            for (int pixel : pixels) {
                if (hue(pixel, hsb) == accent) brightness[luminance(pixel)] += pixel >>> 24;
            }
        }

        int cutoff = 255;
        long bright = brightness[cutoff];
        while (cutoff > 0 && bright * 4 < total) bright += brightness[--cutoff];

        long[] weight = new long[13], red = new long[13], green = new long[13], blue = new long[13];
        for (int pixel : pixels) {
            int alpha = pixel >>> 24;
            if (alpha == 0 || luminance(pixel) < cutoff) continue;
            int r = pixel >> 16 & 255, g = pixel >> 8 & 255, b = pixel & 255;
            int hue = hue(pixel, hsb);
            if (accent >= 0 && hue != accent) continue;
            weight[hue] += alpha;
            red[hue] += r * alpha;
            green[hue] += g * alpha;
            blue[hue] += b * alpha;
        }
        int picked = 0;
        for (int i = 1; i < weight.length; i++) if (weight[i] > weight[picked]) picked = i;
        long count = weight[picked];
        return (int) (red[picked] / count) << 16 | (int) (green[picked] / count) << 8 | (int) (blue[picked] / count);
    }

    private static int hue(int pixel, float[] hsb) {
        Color.RGBtoHSB(pixel >> 16 & 255, pixel >> 8 & 255, pixel & 255, hsb);
        return hsb[1] < 0.15f ? 12 : Math.round(hsb[0] * 12) % 12;
    }

    private static int luminance(int pixel) {
        return ((pixel >> 16 & 255) * 54 + (pixel >> 8 & 255) * 183 + (pixel & 255) * 19) >> 8;
    }
}
