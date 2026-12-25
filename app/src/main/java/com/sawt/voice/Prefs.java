package com.sawt.voice;

import android.content.Context;
import android.content.SharedPreferences;

public final class Prefs {
    private final SharedPreferences sp;
    Prefs(Context c) { sp = c.getSharedPreferences("sawt", Context.MODE_PRIVATE); }

    String backend() { return sp.getString("backend", "auto"); }

    boolean onDeviceBroken() { return sp.getBoolean("onDeviceBroken", false); }
    void onDeviceBroken(boolean v) { sp.edit().putBoolean("onDeviceBroken", v).apply(); }

    boolean networkAllowed() { return sp.getBoolean("networkAllowed", false); }
    void networkAllowed(boolean v) { sp.edit().putBoolean("networkAllowed", v).apply(); }
    void backend(String v) { sp.edit().putString("backend", v).apply(); }

    boolean grammarMode() { return sp.getBoolean("grammar", false); }
    void grammarMode(boolean v) { sp.edit().putBoolean("grammar", v).apply(); }

    boolean whisperEnabled() { return sp.getBoolean("whisper", false); }
    void whisperEnabled(boolean v) { sp.edit().putBoolean("whisper", v).apply(); }

    String whisperModel() { return sp.getString("whisperModel", ""); }
    void whisperModel(String v) { sp.edit().putString("whisperModel", v).apply(); }

    /** When true, a send goes out without the spoken read-back. Off by default. */
    boolean sendWithoutConfirm() { return sp.getBoolean("sendNoConfirm", false); }
    void sendWithoutConfirm(boolean v) { sp.edit().putBoolean("sendNoConfirm", v).apply(); }

    boolean confirmEverySend() { return sp.getBoolean("confirmSend", true); }
    void confirmEverySend(boolean v) { sp.edit().putBoolean("confirmSend", v).apply(); }
}
