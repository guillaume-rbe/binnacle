package app.binnacle;

/** Plain-Java checks for the CarPlay status line's detail text (run by tests/run.sh). */
public class CarPlayStageTest {
    private static int failures;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    public static void main(String[] args) {
        String bt = "Could not open iAP2 over Bluetooth with any of 1 bonded PHONE_SMART devices";
        check("Bluetooth retry", "En attente de l'iPhone…".equals(CarPlayStage.detail("Failed: " + bt)));
        check("Bluetooth reconnect", "En attente de l'iPhone…".equals(CarPlayStage.detail("Reconnecting after Failed: " + bt)));
        check("other retry", "Nouvel essai…".equals(CarPlayStage.detail("Failed: AirPlay iAP tunnel closed")));
        check("other reconnect keeps its reason", "Wi-Fi Direct group failed".equals(
                CarPlayStage.detail("Reconnecting after Failed: Wi-Fi Direct group failed")));
        check("dash's own Bluetooth off", "Le Bluetooth est coupé".equals(CarPlayStage.detail("Failed: Bluetooth is not enabled")));
        check("transport error retry", "Nouvel essai…".equals(CarPlayStage.detail("Transport error; reconnecting")));
        check("no picture restart", "Nouvel essai…".equals(
                CarPlayStage.detail("No picture 6 s after the window came back; reconnecting")));
        check("tunnel closed", "Nouvel essai…".equals(CarPlayStage.detail("Reconnecting after Failed: Wireless iAP2 tunnel closed")));
        check("other failure keeps its reason", "Wi-Fi Direct group failed".equals(
                CarPlayStage.detail("Failed: Wi-Fi Direct group failed")));
        check("session ended retry", "Nouvel essai…".equals(CarPlayStage.detail("CarPlay session ended; reconnecting")));
        check("settings closed is not a retry",
                "Reconnecting after settings".equals(CarPlayStage.detail("Reconnecting after settings")));
        check("normal stage as is", "Starting wireless hotspot".equals(CarPlayStage.detail("Starting wireless hotspot")));
        check("no stage", "".equals(CarPlayStage.detail(null)) && "".equals(CarPlayStage.detail("")));
        check("active is ready", CarPlayStage.ready("Wireless CarPlay active"));
        check("control running is not ready yet", !CarPlayStage.ready("Wireless CarPlay control running"));
        check("wired control running is not ready yet", !CarPlayStage.ready("CarPlay control running"));
        check("still connecting is not ready", !CarPlayStage.ready("Connecting Bluetooth"));
        check("a retry is not ready", !CarPlayStage.ready("Reconnecting after Failed: Wireless iAP2 tunnel closed"));
        check("no stage is not ready", !CarPlayStage.ready(null));
        if (failures > 0) {
            System.out.println(failures + " failed");
            System.exit(1);
        }
        System.out.println("all CarPlay stage checks passed");
    }
}
