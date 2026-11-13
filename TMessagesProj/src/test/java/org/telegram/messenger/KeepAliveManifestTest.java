package org.telegram.messenger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;

import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Guards the manifest entries the Keep-Alive foreground service needs on Android 14+
 * and the broadcasts that restart it without opening the app.
 */
public class KeepAliveManifestTest {

    private static final String ANDROID = "http://schemas.android.com/apk/res/android";

    private static Document manifest() throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(new File("src/main/AndroidManifest.xml"));
    }

    private static Element child(Document doc, String tag, String name) {
        NodeList list = doc.getElementsByTagName(tag);
        for (int i = 0; i < list.getLength(); i++) {
            Element e = (Element) list.item(i);
            if (name.equals(e.getAttributeNS(ANDROID, "name"))) {
                return e;
            }
        }
        return null;
    }

    @Test
    public void notificationsServiceIsSpecialUseForegroundService() throws Exception {
        Document doc = manifest();
        Element service = child(doc, "service", ".NotificationsService");
        assertNotNull(service);
        assertEquals("specialUse", service.getAttributeNS(ANDROID, "foregroundServiceType"));
        NodeList props = service.getElementsByTagName("property");
        assertEquals(1, props.getLength());
        assertEquals("android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE", ((Element) props.item(0)).getAttributeNS(ANDROID, "name"));
        assertNotNull(child(doc, "uses-permission", "android.permission.FOREGROUND_SERVICE_SPECIAL_USE"));
    }

    @Test
    public void appStartReceiverListensForBootAndUpdate() throws Exception {
        Document doc = manifest();
        Element receiver = child(doc, "receiver", ".AppStartReceiver");
        assertNotNull(receiver);
        NodeList actions = receiver.getElementsByTagName("action");
        boolean boot = false, update = false;
        for (int i = 0; i < actions.getLength(); i++) {
            String a = ((Element) actions.item(i)).getAttributeNS(ANDROID, "name");
            boot |= "android.intent.action.BOOT_COMPLETED".equals(a);
            update |= "android.intent.action.MY_PACKAGE_REPLACED".equals(a);
        }
        assertTrue(boot);
        assertTrue(update);
        assertNotNull(child(doc, "uses-permission", "android.permission.RECEIVE_BOOT_COMPLETED"));
    }
}
