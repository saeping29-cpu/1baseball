package com.example.automotion;

final class PixelComparator {
    private PixelComparator() { }

    // Count a pixel only when at least one RGB channel differs visibly.
    static double changedFraction(int[] before, int[] after) {
        if (before.length != after.length || before.length == 0) return -1;
        int changed = 0;
        for (int i = 0; i < before.length; i++) {
            int a = before[i], b = after[i];
            int red = Math.abs(((a >>> 16) & 255) - ((b >>> 16) & 255));
            int green = Math.abs(((a >>> 8) & 255) - ((b >>> 8) & 255));
            int blue = Math.abs((a & 255) - (b & 255));
            if (Math.max(red, Math.max(green, blue)) > 24) changed++;
        }
        return changed / (double) before.length;
    }
}
