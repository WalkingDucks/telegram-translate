package org.telegram.messenger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.SharedPreferences;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

public class KeepAliveSettingsTest {

    @Test
    public void keysMatchTheNotificationSettingsPreferences() {
        assertEquals("pushService", KeepAliveSettings.KEY_KEEP_ALIVE_SERVICE);
        assertEquals("pushConnection", KeepAliveSettings.KEY_BACKGROUND_CONNECTION);
    }

    @Test
    public void freshInstallHasBothOptionsOn() {
        FakePreferences prefs = new FakePreferences();
        assertTrue(KeepAliveSettings.isKeepAliveServiceEnabled(prefs));
        assertTrue(KeepAliveSettings.isBackgroundConnectionEnabled(prefs));
    }

    @Test
    public void userChoiceOffIsKept() {
        FakePreferences prefs = new FakePreferences();
        prefs.values.put("pushService", false);
        prefs.values.put("pushConnection", false);
        assertFalse(KeepAliveSettings.isKeepAliveServiceEnabled(prefs));
        assertFalse(KeepAliveSettings.isBackgroundConnectionEnabled(prefs));
    }

    @Test
    public void optionsAreIndependent() {
        FakePreferences prefs = new FakePreferences();
        prefs.values.put("pushService", false);
        assertFalse(KeepAliveSettings.isKeepAliveServiceEnabled(prefs));
        assertTrue(KeepAliveSettings.isBackgroundConnectionEnabled(prefs));

        prefs = new FakePreferences();
        prefs.values.put("pushConnection", false);
        assertTrue(KeepAliveSettings.isKeepAliveServiceEnabled(prefs));
        assertFalse(KeepAliveSettings.isBackgroundConnectionEnabled(prefs));
    }

    @Test
    public void restartsAfterPhoneRestartAndAppUpdateOnly() {
        assertTrue(KeepAliveSettings.isRestartAction("android.intent.action.BOOT_COMPLETED"));
        assertTrue(KeepAliveSettings.isRestartAction("android.intent.action.MY_PACKAGE_REPLACED"));
        assertFalse(KeepAliveSettings.isRestartAction("org.telegram.start"));
        assertFalse(KeepAliveSettings.isRestartAction("android.intent.action.PACKAGE_REPLACED"));
        assertFalse(KeepAliveSettings.isRestartAction(null));
    }

    private static final class FakePreferences implements SharedPreferences {
        final Map<String, Object> values = new HashMap<>();

        @Override
        public boolean getBoolean(String key, boolean defValue) {
            Object v = values.get(key);
            return v == null ? defValue : (Boolean) v;
        }

        @Override
        public boolean contains(String key) {
            return values.containsKey(key);
        }

        @Override
        public Map<String, ?> getAll() {
            return values;
        }

        @Override
        public String getString(String key, String defValue) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Set<String> getStringSet(String key, Set<String> defValues) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int getInt(String key, int defValue) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long getLong(String key, long defValue) {
            throw new UnsupportedOperationException();
        }

        @Override
        public float getFloat(String key, float defValue) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Editor edit() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {
        }

        @Override
        public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {
        }
    }
}
