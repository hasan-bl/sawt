package com.sawt.voice;

import android.content.Context;
import android.content.pm.PackageManager;

/** Whether this build of the app is allowed to reach the network at all. */
public final class Net {
    private Net() { }

    public static boolean allowed(Context c) {
        try {
            return c.getPackageManager().checkPermission("android.permission.INTERNET", c.getPackageName())
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }
}
