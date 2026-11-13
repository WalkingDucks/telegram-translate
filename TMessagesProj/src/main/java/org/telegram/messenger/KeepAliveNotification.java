package org.telegram.messenger;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.core.app.NotificationCompat;

/**
 * Ongoing notification that keeps {@link NotificationsService} in the foreground.
 *
 * Android 8+ stops plain background services shortly after the app leaves the screen, so
 * the Keep-Alive connection only survives as a foreground service. The notification is
 * silent and minimal, on its own channel that the user can hide in Android settings.
 */
public final class KeepAliveNotification {

    public static final String CHANNEL_ID = "keep_alive_service";
    public static final int NOTIFICATION_ID = 0x4b41; // "KA"

    private KeepAliveNotification() {
    }

    public static Notification build(Context context) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                        context.getString(R.string.KeepAliveChannelName), NotificationManager.IMPORTANCE_MIN);
                channel.setSound(null, null);
                channel.enableVibration(false);
                channel.enableLights(false);
                channel.setShowBadge(false);
                manager.createNotificationChannel(channel);
            }
        }
        PendingIntent contentIntent = null;
        Intent launch = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
        if (launch != null) {
            contentIntent = PendingIntent.getActivity(context, 0, launch,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        }
        return new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.notification)
                .setContentTitle(context.getString(R.string.KeepAliveNotificationText))
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .setSilent(true)
                .setShowWhen(false)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .build();
    }
}
