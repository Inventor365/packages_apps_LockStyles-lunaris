/*
 * SPDX-FileCopyrightText: 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */
package org.lunaris.lockstyles.spatial;

import android.app.WallpaperManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.ParcelFileDescriptor;

import org.tensorflow.lite.Interpreter;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.DataInputStream;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.util.Arrays;

final class SpatialSceneGenerator {
    static final int DEPTH_SIZE = 256;
    private static final String DEPTH_MODEL = "depth_anything_v2_small.tflite";
    private static final int DEPTH_INPUT_WIDTH = 686;
    private static final int DEPTH_INPUT_HEIGHT = 518;
    private static final String FILL_MODEL = "lama_dilated.tflite";
    private static final int FILL_SIZE = 512;
    private static final int HOLE_MARGIN = 4;
    private static final int OCCLUDER_REACH = 64;
    private static final float[] MEAN = {0.485f, 0.456f, 0.406f};
    private static final float[] STD = {0.229f, 0.224f, 0.225f};

    static void shift(File source, File output, float x, float y) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(source), 65536));
                DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(output), 65536))) {
            int[] header = new int[6];
            for (int i = 0; i < header.length; i++) header[i] = in.readInt();
            if (header[0] != 0x53505731 || header[1] != 1 || header[4] < 2 || header[5] < 2
                    || header[4] > 512 || header[5] > 512) throw new IOException("Invalid cached scene");
            for (int value : header) out.writeInt(value);
            int count = header[4] * header[5];
            byte[] background = new byte[count * 2];
            in.readFully(background);
            out.write(background);
            float[] depth = new float[count];
            for (int i = 0; i < count; i++) depth[i] = in.readUnsignedShort() / 65535f;
            depth = SpatialDepthMath.translate(depth, header[4], header[5], x, y);
            for (float value : depth) out.writeShort(Math.round(value * 65535f));
            byte[] block = new byte[65536];
            int size;
            while ((size = in.read(block)) != -1) out.write(block, 0, size);
        }
    }

    static int wallpaperId(WallpaperManager wm) {
        int id = wm.getWallpaperId(WallpaperManager.FLAG_LOCK);
        return id > 0 ? id : wm.getWallpaperId(WallpaperManager.FLAG_SYSTEM);
    }

    static void generate(Context context, File output, String subjectPath, int wallpaperId,
            int width, int height, float density, int offsetX, int offsetY) throws IOException {
        WallpaperManager wm = WallpaperManager.getInstance(context);
        if (wallpaperId(wm) != wallpaperId) throw new IOException("Wallpaper changed");
        float reduction = Math.min(1f, (float) Math.sqrt(2_000_000d / ((long) width * height)));
        int imageWidth = Math.max(1, Math.round(width * reduction));
        int imageHeight = Math.max(1, Math.round(height * reduction));
        Bitmap image = null;
        Bitmap subject = null;
        Bitmap modelSubject = null;
        try {
            Bitmap source = loadWallpaper(wm, imageWidth, imageHeight);
            try {
                image = cover(source, imageWidth, imageHeight, 0f, 0f);
            } finally {
                source.recycle();
            }
            source = decode(subjectPath, imageWidth, imageHeight);
            if (source == null) throw new IOException("Cannot read manual subject");
            try {
                subject = cover(source, imageWidth, imageHeight, 0f, 0f);
            } finally {
                source.recycle();
            }
            modelSubject = shrink(subject, DEPTH_SIZE, DEPTH_SIZE);
            int count = DEPTH_SIZE * DEPTH_SIZE;
            int[] alpha = new int[count];
            modelSubject.getPixels(alpha, 0, DEPTH_SIZE, 0, 0, DEPTH_SIZE, DEPTH_SIZE);
            boolean[] touched = new boolean[count];
            int occupied = 0;
            int solid = 0;
            for (int i = 0; i < count; i++) {
                alpha[i] >>>= 24;
                touched[i] = alpha[i] > 6;
                if (touched[i]) occupied++;
                if (alpha[i] > 127) solid++;
            }
            if (occupied < 16 || occupied > count * 0.95) {
                throw new IOException("Use a transparent, aligned subject cutout");
            }
            boolean[] outsideSubject = new boolean[count];
            int threshold = solid > 0 ? 127 : 6;
            for (int i = 0; i < count; i++) outsideSubject[i] = alpha[i] <= threshold;

            float[] depth = estimate(context, image);
            SpatialDepthMath.normalize(depth);
            float[] foregroundDepth = SpatialDepthMath.subjectDepth(depth, outsideSubject,
                    DEPTH_SIZE, DEPTH_SIZE);
            boolean[] hole = SpatialDepthMath.dilate(touched, DEPTH_SIZE, DEPTH_SIZE, HOLE_MARGIN);
            boolean[] occluders = SpatialDepthMath.occluders(depth, foregroundDepth, hole,
                    DEPTH_SIZE, DEPTH_SIZE, OCCLUDER_REACH);
            hole = SpatialDepthMath.keepMissed(depth, foregroundDepth, outsideSubject, hole,
                    occluders, DEPTH_SIZE, DEPTH_SIZE, HOLE_MARGIN * 2);
            float[] backgroundDepth = SpatialDepthMath.backgroundDepth(depth, hole, occluders,
                    DEPTH_SIZE, DEPTH_SIZE);
            foregroundDepth = SpatialDepthMath.translate(foregroundDepth, DEPTH_SIZE, DEPTH_SIZE,
                    offsetX * density / width, offsetY * density / height);
            if (wallpaperId(wm) != wallpaperId) throw new IOException("Wallpaper changed");
            paintBackground(context, image, hole, occluders);
            if (wallpaperId(wm) != wallpaperId) throw new IOException("Wallpaper changed");
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            if (!image.compress(Bitmap.CompressFormat.PNG, 100, png)) {
                throw new IOException("Cannot encode spatial background");
            }
            try (DataOutputStream out = new DataOutputStream(
                    new BufferedOutputStream(new FileOutputStream(output), 65536))) {
                out.writeInt(0x53505731);
                out.writeInt(1);
                out.writeInt(imageWidth);
                out.writeInt(imageHeight);
                out.writeInt(DEPTH_SIZE);
                out.writeInt(DEPTH_SIZE);
                for (float value : backgroundDepth) out.writeShort(Math.round(value * 65535f));
                for (float value : foregroundDepth) out.writeShort(Math.round(value * 65535f));
                out.writeInt(png.size());
                png.writeTo(out);
            }
        } catch (RuntimeException e) {
            throw new IOException("Spatial preparation failed", e);
        } finally {
            if (modelSubject != null && modelSubject != subject) modelSubject.recycle();
            if (subject != null) subject.recycle();
            if (image != null) image.recycle();
        }
    }

    private static float[] estimate(Context context, Bitmap image) throws IOException {
        int count = DEPTH_INPUT_WIDTH * DEPTH_INPUT_HEIGHT;
        int[] pixels = pixels(image, DEPTH_INPUT_WIDTH, DEPTH_INPUT_HEIGHT);
        ByteBuffer input = floats(count * 3);
        for (int channel = 0; channel < 3; channel++) {
            int shift = 16 - channel * 8;
            for (int color : pixels) {
                input.putFloat((((color >> shift) & 255) / 255f - MEAN[channel]) / STD[channel]);
            }
        }
        ByteBuffer output = floats(count);
        run(context, DEPTH_MODEL, new int[][]{{1, 3, DEPTH_INPUT_HEIGHT, DEPTH_INPUT_WIDTH}},
                output, input);
        float[] result = new float[count];
        output.asFloatBuffer().get(result);
        return SpatialDepthMath.shrink(result, DEPTH_INPUT_WIDTH, DEPTH_INPUT_HEIGHT,
                DEPTH_SIZE, DEPTH_SIZE);
    }

    private static void paintBackground(Context context, Bitmap image, boolean[] hole,
            boolean[] occluders) throws IOException {
        Rect area = fillArea(occluders);
        Rect target = new Rect(area.left * image.getWidth() / DEPTH_SIZE,
                area.top * image.getHeight() / DEPTH_SIZE,
                area.right * image.getWidth() / DEPTH_SIZE,
                area.bottom * image.getHeight() / DEPTH_SIZE);
        Bitmap crop = Bitmap.createBitmap(image, target.left, target.top,
                target.width(), target.height());
        int[] pixels;
        try {
            pixels = pixels(crop, FILL_SIZE, FILL_SIZE);
        } finally {
            if (crop != image) crop.recycle();
        }
        float[] coverage = SpatialDepthMath.feather(hole, DEPTH_SIZE, DEPTH_SIZE);
        float stepX = area.width() / (float) FILL_SIZE;
        float stepY = area.height() / (float) FILL_SIZE;
        ByteBuffer colors = floats(pixels.length * 3);
        ByteBuffer mask = floats(pixels.length);
        for (int i = 0; i < pixels.length; i++) {
            colors.putFloat(((pixels[i] >> 16) & 255) / 255f);
            colors.putFloat(((pixels[i] >> 8) & 255) / 255f);
            colors.putFloat((pixels[i] & 255) / 255f);
            int x = (int) (area.left + (i % FILL_SIZE + 0.5f) * stepX);
            int y = (int) (area.top + (i / FILL_SIZE + 0.5f) * stepY);
            mask.putFloat(occluders[y * DEPTH_SIZE + x] ? 1f : 0f);
        }
        ByteBuffer output = floats(pixels.length * 3);
        run(context, FILL_MODEL, new int[][]{{1, FILL_SIZE, FILL_SIZE, 3},
                {1, FILL_SIZE, FILL_SIZE, 1}}, output, colors, mask);
        for (int i = 0; i < pixels.length; i++) {
            float x = area.left + (i % FILL_SIZE + 0.5f) * stepX - 0.5f;
            float y = area.top + (i / FILL_SIZE + 0.5f) * stepY - 0.5f;
            float alpha = SpatialDepthMath.sample(coverage, DEPTH_SIZE, DEPTH_SIZE, x, y) * 1.5f;
            int red = channel(output.getFloat());
            int green = channel(output.getFloat());
            int blue = channel(output.getFloat());
            pixels[i] = (channel(alpha) << 24) | (red << 16) | (green << 8) | blue;
        }
        Bitmap fill = Bitmap.createBitmap(pixels, FILL_SIZE, FILL_SIZE, Bitmap.Config.ARGB_8888);
        new Canvas(image).drawBitmap(fill, null, target, new Paint(Paint.FILTER_BITMAP_FLAG));
        fill.recycle();
    }

    private static Rect fillArea(boolean[] occluders) {
        int left = DEPTH_SIZE;
        int top = DEPTH_SIZE;
        int right = 0;
        int bottom = 0;
        for (int i = 0; i < occluders.length; i++) {
            if (!occluders[i]) continue;
            int x = i % DEPTH_SIZE;
            int y = i / DEPTH_SIZE;
            left = Math.min(left, x);
            top = Math.min(top, y);
            right = Math.max(right, x + 1);
            bottom = Math.max(bottom, y + 1);
        }
        int marginX = Math.max(16, (right - left) / 3);
        int marginY = Math.max(16, (bottom - top) / 3);
        return new Rect(Math.max(0, left - marginX), Math.max(0, top - marginY),
                Math.min(DEPTH_SIZE, right + marginX), Math.min(DEPTH_SIZE, bottom + marginY));
    }

    private static int channel(float value) {
        return Math.round(Math.max(0f, Math.min(1f, value)) * 255f);
    }

    private static ByteBuffer floats(int count) {
        return ByteBuffer.allocateDirect(count * Float.BYTES).order(ByteOrder.nativeOrder());
    }

    private static int[] pixels(Bitmap source, int w, int h) {
        Bitmap scaled = shrink(source, w, h);
        int[] pixels = new int[w * h];
        scaled.getPixels(pixels, 0, w, 0, 0, w, h);
        if (scaled != source) scaled.recycle();
        return pixels;
    }

    private static Bitmap shrink(Bitmap source, int w, int h) {
        Bitmap current = source;
        while (current.getWidth() != w || current.getHeight() != h) {
            Bitmap next = Bitmap.createScaledBitmap(current, Math.max(w, current.getWidth() / 2),
                    Math.max(h, current.getHeight() / 2), true);
            if (current != source) current.recycle();
            current = next;
        }
        return current;
    }

    private static void run(Context context, String name, int[][] shapes, ByteBuffer output,
            ByteBuffer... inputs) throws IOException {
        File model = org.lunaris.lockstyles.models.DepthModels.INSTANCE.open(context, name);
        for (ByteBuffer input : inputs) input.rewind();
        try (FileInputStream file = new FileInputStream(model)) {
            ByteBuffer mapped = file.getChannel().map(FileChannel.MapMode.READ_ONLY, 0,
                    file.getChannel().size());
            try (Interpreter interpreter = new Interpreter(mapped,
                    new Interpreter.Options().setNumThreads(4))) {
                boolean valid = interpreter.getInputTensorCount() == shapes.length
                        && interpreter.getOutputTensor(0).numBytes() == output.capacity();
                for (int i = 0; valid && i < shapes.length; i++) {
                    valid = Arrays.equals(interpreter.getInputTensor(i).shape(), shapes[i]);
                }
                if (!valid) throw new IOException("Unexpected spatial model tensors");
                interpreter.runForMultipleInputsOutputs(inputs,
                        java.util.Collections.singletonMap(0, output));
            }
        }
        output.rewind();
    }

    private static Bitmap loadWallpaper(WallpaperManager wm, int w, int h) throws IOException {
        for (int flag : new int[]{WallpaperManager.FLAG_LOCK, WallpaperManager.FLAG_SYSTEM}) {
            try (ParcelFileDescriptor descriptor = wm.getWallpaperFile(flag)) {
                if (descriptor == null) continue;
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                BitmapFactory.decodeFileDescriptor(descriptor.getFileDescriptor(), null, options);
                options.inSampleSize = sample(options.outWidth, options.outHeight, w, h);
                options.inJustDecodeBounds = false;
                options.inPreferredConfig = Bitmap.Config.ARGB_8888;
                Bitmap bitmap = BitmapFactory.decodeFileDescriptor(descriptor.getFileDescriptor(),
                        null, options);
                if (bitmap != null) return bitmap;
            }
        }
        throw new IOException("Cannot read a still wallpaper");
    }

    private static Bitmap decode(String path, int w, int h) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, options);
        options.inSampleSize = sample(options.outWidth, options.outHeight, w, h);
        options.inJustDecodeBounds = false;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return BitmapFactory.decodeFile(path, options);
    }

    private static int sample(int sw, int sh, int w, int h) {
        int sample = 1;
        while (sw / (sample * 2) >= w && sh / (sample * 2) >= h) sample *= 2;
        return sample;
    }

    private static Bitmap cover(Bitmap source, int w, int h, float x, float y) {
        Bitmap output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        float scale = Math.max(w / (float) source.getWidth(), h / (float) source.getHeight());
        Matrix matrix = new Matrix();
        matrix.setScale(scale, scale);
        matrix.postTranslate((w - source.getWidth() * scale) * 0.5f + x,
                (h - source.getHeight() * scale) * 0.5f + y);
        new Canvas(output).drawBitmap(source, matrix, new Paint(Paint.FILTER_BITMAP_FLAG));
        return output;
    }
}
