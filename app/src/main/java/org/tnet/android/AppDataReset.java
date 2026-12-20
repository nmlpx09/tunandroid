// SPDX-License-Identifier: GPL-2.0
package org.tnet.android;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;

/** Requests Android's own data reset for the calling app, including process shutdown. */
public final class AppDataReset {
    private AppDataReset() {}

    public static boolean request(Context context) {
        try {
            if (TunnelService.active || TunnelService.stopping)
                context.startService(new Intent(context, TunnelService.class).setAction(TunnelService.DISCONNECT));
            else context.stopService(new Intent(context, TunnelService.class));
        } catch (RuntimeException ignored) {
            // The system reset below also terminates the VPN process and its descriptors.
        }
        try {
            ActivityManager manager = context.getSystemService(ActivityManager.class);
            return manager != null && manager.clearApplicationUserData();
        } catch (RuntimeException e) {
            return false;
        }
    }
}
