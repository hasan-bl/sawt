package com.sawt.voice;

import android.content.Intent;
import android.service.quicksettings.TileService;

/** Quick settings tile: one tap starts listening. */
public class VoiceTile extends TileService {
    @Override public void onClick() {
        super.onClick();
        Intent i = new Intent(this, VoiceService.class).setAction(VoiceService.ACTION_LISTEN);
        try { startForegroundService(i); } catch (Throwable ignored) { }
    }
}
