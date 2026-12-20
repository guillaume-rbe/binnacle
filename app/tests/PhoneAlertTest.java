package app.binnacle;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/** Plain-Java checks for PhoneAlert's ANCS request and reader (run by tests/run.sh). */
public class PhoneAlertTest {
    private static int failures;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    private static void attr(ByteArrayOutputStream o, int id, String v) {
        byte[] b = v.getBytes(StandardCharsets.UTF_8);
        o.write(id);
        o.write(b.length & 0xff);
        o.write(b.length >> 8);
        o.write(b, 0, b.length);
    }

    /** The iPhone's answer to request(uid): command 0, uid, then app, title, message. */
    private static byte[] answer(int uid, String app, String title, String msg) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(0);
        o.write(uid); o.write(uid >> 8); o.write(uid >> 16); o.write(uid >> 24);
        attr(o, PhoneAlert.ATTR_APP, app);
        attr(o, PhoneAlert.ATTR_TITLE, title);
        attr(o, PhoneAlert.ATTR_MESSAGE, msg);
        return o.toByteArray();
    }

    private static byte[] event(int ev, int flags, int cat, int uid) {
        return new byte[] {(byte) ev, (byte) flags, (byte) cat, 1, (byte) uid, (byte) (uid >> 8), (byte) (uid >> 16), (byte) (uid >> 24)};
    }

    public static void main(String[] args) {
        byte[] r = PhoneAlert.request(0x01020304);
        check("request is command 0", r[0] == 0);
        check("request carries the uid little-endian", r[1] == 4 && r[2] == 3 && r[3] == 2 && r[4] == 1);
        check("request asks for app, title, message", r[5] == 0 && r[6] == 1 && (r[7] & 0xff) == PhoneAlert.TITLE_MAX && r[9] == 3);

        PhoneAlert a = new PhoneAlert.Reader().feed(answer(7, "com.apple.MobileSMS", "Sam", "On my way"), false);
        check("one-piece answer", a != null && a.uid == 7 && "Messages".equals(a.app) && "Sam".equals(a.sender) && "On my way".equals(a.message));

        byte[] all = answer(9, "net.whatsapp.WhatsApp", "Kiri", "Kia ora, running late 🙂");
        PhoneAlert.Reader reader = new PhoneAlert.Reader();
        PhoneAlert b = null;
        int pieces = 0;
        for (int i = 0; i < all.length; i += 7) {
            byte[] part = java.util.Arrays.copyOfRange(all, i, Math.min(all.length, i + 7));
            PhoneAlert got = reader.feed(part, false);
            pieces++;
            if (got != null) { b = got; break; }
        }
        check("answer in pieces", b != null && b.uid == 9 && "WhatsApp".equals(b.app) && b.message.endsWith("🙂") && pieces > 3);
        check("garbage is dropped", new PhoneAlert.Reader().feed(new byte[] {2, 1, 2, 3}, false) == null);
        PhoneAlert.Reader r2 = new PhoneAlert.Reader();
        r2.feed(new byte[] {2, 1, 2, 3}, false);
        check("reader recovers after garbage", r2.feed(answer(3, "x.y.Zed", "A", "B"), true) != null);
        PhoneAlert.Reader r3 = new PhoneAlert.Reader();
        r3.expect(5);
        check("a late answer for another notification is dropped", r3.feed(answer(4, "a.B", "x", "y"), false) == null);
        check("then the expected one is read", r3.feed(answer(5, "a.B", "x", "y"), false) != null);
        check("unknown app shows its last name part", "Zed".equals(PhoneAlert.appName("x.y.Zed")));

        check("new message shows", PhoneAlert.showable(event(0, 0, 4, 1)));
        check("silent new message shows (CarPlay marks them silent)", PhoneAlert.showable(event(0, 1, 4, 1)));
        check("missed call shows", PhoneAlert.showable(event(0, 0, 2, 1)));
        check("already on the phone: no", !PhoneAlert.showable(event(0, PhoneAlert.FLAG_PRE_EXISTING, 4, 1)));
        check("calendar: no", !PhoneAlert.showable(event(0, 0, 5, 1)));
        check("modified: no", !PhoneAlert.showable(event(1, 0, 4, 1)));
        check("removed is seen", PhoneAlert.removed(event(2, 0, 4, 5)) && PhoneAlert.uidOf(event(2, 0, 4, 5)) == 5);
        check("short event ignored", !PhoneAlert.showable(new byte[] {0, 0, 4}));
        if (failures > 0) {
            System.out.println(failures + " failed");
            System.exit(1);
        }
        System.out.println("all phone alert checks passed");
    }
}
