package com.f12012.android;

import android.content.Context;

/** Version used by the offline launcher's status strip. No update network calls. */
final class ReleaseUpdates {
    static String installed(Context context) {
        try { return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName; }
        catch (Exception ignored) { return "0.5.14-paddock-installer.1"; }
    }
}
