package dev.android.dynamicisland.island.source;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.SystemClock;
import dev.android.dynamicisland.island.IslandText;
import dev.android.dynamicisland.island.graphics.GlyphIcon;
import dev.android.dynamicisland.island.model.HeadphoneCard;
import dev.android.dynamicisland.island.model.IslandItem;
import dev.android.dynamicisland.settings.ModuleSettings;
import dev.android.dynamicisland.xposed.Refl;
import dev.android.dynamicisland.xposed.XLog;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The island card and RFCOMM sessions for paired, connected Pixel Buds 2a. */
@SuppressLint("MissingPermission") // Runs with the SystemUI host's Bluetooth permissions.
final class PixelBudsSource {
    private static final int[] MODE_ORDER = {3, 1, 2};
    /** Optical offsets of the Google left, right and case glyphs in their 24-unit boxes. */
    private static final float[] ICON_OFFSETS = {0.5f / 24, -0.5f / 24, 0};
    private static final String MODEL_NAME = "Pixel Buds 2a";
    private static final long INTRO_MS = 4_000;
    private static final long COMPANION_GRACE_MS = 2_500;
    private static final long CONNECT_TIMEOUT_MS = 8_000;
    private static final long WRITE_TIMEOUT_MS = 2_000;
    private static final long RETRY_MS = 3_000;
    private static final long STABLE_SESSION_MS = 20_000;
    private static final int MAX_RETRIES = 2;
    /** How long the card says that the noise control could not be changed. */
    private static final long FAILURE_MS = 6_000;
    /** Adaptive mode of the Maestro protocol (0 is unknown). The rail has no button for it. */
    private static final int MODE_ADAPTIVE = 4;
    // BluetoothDevice.METADATA_UNTETHERED_LEFT_BATTERY through UNTETHERED_CASE_BATTERY (System APIs).
    private static final int[] BATTERY_METADATA_KEYS = {10, 11, 12};

    private final Context context;
    private final Handler main;
    private final Runnable onChange;
    private final Map<String, Buds> devices = new LinkedHashMap<>();
    private final Map<String, int[]> lastBatteries = new LinkedHashMap<>();
    /** The levels last read from the system metadata, to tell a newly written one from an old one. */
    private final Map<String, int[]> lastMetadata = new LinkedHashMap<>();
    private final ExecutorService writer = Executors.newSingleThreadExecutor(task -> new Thread(task, "Pixel Buds writes"));

    PixelBudsSource(Context context, Handler main, Runnable onChange) {
        this.context = context;
        this.main = main;
        this.onChange = onChange;
    }

    void startBatteryRelay() {
        try {
            context.registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context ctx, Intent intent) {
                    if (!PixelBudsBatteryBridge.COMPANION.equals(getSentFromPackage())) return;
                    try {
                        onBatteryRelay(intent.getStringExtra(PixelBudsBatteryBridge.ADDRESS),
                                intent.getIntArrayExtra(PixelBudsBatteryBridge.LEVELS),
                                intent.getIntExtra(PixelBudsBatteryBridge.MODE, PixelBudsBatteryBridge.UNCHANGED),
                                intent.getBooleanExtra(PixelBudsBatteryBridge.REJECTED, false));
                    } catch (RuntimeException error) {
                        XLog.once("Pixel Buds battery relay input", error);
                    }
                }
            }, new IntentFilter(PixelBudsBatteryBridge.ACTION), "android.permission.BLUETOOTH_CONNECT",
                    main, Context.RECEIVER_EXPORTED);
        } catch (RuntimeException error) {
            XLog.once("Pixel Buds battery receiver", error);
        }
    }

    void onBatteryRelay(String address, int[] levels, int mode, boolean rejected) {
        Buds buds = devices.get(address);
        if (buds == null || !ModuleSettings.eventBluetooth()) return;
        if (levels != null && (levels.length != 3 || Arrays.stream(levels).anyMatch(level -> level < -1 || level > 100))) return;
        if (mode != PixelBudsBatteryBridge.UNCHANGED && (mode < 0 || mode > 4)) return;
        boolean changed = !buds.companionActive;
        if (changed) {
            buds.companionActive = true;
            buds.stop();
            buds.mode = -1;
            buds.pendingMode = 0;
            buds.freshMask = 0;
            XLog.d("Pixel Buds 2a: using companion battery reports");
        }
        if (levels != null) {
            changed |= buds.updateBatteries(levels);
            XLog.d("Pixel Buds 2a: companion batteries received");
        }
        if (mode != PixelBudsBatteryBridge.UNCHANGED) changed |= buds.updateMode(mode);
        if (buds.pendingMode != 0 && (mode == buds.pendingMode || rejected)) {
            main.removeCallbacks(buds.companionWriteTimeout);
            buds.pendingMode = 0;
            buds.setRejected(rejected);
            changed = true;
        }
        if (changed) onChange.run();
    }

    static boolean matches(BluetoothDevice device) {
        try {
            String name = device.getName();
            int modelEnd = MODEL_NAME.length();
            return name != null && name.regionMatches(true, 0, MODEL_NAME, 0, modelEnd)
                    && (name.length() == modelEnd || Character.isWhitespace(name.charAt(modelEnd)));
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    void syncSettings() {
        if (!ModuleSettings.eventBluetooth()) {
            clear();
            return;
        }
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null) return;
        try {
            for (BluetoothDevice device : adapter.getBondedDevices()) {
                if (matches(device) && Boolean.TRUE.equals(Refl.call(device, "isConnected"))) connect(device);
            }
        } catch (RuntimeException ignored) {
            // An inaccessible Bluetooth service must not affect the other event cards.
        }
    }

    void connect(BluetoothDevice device) {
        if (device.getBondState() != BluetoothDevice.BOND_BONDED || devices.containsKey(device.getAddress())) return;
        Buds buds = new Buds(device);
        devices.put(device.getAddress(), buds);
        buds.refreshBatteryMetadata();
        buds.showIntro();
        main.postDelayed(buds.retry, COMPANION_GRACE_MS);
        XLog.d("Pixel Buds 2a: persistent card available");
        onChange.run();
    }

    void refreshBatteryMetadata(BluetoothDevice device) {
        Buds buds = devices.get(device.getAddress());
        if (buds != null && buds.refreshBatteryMetadata()) onChange.run();
    }

    void disconnect(BluetoothDevice device) {
        if (Boolean.TRUE.equals(Refl.call(device, "isConnected"))) return;
        Buds buds = devices.remove(device.getAddress());
        if (buds != null) {
            buds.stop();
            main.removeCallbacks(buds.endIntro);
            onChange.run();
        }
    }

    void clear() {
        if (devices.isEmpty()) return;
        for (Buds buds : devices.values()) {
            buds.stop();
            main.removeCallbacks(buds.endIntro);
        }
        devices.clear();
        onChange.run();
    }

    void collect(List<IslandItem> items) {
        if (!ModuleSettings.eventBluetooth()) return;
        for (Buds buds : devices.values()) items.add(buds.card());
    }

    private final class Buds {
        final BluetoothDevice device;
        final PixelBudsIcons icons = new PixelBudsIcons(context);
        final long connectedSince = SystemClock.uptimeMillis();
        final int[] battery, metadata;
        final String name;
        int freshMask;
        boolean caseAvailable;
        boolean intro;
        final Runnable endIntro = () -> {
            intro = false;
            onChange.run();
        };
        final Runnable retry = this::open;
        final Runnable companionWriteTimeout = () -> {
            pendingMode = 0;
            setRejected(true);
            onChange.run();
        };
        final Runnable clearRejected = () -> {
            setRejected(false);
            onChange.run();
        };
        Session session;
        int failures;
        int mode = -1;
        int pendingMode;
        boolean writeRejected;
        boolean companionActive;
        boolean modePushedDuringWrite;

        Buds(BluetoothDevice device) {
            this.device = device;
            battery = lastBatteries.computeIfAbsent(device.getAddress(), key -> new int[] {-1, -1, -1});
            metadata = lastMetadata.computeIfAbsent(device.getAddress(), key -> new int[] {-1, -1, -1});
            String alias = device.getAlias();
            String bluetoothName = alias == null || alias.isBlank() ? device.getName() : alias;
            name = bluetoothName == null || bluetoothName.isBlank() ? MODEL_NAME : bluetoothName;
        }

        void showIntro() {
            intro = true;
            main.removeCallbacks(endIntro);
            main.postDelayed(endIntro, INTRO_MS);
        }

        void open() {
            if (devices.get(device.getAddress()) != this || session != null || companionActive) return;
            // shortcut: only the Maestro protocol observed on Pro 2 is implemented, extend after capturing 2a firmware variants.
            Session opened = new Session(this);
            session = opened;
            main.postDelayed(opened.connectTimeout, CONNECT_TIMEOUT_MS);
            new Thread(opened::read, "Pixel Buds RFCOMM").start();
        }

        void stop() {
            main.removeCallbacks(retry);
            main.removeCallbacks(companionWriteTimeout);
            setRejected(false);
            if (session != null) session.close();
            session = null;
        }

        void setRejected(boolean rejected) {
            writeRejected = rejected;
            main.removeCallbacks(clearRejected);
            if (rejected) main.postDelayed(clearRejected, FAILURE_MS);
        }

        /** A mode that really changed also ends the message about an earlier failure. Returns whether it changed. */
        boolean updateMode(int reported) {
            if (reported == mode) return false;
            mode = reported;
            setRejected(false);
            return true;
        }

        IslandItem card() {
            IslandItem item = new IslandItem("event:bt:" + device.getAddress());
            item.kind = IslandItem.Kind.EVENT;
            item.postTime = connectedSince;
            item.title = name;
            item.icon = icons.pair == null ? GlyphIcon.of(GlyphIcon.Kind.HEADPHONES) : icons.pair;
            item.accent = 0xff0a84ff;
            item.trailing = IslandItem.Trailing.TEXT;
            item.trailingText = item.title;
            item.eventLayout = IslandItem.EventLayout.BUDS;
            item.budsIntro = intro;
            List<HeadphoneCard.Battery> levels = new ArrayList<>(battery.length);
            for (int i = 0; i < battery.length; i++) {
                levels.add(new HeadphoneCard.Battery(battery[i], (freshMask & (1 << i)) != 0,
                        icons.components[i], ICON_OFFSETS[i]));
            }
            List<HeadphoneCard.Mode> modes = new ArrayList<>(MODE_ORDER.length);
            // The disc follows the tap and goes back if the earbuds do not confirm the mode.
            int shown = pendingMode != 0 ? pendingMode : mode;
            int selected = -1;
            boolean canChange = session != null || companionActive;
            for (int i = 0; i < MODE_ORDER.length; i++) {
                int command = MODE_ORDER[i];
                if (shown == command) selected = i;
                modes.add(new HeadphoneCard.Mode(icons.modes[i], canChange ? () -> setMode(command) : null));
            }
            item.headphones = new HeadphoneCard(levels, modes, selected);
            if (writeRejected) item.detail = text("island_buds_noise_failed");
            else if (selected < 0 && shown != MODE_ADAPTIVE) item.detail = text("island_buds_noise_unavailable");
            return item;
        }

        /** Returns whether a level, its freshness or the intro changed. */
        boolean updateBatteries(int[] levels) {
            boolean changed = false;
            int live = 0;
            for (int index = 0; index < levels.length; index++) {
                if (levels[index] < 0) continue;
                changed |= battery[index] != levels[index];
                battery[index] = levels[index];
                live |= 1 << index;
            }
            changed |= freshMask != live;
            freshMask = live;
            // The case becomes reachable when its entry reappears in the runtime snapshot.
            boolean available = (live & 4) != 0;
            if (available && !caseAvailable) showIntro();
            caseAvailable = available;
            return changed;
        }

        /** Takes the system's level for a part that is unknown, or no longer reports and has a newly written level. */
        boolean refreshBatteryMetadata() {
            boolean changed = false;
            for (int index = 0; index < battery.length; index++) {
                Object raw = Refl.call(device, "getMetadata", BATTERY_METADATA_KEYS[index]);
                if (!(raw instanceof byte[] bytes) || bytes.length == 0 || bytes.length > 3) continue;
                try {
                    int percentage = Integer.parseInt(new String(bytes, StandardCharsets.US_ASCII));
                    if (percentage < 0 || percentage > 100 || percentage == metadata[index]) continue;
                    boolean rewritten = metadata[index] >= 0;
                    metadata[index] = percentage;
                    if ((freshMask & (1 << index)) != 0 || (battery[index] >= 0 && !rewritten)) continue;
                    changed |= battery[index] != percentage;
                    battery[index] = percentage;
                } catch (NumberFormatException ignored) { }
            }
            return changed;
        }

        void setMode(int next) {
            if (!ModuleSettings.eventBluetooth() || devices.get(device.getAddress()) != this
                    || pendingMode != 0 || next < 1 || next > 3 || next == mode) return;
            setRejected(false);
            if (companionActive) {
                pendingMode = next;
                try {
                    Intent command = new Intent(PixelBudsBatteryBridge.SET_MODE)
                            .setPackage(PixelBudsBatteryBridge.COMPANION)
                            .putExtra(PixelBudsBatteryBridge.ADDRESS, device.getAddress())
                            .putExtra(PixelBudsBatteryBridge.MODE, next);
                    PixelBudsBatteryBridge.send(context, command);
                    main.postDelayed(companionWriteTimeout, WRITE_TIMEOUT_MS);
                    onChange.run();
                } catch (RuntimeException error) {
                    XLog.once("Pixel Buds ANC command", error);
                    companionWriteTimeout.run();
                }
                return;
            }
            if (session == null) return;
            pendingMode = next;
            modePushedDuringWrite = false;
            main.postDelayed(session.writeTimeout, WRITE_TIMEOUT_MS);
            session.send(PixelBudsMaestro.setMode(session.channel, next));
            onChange.run();
        }

        void failed(Session failed) {
            if (session != failed) return;
            failed.close();
            session = null;
            mode = -1;
            pendingMode = 0;
            setRejected(false);
            freshMask = 0;
            if (failed.readySince != 0 && SystemClock.uptimeMillis() - failed.readySince >= STABLE_SESSION_MS) {
                failures = 0;
            }
            if (failures++ < MAX_RETRIES) main.postDelayed(retry, RETRY_MS);
            onChange.run();
        }
    }

    private final class Session {
        final Buds buds;
        final Runnable connectTimeout;
        final Runnable writeTimeout;
        volatile BluetoothSocket socket;
        volatile boolean closed;
        int channel;
        boolean modeStreamSeen;
        long readySince;

        Session(Buds buds) {
            this.buds = buds;
            connectTimeout = () -> buds.failed(this);
            writeTimeout = () -> buds.failed(this);
        }

        void read() {
            try (BluetoothSocket connection = buds.device.createRfcommSocketToServiceRecord(PixelBudsBatteryBridge.MAESTRO)) {
                socket = connection;
                if (closed) return;
                connection.connect();
                BufferedInputStream input = new BufferedInputStream(connection.getInputStream());
                while (!closed) {
                    PixelBudsMaestro.Packet packet = PixelBudsMaestro.read(input);
                    if (packet != null) main.post(() -> receive(packet));
                }
            } catch (IOException | RuntimeException ignored) {
                if (!closed) XLog.d("Pixel Buds 2a: Maestro connection ended (" + ignored.getClass().getSimpleName() + ")");
            } finally {
                main.post(() -> buds.failed(this));
            }
        }

        void send(byte[] frame) {
            writer.execute(() -> {
                if (closed) return;
                try {
                    OutputStream output = socket.getOutputStream();
                    output.write(frame);
                    output.flush();
                } catch (IOException | RuntimeException ignored) {
                    main.post(() -> buds.failed(this));
                }
            });
        }

        void receive(PixelBudsMaestro.Packet packet) {
            if (closed || (packet.status() != 0 && packet.method() != PixelBudsMaestro.WRITE_MODE)) return;
            if (channel == 0) {
                if (packet.method() != PixelBudsMaestro.SOFTWARE || packet.type() != PixelBudsMaestro.RESPONSE
                        || packet.callId() != -1 || !PixelBudsMaestro.supportsChannel(packet.channel())) return;
                channel = packet.channel();
                XLog.d("Pixel Buds 2a: Maestro channel confirmed");
                send(PixelBudsMaestro.request(channel, PixelBudsMaestro.SETTINGS));
                send(PixelBudsMaestro.request(channel, PixelBudsMaestro.READ_MODE, (byte) 0x20, (byte) 13));
                send(PixelBudsMaestro.request(channel, PixelBudsMaestro.BATTERY));
                return;
            }
            if (packet.channel() != channel) return;
            if (packet.method() == PixelBudsMaestro.BATTERY && packet.type() == PixelBudsMaestro.STREAM) {
                int[] levels = packet.batteries();
                if (levels == null) return;
                ready();
                if (!buds.updateBatteries(levels)) return;
            } else if ((packet.method() == PixelBudsMaestro.SETTINGS && packet.type() == PixelBudsMaestro.STREAM)
                    || (packet.method() == PixelBudsMaestro.READ_MODE && packet.type() == PixelBudsMaestro.RESPONSE
                    && !modeStreamSeen)) {
                int mode = packet.mode();
                if (mode < 0) return;
                ready();
                if (packet.type() == PixelBudsMaestro.STREAM) {
                    modeStreamSeen = true;
                    buds.modePushedDuringWrite = buds.pendingMode != 0;
                }
                if (buds.mode == -1) XLog.d("Pixel Buds 2a: noise control state received");
                if (!buds.updateMode(mode)) return;
            } else if (packet.method() == PixelBudsMaestro.WRITE_MODE && packet.type() == PixelBudsMaestro.RESPONSE
                    && buds.pendingMode != 0) {
                main.removeCallbacks(writeTimeout);
                buds.setRejected(packet.status() != 0);
                if (!buds.writeRejected && !buds.modePushedDuringWrite) buds.mode = buds.pendingMode;
                buds.pendingMode = 0;
            } else {
                return;
            }
            onChange.run();
        }

        void ready() {
            if (readySince != 0) return;
            readySince = SystemClock.uptimeMillis();
            main.removeCallbacks(connectTimeout);
        }

        void close() {
            closed = true;
            main.removeCallbacks(connectTimeout);
            main.removeCallbacks(writeTimeout);
            BluetoothSocket connection = socket;
            if (connection != null) {
                try {
                    connection.close();
                } catch (IOException ignored) { }
            }
        }
    }

    private String text(String key, Object... args) {
        return IslandText.get(context, key, args);
    }
}
