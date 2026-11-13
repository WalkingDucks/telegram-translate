/*
 * This is the source code of Telegram for Android v. 1.3.x.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 *
 * Copyright Nikolai Kudashov, 2013-2018.
 */

package org.telegram.messenger;

import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

public class NotificationsService extends Service {

    @Override
    public void onCreate() {
        super.onCreate();
        startInForeground();
        ApplicationLoader.postInitApplication();
    }

    private void startInForeground() {
        if (Build.VERSION.SDK_INT < 26) {
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(KeepAliveNotification.NOTIFICATION_ID, KeepAliveNotification.build(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(KeepAliveNotification.NOTIFICATION_ID, KeepAliveNotification.build(this));
            }
        } catch (Throwable e) {
            // Android 12+ throws ForegroundServiceStartNotAllowedException when started from the background.
            // Stop instead of running unprotected: a service started with startForegroundService that never
            // reaches the foreground crashes the app after a few seconds.
            FileLog.e(e);
            stopSelf();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    public void onDestroy() {
        super.onDestroy();
        SharedPreferences preferences = MessagesController.getGlobalNotificationsSettings();
        if (KeepAliveSettings.isKeepAliveServiceEnabled(preferences)) {
            Intent intent = new Intent("org.telegram.start");
            intent.setPackage(getPackageName());
            sendBroadcast(intent);
        }
    }
}
