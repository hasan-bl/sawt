package com.sawt.voice;

/** Native whisper.cpp bridge. Absent library means the backend simply reports unavailable. */
public final class Whisper {
    private static boolean loaded;

    static {
        try { System.loadLibrary("sawtwhisper"); loaded = true; } catch (Throwable ignored) { }
    }

    public static boolean available() { return loaded; }

    public static String transcribe(String modelPath, float[] pcm) {
        if (!loaded) return null;
        long ctx = init(modelPath);
        if (ctx == 0) return null;
        try { return run(ctx, pcm); } finally { free(ctx); }
    }

    private static native long init(String modelPath);
    private static native String run(long ctx, float[] pcm);
    private static native void free(long ctx);
}
