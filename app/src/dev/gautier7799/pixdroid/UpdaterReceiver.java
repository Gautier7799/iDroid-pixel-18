// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.util.Log;

/**
 * What the installer says of an update's session (Updater.install): committed, pending a user's
 * answer, or failed with the reason. The app's own, named by Updater's intent, so that no other
 * app's session reaches it.
 */
public final class UpdaterReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, Integer.MIN_VALUE);
        String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        switch (status) {
            case PackageInstaller.STATUS_PENDING_USER_ACTION: {
                // The installer's own confirmation: shown over this app, its answer returned to
                // the session. A session of this package keeps its data, its key checked.
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    c.startActivity(confirm);
                }
                Log.i("Pixdroid", "updater: the installer asks the user");
                break;
            }
            case PackageInstaller.STATUS_SUCCESS:
                Log.i("Pixdroid", "updater: installed");
                break;
            default:
                Log.w("Pixdroid", "updater: not installed (" + status + "): " + message);
                break;
        }
    }
}
