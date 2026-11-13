package org.telegram.messenger;

import android.content.SharedPreferences;

/**
 * Settings > Notifications and Sounds > "Keep-Alive Service" and "Background connection".
 *
 * This fork uses its own api_id, so Telegram servers cannot reach it through FCM push.
 * Both options are therefore on unless the user has turned them off. The upstream code
 * fell back to the server's app config (keep_alive_service / background_connection),
 * which is off for most users.
 */
public final class KeepAliveSettings {

    public static final String KEY_KEEP_ALIVE_SERVICE = "pushService";
    public static final String KEY_BACKGROUND_CONNECTION = "pushConnection";
    public static final boolean DEFAULT_ENABLED = true;

    private KeepAliveSettings() {
    }

    public static boolean isKeepAliveServiceEnabled(SharedPreferences notificationsPreferences) {
        return notificationsPreferences.getBoolean(KEY_KEEP_ALIVE_SERVICE, DEFAULT_ENABLED);
    }

    public static boolean isBackgroundConnectionEnabled(SharedPreferences notificationsPreferences) {
        return notificationsPreferences.getBoolean(KEY_BACKGROUND_CONNECTION, DEFAULT_ENABLED);
    }
}
