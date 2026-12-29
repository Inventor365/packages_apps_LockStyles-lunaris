/*
 * SPDX-FileCopyrightText: 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */
package org.lunaris.lockstyles.spatial;

import java.util.Arrays;

final class SpatialDepthMath {
    private static final float OCCLUDER_DEPTH_RATIO = 0.7f;

    static float sample(float[] map, int w, int h, float x, float y) {
        x = Math.max(0f, Math.min(w - 1f, x));
        y = Math.max(0f, Math.min(h - 1f, y));
        int x0 = (int) x;
        int y0 = (int) y;
        int x1 = Math.min(w - 1, x0 + 1);
        int y1 = Math.min(h - 1, y0 + 1);
        float fx = x - x0;
        float fy = y - y0;
        float a = map[y0 * w + x0] * (1f - fx) + map[y0 * w + x1] * fx;
        float b = map[y1 * w + x0] * (1f - fx) + map[y1 * w + x1] * fx;
        return a * (1f - fy) + b * fy;
    }

    static float[] translate(float[] depth, int w, int h, float horizontal, float vertical) {
        float[] result = new float[depth.length];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                result[y * w + x] = sample(depth, w, h,
                        x - horizontal * (w - 1), y - vertical * (h - 1));
            }
        }
        return result;
    }

    static float[] shrink(float[] source, int sw, int sh, int w, int h) {
        float[] result = new float[w * h];
        for (int y = 0; y < h; y++) {
            int top = y * sh / h;
            int bottom = (y + 1) * sh / h;
            for (int x = 0; x < w; x++) {
                int left = x * sw / w;
                int right = (x + 1) * sw / w;
                float total = 0f;
                for (int sy = top; sy < bottom; sy++) {
                    for (int sx = left; sx < right; sx++) total += source[sy * sw + sx];
                }
                result[y * w + x] = total / ((bottom - top) * (right - left));
            }
        }
        return result;
    }

    static void normalize(float[] depth) {
        float[] sorted = depth.clone();
        for (float value : sorted) {
            if (!Float.isFinite(value)) throw new IllegalArgumentException("Non-finite depth");
        }
        Arrays.sort(sorted);
        float low = sorted[sorted.length * 2 / 100];
        float high = sorted[sorted.length * 98 / 100];
        if (high - low < 0.00001f) throw new IllegalArgumentException("No usable depth contrast");
        for (int i = 0; i < depth.length; i++) {
            depth[i] = Math.max(0f, Math.min(1f, (depth[i] - low) / (high - low)));
        }
    }

    static boolean[] dilate(boolean[] mask, int w, int h, int radius) {
        boolean[] result = new boolean[mask.length];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (!mask[y * w + x]) continue;
                int right = Math.min(w - 1, x + radius);
                int bottom = Math.min(h - 1, y + radius);
                for (int ny = Math.max(0, y - radius); ny <= bottom; ny++) {
                    Arrays.fill(result, ny * w + Math.max(0, x - radius), ny * w + right + 1, true);
                }
            }
        }
        return result;
    }

    static float[] subjectDepth(float[] depth, boolean[] outside, int w, int h) {
        boolean[] edge = dilate(outside, w, h, 2);
        float[] result = depth.clone();
        extend(result, covers(edge) ? outside : edge, w, h);
        return result;
    }

    static boolean[] occluders(float[] depth, float[] subject, boolean[] hole, int w, int h,
            int reach) {
        boolean[] result = hole.clone();
        int[] queue = new int[hole.length];
        int tail = 0;
        for (int i = 0; i < hole.length; i++) if (hole[i]) queue[tail++] = i;
        int head = 0;
        for (int step = 0; step < reach && head < tail; step++) {
            for (int end = tail; head < end; head++) {
                int i = queue[head];
                for (int direction = 0; direction < 4; direction++) {
                    int n = neighbor(i, direction, w, h);
                    if (n < 0 || result[n]
                            || depth[n] < subject[n] * OCCLUDER_DEPTH_RATIO) continue;
                    result[n] = true;
                    queue[tail++] = n;
                }
            }
        }
        return covers(result) ? hole : result;
    }

    static boolean[] keepMissed(float[] depth, float[] subject, boolean[] outside, boolean[] hole,
            boolean[] occluders, int w, int h, int margin) {
        boolean[] missed = new boolean[hole.length];
        for (int i = 0; i < hole.length; i++) missed[i] = occluders[i] && !hole[i];
        missed = dilate(missed, w, h, margin);
        boolean[] result = hole.clone();
        for (int i = 0; i < hole.length; i++) {
            if (missed[i] && outside[i] && depth[i] >= subject[i] * OCCLUDER_DEPTH_RATIO) {
                result[i] = false;
            }
        }
        return result;
    }

    static float[] backgroundDepth(float[] depth, boolean[] hole, boolean[] occluders,
            int w, int h) {
        float[] filled = depth.clone();
        extend(filled, occluders, w, h);
        for (int stride = 16; stride > 0; stride /= 2) {
            for (int pass = 0; pass < 4; pass++) {
                for (int i = 0; i < filled.length; i++) {
                    if (!occluders[i]) continue;
                    int x = i % w;
                    int y = i / w;
                    filled[i] = (filled[y * w + Math.max(0, x - stride)]
                            + filled[y * w + Math.min(w - 1, x + stride)]
                            + filled[Math.max(0, y - stride) * w + x]
                            + filled[Math.min(h - 1, y + stride) * w + x]) * 0.25f;
                }
            }
        }
        for (int i = 0; i < filled.length; i++) if (!hole[i]) filled[i] = depth[i];
        return filled;
    }

    static float[] feather(boolean[] hole, int w, int h) {
        float[] result = new float[hole.length];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int count = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    int ny = Math.max(0, Math.min(h - 1, y + dy));
                    for (int dx = -1; dx <= 1; dx++) {
                        if (hole[ny * w + Math.max(0, Math.min(w - 1, x + dx))]) count++;
                    }
                }
                result[y * w + x] = count / 9f;
            }
        }
        return result;
    }

    private static boolean covers(boolean[] mask) {
        for (boolean value : mask) if (!value) return false;
        return true;
    }

    private static void extend(float[] depth, boolean[] hole, int w, int h) {
        int[] queue = new int[hole.length];
        boolean[] visited = new boolean[hole.length];
        int tail = 0;
        for (int i = 0; i < hole.length; i++) {
            if (!hole[i]) {
                visited[i] = true;
                queue[tail++] = i;
            }
        }
        if (tail == 0) throw new IllegalArgumentException("No depth to extend");
        for (int head = 0; head < tail; head++) {
            int i = queue[head];
            for (int direction = 0; direction < 4; direction++) {
                int n = neighbor(i, direction, w, h);
                if (n < 0 || visited[n]) continue;
                visited[n] = true;
                depth[n] = depth[i];
                queue[tail++] = n;
            }
        }
    }

    private static int neighbor(int i, int direction, int w, int h) {
        switch (direction) {
            case 0: return i % w == 0 ? -1 : i - 1;
            case 1: return i % w == w - 1 ? -1 : i + 1;
            case 2: return i < w ? -1 : i - w;
            default: return i >= w * (h - 1) ? -1 : i + w;
        }
    }
}
