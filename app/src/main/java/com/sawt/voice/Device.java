package com.sawt.voice;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;
import android.speech.SpeechRecognizer;

/** What the phone can do, measured rather than asked. */
public final class Device {
    public final long ramMb;
    public final int cores;
    public final int sdk;
    public final boolean onDeviceAsr;

    private Device(long ramMb, int cores, int sdk, boolean onDeviceAsr) {
        this.ramMb = ramMb; this.cores = cores; this.sdk = sdk; this.onDeviceAsr = onDeviceAsr;
    }

    public static Device read(Context c) {
        ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        long ram = mi.totalMem / (1024L * 1024L);
        int cores = Runtime.getRuntime().availableProcessors();
        boolean onDevice = false;
        try { if (Build.VERSION.SDK_INT >= 33) onDevice = SpeechRecognizer.isOnDeviceRecognitionAvailable(c); }
        catch (Throwable ignored) { }
        return new Device(ram, cores, Build.VERSION.SDK_INT, onDevice);
    }

    /** Arabic, spoken, and short enough to listen to. */
    public String describe() {
        StringBuilder sb = new StringBuilder();
        sb.append("اندرويد ").append(sdk);
        sb.append("، ذاكرة ").append(ramMb / 1024).append(" غيغابايت");
        sb.append("، ").append(cores).append(" نواة");
        sb.append(". ");
        sb.append(onDeviceAsr ? "التمييز على الجهاز متاح." : "ما في حزمة عربية على الجهاز، رح أستخدم فوسك.");
        return sb.toString();
    }

    public String pickBackend(Prefs p) {
        String chosen = p.backend();
        if (!chosen.equals("auto")) return chosen;
        if (onDeviceAsr && ramMb >= 2048) return "android";
        return "vosk";
    }
}
