package app.binnacle;

import android.util.Log;

/**
 * Puts xcertplay's location app-op back to allow whenever the dash links up with it (owner OK,
 * 5 Nov). Wireless CarPlay's Wi-Fi Direct hotspot needs location, and xcertplay runs it from
 * behind the dash, where the default "foreground" mode refuses it. The unit resets that mode on
 * every reboot and every xcertplay update, and CarPlay then fails to connect ("createGroup failed:
 * generic error") until it is set again. One pinned LocalShell command; the dash only. The same
 * moment adds CarPlay's answer permission once (UnitSetup.addAnswerPermission).
 */
final class XcertplayLocation {
    private XcertplayLocation() {}

    static void restore(final android.content.Context context) {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    LocalShell.Command cmd = LocalShell.Command.XCERTPLAY_LOCATION;
                    LocalShell.run(cmd);
                    Log.i("Binnacle", "xcertplay location allowed (Wi-Fi Direct)");
                } catch (Exception e) {
                    Log.w("Binnacle", "couldn't allow xcertplay location: " + e.getMessage());
                }
                UnitSetup.addAnswerPermission(context);   // once, for CarPlay calls set up before it
            }
        }, "xcertplay-location").start();
    }
}
