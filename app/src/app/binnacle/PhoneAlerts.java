package app.binnacle;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.util.Log;

import java.util.ArrayDeque;
import java.util.UUID;

/**
 * Phone notifications (owner OK 3 Dec 2026): the iPhone's own notification feed (Apple
 * Notification Center Service, ANCS, the one smartwatches use) over the dash's built-in Bluetooth
 * LE radio, so a new message or missed call shows on the dash while CarPlay is hidden. Settings →
 * Display → Phone notifications, off by default.
 *
 * Talks to the iPhone only, never the car or the MCU. All it does: advertises so the paired iPhone
 * links up over LE (it already knows the dash from CarPlay's Bluetooth pairing), subscribes to the
 * Notification Source and Data Source feeds, and asks for one notification's app, title and message
 * with ANCS command 0 (PhoneAlert.request). It never sends command 2 (reply, open or dismiss on the
 * phone), never pairs, scans, renames or turns Bluetooth on or off, and logs no notification
 * content. Pinned in both guards; test_guards.sh has cases for each of those.
 * In-car tests 4 Dec (throwaway probe): texts arrived within seconds, with CarPlay connected too.
 */
final class PhoneAlerts {
    static final String KEY = "phone_alerts";
    /** On by default (owner, 3 Dec: a feature for everyone, not one to go looking for). */
    static final boolean DEFAULT = false;   // fork guillaume-rbe: off, and DashApp never starts it
    private static final String TAG = "PhoneAlerts";

    static final UUID ANCS = UUID.fromString("7905F431-B5CE-4E99-A40F-4B1E122D00D0");
    static final UUID NOTIFICATION_SOURCE = UUID.fromString("9FBF120D-6301-42D9-8C58-25E699A21DBD");
    static final UUID CONTROL_POINT = UUID.fromString("69D1D8F3-45E1-49A8-9821-9BBDFDAAD9D9");
    static final UUID DATA_SOURCE = UUID.fromString("22EAC6E9-24D6-4BB5-BE44-B36ACE7C7BFB");
    static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    interface Sink {
        /** A new message or missed call (main thread). */
        void onPhoneAlert(PhoneAlert a);
        /** The notification was read or cleared on the phone (main thread). */
        void onPhoneAlertGone(int uid);
    }

    private static final long RETRY_MS = 60_000, RECONNECT_MS = 5_000, ANSWER_MS = 4_000, SUBSCRIBE_MS = 30_000;
    private static final int SUBSCRIBE_TRIES = 3;

    private final Context context;
    private final Sink sink;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final PhoneAlert.Reader reader = new PhoneAlert.Reader();
    private final ArrayDeque<int[]> wanted = new ArrayDeque<>();     // {uid, missed call 0/1}
    private final ArrayDeque<UUID> toSubscribe = new ArrayDeque<>();
    private BluetoothLeAdvertiser advertiser;
    private BluetoothGattServer server;
    private BluetoothGatt gatt;
    private boolean running, advertising, discovering, subscribed;
    private int asking = -1;          // uid whose answer we're waiting for, or -1
    private boolean askingMissed, askingGone;
    private long lastDropMs;
    private int subscribeTries;

    PhoneAlerts(Context c, Sink sink) {
        this.context = c.getApplicationContext();
        this.sink = sink;
    }

    void start() {
        if (running) return;
        running = true;
        context.registerReceiver(radio, new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED));
        tryStart.run();
    }

    void stop() {
        if (!running) return;
        running = false;
        try { context.unregisterReceiver(radio); } catch (IllegalArgumentException ignored) { }
        reset();
    }

    /** Everything off: no advertising, no link, no server. */
    private void reset() {
        main.removeCallbacksAndMessages(null);
        stopAdvertising();
        closeLink();
        if (server != null) { server.close(); server = null; }
        advertiser = null;
    }

    /** Android Bluetooth went off (all handles are dead then) or came back on: start again. */
    private final BroadcastReceiver radio = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            int state = i.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
            if (state == BluetoothAdapter.STATE_OFF || state == BluetoothAdapter.STATE_TURNING_OFF) {
                advertising = false;       // the stack dropped it
                reset();
            } else if (state == BluetoothAdapter.STATE_ON && running) {
                main.removeCallbacks(tryStart);
                main.post(tryStart);
            }
        }
    };

    /** Waits for Android Bluetooth (it may still be coming up at dash start), then advertises. */
    private final Runnable tryStart = new Runnable() {
        @Override public void run() {
            if (!running) return;
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            BluetoothManager m = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
            if (a == null || m == null || !a.isEnabled() || a.getBluetoothLeAdvertiser() == null) {
                main.postDelayed(this, RETRY_MS);
                return;
            }
            advertiser = a.getBluetoothLeAdvertiser();
            if (server == null) server = m.openGattServer(context, serverEvents);
            if (server == null) { main.postDelayed(this, RETRY_MS); return; }
            startAdvertising();
        }
    };

    private void startAdvertising() {
        if (!running || advertising || advertiser == null) return;
        AdvertiseSettings settings = new AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_LOW)
                .setConnectable(true)
                .setTimeout(0)
                .build();
        AdvertiseData data = new AdvertiseData.Builder().addServiceUuid(new ParcelUuid(ANCS)).build();
        try {
            advertiser.startAdvertising(settings, data, advertiseEvents);
            advertising = true;
        } catch (RuntimeException e) {
            Log.w(TAG, "advertising failed");
            main.postDelayed(tryStart, RETRY_MS);
        }
    }

    private void stopAdvertising() {
        if (!advertising || advertiser == null) return;
        try { advertiser.stopAdvertising(advertiseEvents); } catch (RuntimeException ignored) { }
        advertising = false;
    }

    private final AdvertiseCallback advertiseEvents = new AdvertiseCallback() {
        @Override public void onStartFailure(int code) {
            main.post(new Runnable() {
                @Override public void run() {
                    advertising = false;
                    Log.w(TAG, "advertising refused");
                    main.postDelayed(tryStart, RETRY_MS);
                }
            });
        }
    };

    /** The iPhone linked up over LE: read its notification service over the same link. */
    private final BluetoothGattServerCallback serverEvents = new BluetoothGattServerCallback() {
        @Override public void onConnectionStateChange(final BluetoothDevice d, int status, int state) {
            if (state != BluetoothProfile.STATE_CONNECTED) return;
            // after a drop, wait a little: reconnecting at once snowballed into a storm (probe, 4 Dec)
            long wait = Math.max(500, RECONNECT_MS - (System.currentTimeMillis() - lastDropMs));
            main.postDelayed(new Runnable() {
                @Override public void run() { connect(d); }
            }, wait);
        }
    };

    private void connect(BluetoothDevice d) {
        if (!running || gatt != null) return;
        subscribeTries = 0;
        gatt = d.connectGatt(context, false, linkEvents, BluetoothDevice.TRANSPORT_LE);
        // anyone can link to the advertising: a device that isn't the iPhone (no notification
        // service, or it never lets us subscribe) is let go, so the iPhone can link after it
        main.removeCallbacks(notSubscribed);
        main.postDelayed(notSubscribed, SUBSCRIBE_MS);
    }

    private final Runnable notSubscribed = new Runnable() {
        @Override public void run() {
            if (gatt == null || subscribed) return;
            Log.i(TAG, "no notifications on this link, letting it go");
            dropLink();
        }
    };

    /** Lets this link go and advertises again for the iPhone. */
    private void dropLink() {
        lastDropMs = System.currentTimeMillis();
        closeLink();
        startAdvertising();
    }

    private void closeLink() {
        main.removeCallbacks(notSubscribed);
        if (gatt != null) { gatt.disconnect(); gatt.close(); gatt = null; }
        discovering = false;
        subscribed = false;
        asking = -1;
        wanted.clear();
        toSubscribe.clear();
        reader.reset();
    }

    private final BluetoothGattCallback linkEvents = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(final BluetoothGatt g, int status, final int state) {
            main.post(new Runnable() {
                @Override public void run() {
                    if (g != gatt) { g.close(); return; }
                    if (state == BluetoothProfile.STATE_CONNECTED) {
                        main.postDelayed(new Runnable() {
                            @Override public void run() { discover(g); }
                        }, 600);
                        return;
                    }
                    Log.i(TAG, "iPhone link dropped");
                    dropLink();
                }
            });
        }

        @Override public void onServicesDiscovered(final BluetoothGatt g, int status) {
            main.post(new Runnable() {
                @Override public void run() {
                    discovering = false;
                    if (g != gatt || subscribed) return;
                    BluetoothGattService s = status == BluetoothGatt.GATT_SUCCESS ? g.getService(ANCS) : null;
                    if (s == null) {
                        Log.i(TAG, "no notification service on this link");
                        dropLink();
                        return;
                    }
                    toSubscribe.clear();
                    toSubscribe.add(DATA_SOURCE);           // Apple: Data Source first
                    toSubscribe.add(NOTIFICATION_SOURCE);
                    subscribeNext(g);
                }
            });
        }

        @Override public void onDescriptorWrite(final BluetoothGatt g, BluetoothGattDescriptor d, final int status) {
            main.post(new Runnable() {
                @Override public void run() {
                    if (g != gatt) return;
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        // not paired over LE yet: Android pairs on its own (the iPhone already trusts
                        // the dash from CarPlay), then this tries again; a few times only, so a phone
                        // that refuses isn't asked over and over
                        if (++subscribeTries >= SUBSCRIBE_TRIES) {
                            Log.i(TAG, "subscribe refused, letting the link go");
                            dropLink();
                            return;
                        }
                        Log.i(TAG, "subscribe refused, retrying");
                        main.postDelayed(new Runnable() {
                            @Override public void run() { if (g == gatt) discover(g); }
                        }, 2000);
                        return;
                    }
                    if (!toSubscribe.isEmpty()) { subscribeNext(g); return; }
                    subscribed = true;
                    stopAdvertising();
                    Log.i(TAG, "iPhone notifications on");
                }
            });
        }

        @Override public void onCharacteristicChanged(final BluetoothGatt g, BluetoothGattCharacteristic c) {
            final UUID id = c.getUuid();
            final byte[] v = c.getValue() == null ? null : c.getValue().clone();
            main.post(new Runnable() {
                @Override public void run() {
                    if (g != gatt || v == null) return;
                    if (NOTIFICATION_SOURCE.equals(id)) onEvent(g, v);
                    else if (DATA_SOURCE.equals(id)) onAnswer(g, v);
                }
            });
        }
    };

    private void discover(BluetoothGatt g) {
        if (g != gatt || subscribed || discovering) return;
        discovering = g.discoverServices();
        if (!discovering) dropLink();
    }

    /** Turns on the next feed (one write at a time, as GATT needs). */
    private void subscribeNext(BluetoothGatt g) {
        BluetoothGattService s = g.getService(ANCS);
        UUID next = toSubscribe.poll();
        BluetoothGattCharacteristic c = s == null || next == null ? null : s.getCharacteristic(next);
        BluetoothGattDescriptor d = c == null ? null : c.getDescriptor(CCCD);
        if (d == null) { dropLink(); return; }
        g.setCharacteristicNotification(c, true);
        d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
        if (!g.writeDescriptor(d)) dropLink();      // no callback will come: start over
    }

    private void onEvent(BluetoothGatt g, byte[] v) {
        if (PhoneAlert.removed(v)) {
            // read or cleared on the phone: drop it from the queue, and if its details are on the
            // way, still read them to the end (so their tail isn't taken for the next answer) but
            // don't show them, so it doesn't pop up after it's gone (Codex, #197)
            int gone = PhoneAlert.uidOf(v);
            java.util.Iterator<int[]> it = wanted.iterator();
            while (it.hasNext()) if (it.next()[0] == gone) it.remove();
            if (asking == gone) askingGone = true;
            sink.onPhoneAlertGone(gone);
            return;
        }
        if (!PhoneAlert.showable(v)) return;
        if (wanted.size() >= 8) wanted.poll();      // a burst: keep the newest
        wanted.add(new int[] {PhoneAlert.uidOf(v), (v[2] & 0xff) == PhoneAlert.CATEGORY_MISSED_CALL ? 1 : 0});
        fetchNext(g);
    }

    /** Asks the iPhone for the next notification's app, title and message (ANCS command 0 only). */
    private void fetchNext(BluetoothGatt g) {
        if (asking != -1 || wanted.isEmpty()) return;
        BluetoothGattService s = g.getService(ANCS);
        BluetoothGattCharacteristic cp = s == null ? null : s.getCharacteristic(CONTROL_POINT);
        if (cp == null) { wanted.clear(); return; }
        int[] next = wanted.peek();
        asking = next[0];
        askingMissed = next[1] == 1;
        askingGone = false;
        reader.expect(asking);
        cp.setValue(PhoneAlert.request(asking));
        cp.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
        if (!g.writeCharacteristic(cp)) { asking = -1; retryFetch(); return; }
        wanted.poll();
        final int uid = asking;
        main.postDelayed(new Runnable() {
            private boolean waited;
            @Override public void run() {
                if (asking != uid) return;
                // A slow answer: give it once more, since asking for the next one now would take
                // the rest of this answer for the start of that one (Codex, #197). Still nothing:
                // start the link over, which starts the iPhone's answers afresh.
                if (!waited) { waited = true; main.postDelayed(this, ANSWER_MS); return; }
                dropLink();
            }
        }, ANSWER_MS);
    }

    /** The stack was busy (another GATT call in flight): the same notification again shortly. */
    private void retryFetch() {
        main.postDelayed(new Runnable() {
            @Override public void run() { if (gatt != null) fetchNext(gatt); }
        }, 500);
    }

    private void onAnswer(BluetoothGatt g, byte[] v) {
        if (asking == -1) return;
        PhoneAlert a = reader.feed(v, askingMissed);
        if (a == null) return;
        if (a.uid != asking) return;   // an answer we no longer wait for
        asking = -1;
        if (!askingGone) sink.onPhoneAlert(a);
        fetchNext(g);
    }
}
