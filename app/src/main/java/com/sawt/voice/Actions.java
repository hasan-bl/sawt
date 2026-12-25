package com.sawt.voice;

import android.content.Context;
import android.content.Intent;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.Uri;
import android.provider.Settings;

/** Everything that touches the phone rather than the accessibility tree. */
public final class Actions {

    private final Context c;
    private final AudioManager audio;
    private boolean torchOn;

    Actions(Context c) {
        this.c = c.getApplicationContext();
        this.audio = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
    }

    boolean openApp(String pkgOrAction) {
        try {
            if (pkgOrAction.startsWith("android.settings.")) {
                Intent i = new Intent(pkgOrAction);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
                return true;
            }
            Intent i = c.getPackageManager().getLaunchIntentForPackage(pkgOrAction);
            if (i == null) return false;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            c.startActivity(i);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    void openOverlaySettings() {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + c.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Throwable ignored) { }
    }

    String volumeUp() {
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI);
        return "الصوت " + percent();
    }

    String volumeDown() {
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
        return "الصوت " + percent();
    }

    String mute() {
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, AudioManager.FLAG_SHOW_UI);
        return "الصوت مكتوم";
    }

    private String percent() {
        int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int cur = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        return (max <= 0) ? "" : String.valueOf(cur * 100 / max) + " بالمية";
    }

    /** Torch through the camera service; needs the CAMERA permission, granted once from the app screen. */
    String torch(boolean on) {
        try {
            CameraManager cm = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
            String id = null;
            for (String candidate : cm.getCameraIdList()) {
                Boolean flash = cm.getCameraCharacteristics(candidate).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (flash != null && flash) { id = candidate; break; }
            }
            if (id == null) return "ما في فلاش بهالجهاز";
            cm.setTorchMode(id, on);
            torchOn = on;
            return on ? "الفلاش شغّل" : "الفلاش طفي";
        } catch (Throwable t) {
            return "تعذّر الفلاش، لازم إذن الكاميرا";
        }
    }

    boolean torchOn() { return torchOn; }
}
