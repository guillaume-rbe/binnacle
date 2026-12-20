package app.binnacle;

import java.nio.charset.StandardCharsets;

/**
 * One iPhone notification for the dash's banner (owner OK 3 Dec 2026), and the pure parts of
 * Apple's Notification Center Service (ANCS) that PhoneAlerts uses: the one request it may send
 * (get a notification's app, title and message) and the reader for the iPhone's answer.
 * No Bluetooth here, so the tests run on a plain JVM. Never logged or saved: kept in memory only
 * until the banner is gone.
 */
final class PhoneAlert {
    // ANCS categories (Notification Source byte 2)
    static final int CATEGORY_MISSED_CALL = 2;
    static final int CATEGORY_SOCIAL = 4;
    // ANCS events (Notification Source byte 0) and flags (byte 1)
    static final int EVENT_ADDED = 0;
    static final int EVENT_REMOVED = 2;
    static final int FLAG_PRE_EXISTING = 0x04;
    // ANCS attribute ids
    static final int ATTR_APP = 0, ATTR_TITLE = 1, ATTR_MESSAGE = 3;
    static final int TITLE_MAX = 64, MESSAGE_MAX = 160;

    /** The only Control Point command the dash sends: GetNotificationAttributes. Never 2 (act on it). */
    static final int GET_NOTIFICATION_ATTRIBUTES = 0;

    final int uid;
    final String app, sender, message;
    final boolean missedCall;

    PhoneAlert(int uid, String app, String sender, String message, boolean missedCall) {
        this.uid = uid;
        this.app = app == null ? "" : app;
        this.sender = sender == null ? "" : sender;
        this.message = message == null ? "" : message;
        this.missedCall = missedCall;
    }

    /** Messages and missed calls only (owner, 3 Dec): no calendar, news or app noise. */
    static boolean wanted(int category) {
        return category == CATEGORY_SOCIAL || category == CATEGORY_MISSED_CALL;
    }

    /** A Notification Source event the dash shows: a new message or missed call, not one already on the phone. */
    static boolean showable(byte[] v) {
        return v != null && v.length >= 8 && (v[0] & 0xff) == EVENT_ADDED
                && ((v[1] & 0xff) & FLAG_PRE_EXISTING) == 0 && wanted(v[2] & 0xff);
    }

    /** A Notification Source event saying a notification went (read or cleared on the phone). */
    static boolean removed(byte[] v) {
        return v != null && v.length >= 8 && (v[0] & 0xff) == EVENT_REMOVED;
    }

    static int uidOf(byte[] v) {
        return (v[4] & 0xff) | (v[5] & 0xff) << 8 | (v[6] & 0xff) << 16 | (v[7] & 0xff) << 24;
    }

    /**
     * The GetNotificationAttributes request for one notification: app id, title (max TITLE_MAX
     * bytes) and message (max MESSAGE_MAX bytes). Pinned in check_readonly.sh: the first byte is
     * always GET_NOTIFICATION_ATTRIBUTES.
     */
    static byte[] request(int uid) {
        return new byte[] {
            (byte) GET_NOTIFICATION_ATTRIBUTES,
            (byte) uid, (byte) (uid >> 8), (byte) (uid >> 16), (byte) (uid >> 24),
            (byte) ATTR_APP,
            (byte) ATTR_TITLE, (byte) TITLE_MAX, 0,
            (byte) ATTR_MESSAGE, (byte) MESSAGE_MAX, 0,
        };
    }

    /** Bundle id to a short name the driver knows; others show the last part of the id. */
    static String appName(String id) {
        if (id == null || id.isEmpty()) return "";
        switch (id) {
            case "com.apple.MobileSMS": return "Messages";
            case "com.apple.mobilephone": return "Phone";
            case "com.apple.facetime": return "FaceTime";
            case "net.whatsapp.WhatsApp": return "WhatsApp";
            case "com.facebook.Messenger": return "Messenger";
            case "org.whispersystems.signal": return "Signal";
            case "ph.telegra.Telegraph": return "Telegram";
            case "com.tinyspeck.chatlyio": return "Slack";
            case "com.microsoft.skype.teams": return "Teams";
            default:
                String last = id.substring(id.lastIndexOf('.') + 1);
                return last.isEmpty() ? id : Character.toUpperCase(last.charAt(0)) + last.substring(1);
        }
    }

    /**
     * Puts the iPhone's answer (Data Source notifications, which may come in several pieces) back
     * together. feed() returns the alert once all three attributes are in, else null.
     */
    static final class Reader {
        private byte[] buf = new byte[0];
        private int expected = -1;

        void reset() { buf = new byte[0]; }

        /** Only an answer about this notification counts (a late answer to an older request is dropped). */
        void expect(int uid) { expected = uid; buf = new byte[0]; }

        PhoneAlert feed(byte[] part, boolean missedCall) {
            if (part == null || part.length == 0) return null;
            if (buf.length > 2048) buf = new byte[0];     // never grows without bound
            byte[] b = new byte[buf.length + part.length];
            System.arraycopy(buf, 0, b, 0, buf.length);
            System.arraycopy(part, 0, b, buf.length, part.length);
            buf = b;
            if ((buf[0] & 0xff) != GET_NOTIFICATION_ATTRIBUTES) { buf = new byte[0]; return null; }
            if (buf.length < 5) return null;
            int uid = (buf[1] & 0xff) | (buf[2] & 0xff) << 8 | (buf[3] & 0xff) << 16 | (buf[4] & 0xff) << 24;
            if (expected != -1 && uid != expected) { buf = new byte[0]; return null; }
            String app = null, title = null, message = null;
            int i = 5, seen = 0;
            while (seen < 3) {
                if (i + 3 > buf.length) return null;      // wait for the rest
                int id = buf[i] & 0xff, len = (buf[i + 1] & 0xff) | (buf[i + 2] & 0xff) << 8;
                if (i + 3 + len > buf.length) return null;
                String s = new String(buf, i + 3, len, StandardCharsets.UTF_8);
                if (id == ATTR_APP) app = s;
                else if (id == ATTR_TITLE) title = s;
                else if (id == ATTR_MESSAGE) message = s;
                i += 3 + len;
                seen++;
            }
            buf = new byte[0];
            return new PhoneAlert(uid, appName(app), title, message, missedCall);
        }
    }
}
