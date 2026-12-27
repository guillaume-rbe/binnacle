package app.binnacle;

import android.bluetooth.BluetoothAdapter;

/**
 * The dash's Bluetooth name (owner OK 2 Dec 2026): the built-in Android Bluetooth radio, which
 * the car and the iPhone see, is called "A007" from the factory. Unit setup can rename it to
 * "Batmobile" so the car's Bluetooth list says what it is. Pairing goes by the radio's address and
 * keys, not its name, so the car and the iPhone stay paired. A dash-local change, opt-in from Unit
 * setup, undone the same way (back to "A007"); listed in docs/UNIT-CHANGES.md.
 *
 * Earlier versions named it "CarPlay" (OLD_NAME): that name is accepted as a start, never set.
 * Only ever to those two names: a unit whose radio has any other name (a rebadged unit, or
 * one the owner renamed by hand) is left alone and isn't offered the change. Reads the name and
 * whether the radio is on; never turns Bluetooth on or off, scans, pairs or connects. Pair with
 * car only hands Android its own "make this device visible" request ({@link #pairIntent}), which
 * Android asks the user about, and only while Android Bluetooth is already on (that request would
 * otherwise turn the radio on); the car then pairs as it would with a phone.
 * Pinned in both guards; test_guards.sh has cases for another name, another Bluetooth call, another
 * visible time and Android's turn-Bluetooth-on request.
 */
final class BluetoothName {
    private BluetoothName() {}

    static final String FACTORY = "A007";
    static final String NAME = "Batmobile";
    static final String OLD_NAME = "CarPlay";

    /** The radio's name, or null if Android Bluetooth is off or missing. */
    static String current() {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null || !a.isEnabled()) return null;
        return a.getName();
    }

    /** Offered on this unit: Android Bluetooth is on and has one of the names above. */
    static boolean applies() {
        String n = current();
        return FACTORY.equals(n) || NAME.equals(n) || OLD_NAME.equals(n);
    }

    static boolean isOn() {
        return NAME.equals(current());
    }

    /**
     * Renames the radio to "Batmobile" (on) or back to "A007" (off), and waits up to 3 s for Android to
     * report the new name (setName only queues it), so a read right after shows it. Throws if it
     * can't, or if the new name hasn't shown by then (so turning Android Bluetooth off stops there). Blocking: run it off the main thread.
     */
    static void set(boolean on) throws InterruptedException {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null || !a.isEnabled()) throw new IllegalStateException("Android Bluetooth is off");
        String to = on ? NAME : FACTORY;
        String now = a.getName();
        if (to.equals(now)) return;
        if (!FACTORY.equals(now) && !NAME.equals(now) && !OLD_NAME.equals(now)) throw new IllegalStateException("Bluetooth has another name");
        if (!a.setName(to)) throw new IllegalStateException("Android refused the name");
        for (int i = 0; i < 30 && !to.equals(a.getName()); i++) Thread.sleep(100);
        if (!to.equals(a.getName())) throw new IllegalStateException("Android kept the old name");
    }

    /** How long Repair Bluetooth to car asks Android to keep the dash visible, in seconds. */
    static final int PAIR_SECONDS = 120;

    /**
     * Android's own request to make the dash visible to the car for PAIR_SECONDS (owner, 3 Dec:
     * pairing with the car should start in Binnacle). Android asks the user first; nothing is set
     * here. Null while Android Bluetooth is off: the request would turn it on, and the dash's
     * Bluetooth is only turned on by Unit setup's Android Bluetooth change. Opened from the Unit
     * tab's Repair Bluetooth to car (HubActivity, through Launch.start).
     */
    static android.content.Intent pairIntent() {
        if (current() == null) return null;
        return new android.content.Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, PAIR_SECONDS);
    }
}
