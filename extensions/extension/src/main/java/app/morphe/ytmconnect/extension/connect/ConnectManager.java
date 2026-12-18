package app.morphe.ytmconnect.extension.connect;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * YouTube Music Connect client (remote half).
 * <p>
 * Discovers Pear Desktop hosts on the LAN via UDP {@code connect-announce} broadcasts (port 47409),
 * then controls playback through Pear Desktop's API server plugin's HTTP API
 * ({@code http://<host>:<port>/api/v1/*}). Player state is polled over HTTP
 * (1s while playing, 5s while paused) and dispatched to registered {@link Listener}s.
 * <p>
 * Vice-versa direction (Pear controlling Morphe): isolated in {@link #dispatchIncoming} so the
 * {@code JamBridgeService} binder limitation is explicit — {@code call(\\"connect\\\", ...)} is guarded
 * by {@code Trust.capability} and expects the Jam companion package, so direct control of Morphe
 * from an arbitrary Connect remote is not possible in v1 without a trusted capability channel.
 * <p>
 * v2 additions: persistent clientId + last-device, auto-reconnect with backoff+jitter, bearer-token
 * auth (Pear API server auth endpoint), HTTP command endpoints, HTTP state poller, NetworkCallback awareness.
 */
public class ConnectManager {

    private static final String TAG = "ConnectManager";
    private static final int DISCOVER_PORT = 47409;
    /** Pear Desktop api-server plugin default HTTP port. */
    private static final int DEFAULT_PORT = 26538;
    /** Poll interval while playback is active. */
    private static final long POLL_INTERVAL_PLAYING_MS = 1_000;
    /** Poll interval while paused. */
    private static final long POLL_INTERVAL_PAUSED_MS = 5_000;

    private static final String PREFS_NAME = "app.morphe.ytmconnect.prefs";
    private static final String KEY_ENABLED = "connect_enabled";
    private static final String KEY_HOST = "connect_host";
    private static final String KEY_PORT = "connect_port";
    // Persistence keys (clientId + last device; KEY_HOST/KEY_PORT kept for manual host/port).
    private static final String KEY_CLIENT_ID = "client_id";
    private static final String KEY_LAST_DEVICE_ID = "last_device_id";
    private static final String KEY_LAST_DEVICE_NAME = "last_device_name";
    private static final String KEY_LAST_HOST = "last_host";
    private static final String KEY_LAST_PORT = "last_port";

    // Reconnect backoff: 1s,2s,4s… capped at 30s, plus 0..1s jitter.
    private static final long RECONNECT_BASE_MS = 1_000;
    private static final long RECONNECT_MAX_MS = 30_000;
    private static final int RECONNECT_JITTER_MS = 1_000;

    private final Context context;
    private final SharedPreferences prefs;
    private final SharedPreferences.OnSharedPreferenceChangeListener prefListener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    private DatagramSocket discoverSocket;
    private boolean discovering = false;

    private String connectedDeviceId;
    private String connectedHost;
    private int connectedPort = DEFAULT_PORT;
    /** Bearer token obtained from {@code POST /auth/{clientId}}; null until authenticated. */
    private String bearerToken;
    private WifiManager.MulticastLock multicastLock;

    // State poller
    private volatile boolean pollerRunning = false;
    private Thread pollerThread;
    /** Last polled state, used for change detection. */
    private volatile PlayerState lastState;
    /** Last known repeat mode, used by {@link #sendRepeat(String)} cycling. */
    private volatile String currentRepeatMode = "NONE";

    // Reconnect state
    private volatile boolean reconnecting = false;
    private int reconnectAttempt = 0;
    // Deadline (millis) of the next reconnect attempt; 0 when not retrying.
    private volatile long reconnectNextRetryMillis = 0L;
    private boolean expectingClose = false;

    /* Discovery connect: try each announced host until one connects. */
    private String[] connectCandidateHosts;
    private int connectCandidateIndex;
    private String connectPendingDeviceId;
    private String connectPendingName;
    private int connectPendingPort;

    // Posts onReconnecting each second while a retry delay is pending.
    private Runnable reconnectCountdown;

    // Network awareness
    private ConnectivityManager.NetworkCallback networkCallback;

    public interface Listener {
        void onDeviceFound(String deviceId, String name, String host, int port);
        void onDeviceLost(String deviceId);
        void onConnecting(String host);
        void onConnected(String deviceId);
        void onDisconnected();
        /** UI hook: seconds until the next reconnect attempt; no-op by default so existing listeners compile. */
        default void onReconnecting(int secondsRemaining) {}
        void onError(String message);
        void onState(PlayerState state);
        void onPositionChanged(int position);
        void onVolumeChanged(int volume, boolean muted);
        void onRepeatChanged(String mode);
        void onShuffleChanged(boolean enabled);
        void onVideoChanged(PlayerState.Song song);
    }

    public static class PlayerState {
        public Song song;
        public boolean isPlaying;
        public int position;
        public int volume;
        public boolean muted;
        public String repeat; // "NONE" | "ONE" | "ALL"
        public boolean shuffle;

        public static class Song {
            public String videoId;
            public String title;
            public String artist;
            public String thumbnail;
            public Integer duration;
        }
    }

    /** Last connected device snapshot. Null fields mean "not saved". */
    public static class LastDevice {
        public final String deviceId;
        public final String name;
        public final String host;
        public final int port;

        public LastDevice(String deviceId, String name, String host, int port) {
            this.deviceId = deviceId;
            this.name = name;
            this.host = host;
            this.port = port;
        }
    }

    public ConnectManager(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        this.prefListener = (sharedPreferences, key) -> {
            if (KEY_ENABLED.equals(key)) {
                boolean enabled = sharedPreferences.getBoolean(KEY_ENABLED, true);
                if (enabled) startDiscovery(); else stopDiscovery();
            }
        };
        prefs.registerOnSharedPreferenceChangeListener(prefListener);

        // Network awareness: react to connectivity changes.
        try {
            ConnectivityManager cm =
                    (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                networkCallback = new ConnectivityManager.NetworkCallback() {
                    @Override
                    public void onAvailable(Network network) {
                        maybeConnectOnNetwork();
                    }

                    @Override
                    public void onCapabilitiesChanged(Network network,
                                                      NetworkCapabilities networkCapabilities) {
                        maybeConnectOnNetwork();
                    }

                    @Override
                    public void onLost(Network network) {
                        stopPoller();
                        synchronized (ConnectManager.this) {
                            connectedHost = null;
                            connectedDeviceId = null;
                            bearerToken = null;
                        }
                        main.post(() -> {
                            for (Listener l : listeners) l.onDisconnected();
                        });
                    }
                };
                cm.registerNetworkCallback(new NetworkRequest.Builder().build(), networkCallback);
            }
        } catch (Exception e) {
            Log.e(TAG, "network callback registration failed", e);
        }
    }

    /** Whether Connect discovery is enabled by the user preference (defaults to on). */
    public boolean isEnabled() {
        return prefs.getBoolean(KEY_ENABLED, true);
    }

    /* ---------------------------------------------------------------- persistence */

    /**
     * Generate (once) and persist a stable clientId, reused in every auth request.
     */
    public synchronized String getClientId() {
        String cid = prefs.getString(KEY_CLIENT_ID, null);
        if (cid == null) {
            cid = UUID.randomUUID().toString();
            prefs.edit().putString(KEY_CLIENT_ID, cid).apply();
        }
        return cid;
    }

    /**
     * Persist the last connected device (called after a successful auth + initial poll).
     */
    public synchronized void saveLastDevice(String deviceId, String name, String host, int port) {
        prefs.edit()
                .putString(KEY_LAST_DEVICE_ID, deviceId)
                .putString(KEY_LAST_DEVICE_NAME, name != null ? name : "")
                .putString(KEY_LAST_HOST, host)
                .putInt(KEY_LAST_PORT, port)
                .apply();
    }

    /** Returns the last connected device, or null if none has been saved. */
    public synchronized LastDevice getLastDevice() {
        String deviceId = prefs.getString(KEY_LAST_DEVICE_ID, null);
        if (deviceId == null) return null;
        String name = prefs.getString(KEY_LAST_DEVICE_NAME, null);
        String host = prefs.getString(KEY_LAST_HOST, null);
        int port = prefs.getInt(KEY_LAST_PORT, DEFAULT_PORT);
        return new LastDevice(deviceId, name, host, port);
    }

    /** Forget the saved last device. */
    public synchronized void clearLastDevice() {
        prefs.edit()
                .remove(KEY_LAST_DEVICE_ID)
                .remove(KEY_LAST_DEVICE_NAME)
                .remove(KEY_LAST_HOST)
                .remove(KEY_LAST_PORT)
                .apply();
    }

    /** Whether a last device has been saved. */
    public boolean hasLastDevice() {
        return prefs.contains(KEY_LAST_DEVICE_ID);
    }

    /** Read the saved device and connect to it. No-op if none saved. */
    public synchronized void connectLastDevice() {
        LastDevice ld = getLastDevice();
        if (ld == null) return;
        connect(ld.deviceId, ld.host, ld.port);
    }

    /** Host last entered for manual connect, or null. */
    public String getSavedHost() {
        return prefs.getString(KEY_HOST, null);
    }

    /** Port last entered for manual connect. */
    public int getSavedPort() {
        return prefs.getInt(KEY_PORT, DEFAULT_PORT);
    }

    /** Remember a manual host:port pair. */
    public synchronized void setHostPort(String host, int port) {
        prefs.edit().putString(KEY_HOST, host).putInt(KEY_PORT, port).apply();
    }

    /** Persist the enabled state and start or stop discovery accordingly. */
    public synchronized void setEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply();
        if (enabled) startDiscovery(); else stopDiscovery();
    }

    /* ---------------------------------------------------------------- listeners */

    public void addListener(Listener l) { listeners.add(l); }
    public void removeListener(Listener l) { listeners.remove(l); }

    /** Currently connected host, or null. */
    public synchronized String connectedHost() { return connectedHost; }

    /** Whether the reconnect backoff loop is currently running. */
    public boolean isReconnecting() { return reconnecting; }

    /**
     * Seconds until the next reconnect attempt, derived from {@link #reconnectNextRetryMillis};
     * 0 when not reconnecting or already due.
     */
    public int reconnectSecondsRemaining() {
        if (!reconnecting) return 0;
        long remaining = reconnectNextRetryMillis - System.currentTimeMillis();
        return remaining > 0 ? (int) ((remaining + 999) / 1000) : 0;
    }

    /* ---------------------------------------------------------------- connect / disconnect */

    /** Connect to a discovered host. Replaces any active connection. */
    public synchronized void connect(String host, int port) {
        connect("manual:" + host, host, port);
    }

    /**
     * Connect to a host:port. Performs {@code POST /auth/{clientId}} to obtain a bearer token,
     * then an initial state poll, then saves the last device and notifies listeners.
     * All network work happens on a background thread.
     */
    public synchronized void connect(String deviceId, String host, int port) {
        stopReconnect();
        expectingClose = false;
        disconnectInner();
        connectedHost = host;
        connectedPort = port;
        connectedDeviceId = deviceId;
        bearerToken = null;
        lastState = null;
        final String connectHost = host;
        final int connectPort = port;
        final String connectDeviceId = deviceId;
        final String connectName = connectPendingName; // name from discovery candidate, or null

        main.post(() -> {
            for (Listener l : listeners) l.onConnecting(connectHost);
        });

        new Thread(() -> {
            try {
                // Abort if a disconnect() or a newer connect() replaced this attempt.
                checkStillConnecting(connectHost);

                // 1. Authenticate: obtain a bearer token.
                String token = authenticate(connectDeviceId);
                checkStillConnecting(connectHost);
                bearerToken = token;

                // 2. Initial state poll (also seeds currentRepeatMode for sendRepeat cycling).
                PlayerState initial = pollStateAndDispatch();
                checkStillConnecting(connectHost);

                // 3. Success: persist last device and notify listeners.
                saveLastDevice(connectedDeviceId,
                        connectName != null ? connectName : "",
                        connectedHost, connectedPort);
                if (connectCandidateHosts != null) {
                    connectCandidateHosts = null;
                    connectPendingDeviceId = null;
                    connectPendingName = null;
                }
                startPoller();
                main.post(() -> {
                    for (Listener l : listeners) l.onConnected(connectDeviceId);
                });
            } catch (Exception e) {
                Log.e(TAG, "connect failed", e);
                main.post(() -> {
                    if (expectingClose || connectedHost == null) return;
                    // Discovery candidate mode: a failed address is not user-facing; try the
                    // next announced host. Only report when every candidate is exhausted.
                    if (connectCandidateHosts != null) {
                        attemptNextConnectCandidate();
                        return;
                    }
                    disconnectInner();
                    connectedHost = null;
                    connectedDeviceId = null;
                    bearerToken = null;
                    for (Listener l : listeners) l.onError("connect: " + e.getMessage());
                    scheduleReconnect();
                });
            }
        }, "ConnectHttp").start();
    }

    /** Explicit user disconnect: stop poller, stop reconnecting, clear connection state. */
    public synchronized void disconnect() {
        expectingClose = true;
        stopReconnect();
        stopPoller();
        disconnectInner();
        connectedHost = null;
        connectedDeviceId = null;
        bearerToken = null;
        // Stop any in-progress discovery candidate attempts.
        connectCandidateHosts = null;
        connectPendingDeviceId = null;
        connectPendingName = null;
        main.post(() -> {
            for (Listener l : listeners) l.onDisconnected();
        });
    }

    /** Tear down everything (service/activity shutdown). */
    public synchronized void destroy() {
        disconnect();
        stopDiscovery();
        if (networkCallback != null) {
            try {
                ConnectivityManager cm =
                        (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm != null) cm.unregisterNetworkCallback(networkCallback);
            } catch (Exception ignored) {}
            networkCallback = null;
        }
    }

    private void disconnectInner() {
        stopPoller();
        connectedHost = null;
        connectedDeviceId = null;
        bearerToken = null;
        lastState = null;
    }

    private static void addConnectCandidate(List<String> candidates, String host) {
        if (host == null || host.isEmpty() || candidates.contains(host)) return;
        candidates.add(host);
    }

    /**
     * Try the next candidate host for a discovery-connect attempt. Chained from connect()
     * failure: a failed address moves to the next candidate; a successful connect stops the
     * attempts (candidate state cleared on success). Reports failure to listeners only when
     * every candidate is exhausted.
     */
    private synchronized void attemptNextConnectCandidate() {
        if (connectCandidateHosts == null
                || connectCandidateIndex >= connectCandidateHosts.length) {
            connectCandidateHosts = null;
            connectPendingDeviceId = null;
            connectPendingName = null;
            main.post(() -> {
                for (Listener l : listeners) l.onError("connect: no reachable host");
            });
            return;
        }
        String host = connectCandidateHosts[connectCandidateIndex++];
        connect(connectPendingDeviceId, host, connectPendingPort);
    }

    /* ---------------------------------------------------------------- poller */

    /** Start the background state poller (if not already running). */
    private synchronized void startPoller() {
        if (pollerRunning) return;
        pollerRunning = true;
        pollerThread = new Thread(() -> {
            while (pollerRunning) {
                try {
                    pollStateAndDispatch();
                } catch (Exception e) {
                    Log.d(TAG, "poller poll failed", e);
                    // Transport failure: tear down and self-heal via reconnect.
                    main.post(() -> {
                        if (!pollerRunning || expectingClose || connectedHost == null) return;
                        stopPoller();
                        disconnectInner();
                        connectedHost = null;
                        connectedDeviceId = null;
                        bearerToken = null;
                        for (Listener l : listeners) l.onDisconnected();
                        scheduleReconnect();
                    });
                    return;
                }
                long interval = (lastState != null && lastState.isPlaying)
                        ? POLL_INTERVAL_PLAYING_MS : POLL_INTERVAL_PAUSED_MS;
                long end = System.currentTimeMillis() + interval;
                while (pollerRunning && System.currentTimeMillis() < end) {
                    try { Thread.sleep(200); } catch (InterruptedException e) { return; }
                }
            }
        }, "ConnectPoller");
        pollerThread.start();
    }

    /** Stop the background state poller. Idempotent. */
    private synchronized void stopPoller() {
        pollerRunning = false;
        if (pollerThread != null) {
            pollerThread.interrupt();
            pollerThread = null;
        }
    }

    /**
     * Perform one full state poll (song, volume, repeat-mode, shuffle) and dispatch any changes
     * to listeners on the main thread. Used by both the poller loop and {@link #sendSnapshot()}.
     */
    private PlayerState pollStateAndDispatch() throws Exception {
        String base = String.format("http://%s:%d/api/v1", connectedHost, connectedPort);

        // Each field is fetched with httpGet, which throws on transport failure
        // (refused connection, timeout, non-2xx). A dead endpoint therefore propagates
        // out of pollStateAndDispatch instead of being silently swallowed: the poller
        // loop turns it into disconnect + onDisconnected + scheduleReconnect so the
        // transport self-heals via reconnect. JSON parsing stays lenient — a host may
        // return plain text or primitives for some endpoints, handled below.
        PlayerState.Song song = null;
        boolean isPlaying = false;
        int position = 0;
        String songBody = httpGet(base + "/song");
        JSONObject songJson = parseJsonLenient(songBody);
        if (songJson != null) {
            song = parseSong(songJson);
            isPlaying = songJson.optBoolean("isPlaying", false);
            position = songJson.optInt("position", 0);
        }

        int volume = 100;
        boolean muted = false;
        String volBody = httpGet(base + "/volume");
        JSONObject volJson = parseJsonLenient(volBody);
        if (volJson != null) {
            volume = volJson.optInt("volume", 100);
            muted = volJson.optBoolean("muted", false);
        } else {
            // Fallback: primitive number response.
            try { volume = Integer.parseInt(volBody.trim()); } catch (NumberFormatException ignored) {}
        }

        String repeat = "NONE";
        String repBody = httpGet(base + "/repeat-mode");
        JSONObject repJson = parseJsonLenient(repBody);
        if (repJson != null) {
            repeat = repJson.optString("mode", "NONE");
        } else {
            repeat = repBody.trim();
        }

        boolean shuffle = false;
        String shufBody = httpGet(base + "/shuffle");
        JSONObject shufJson = parseJsonLenient(shufBody);
        if (shufJson != null) {
            shuffle = shufJson.optBoolean("enabled", false);
        } else {
            shuffle = Boolean.parseBoolean(shufBody.trim());
        }

        PlayerState state = new PlayerState();
        state.song = song;
        state.isPlaying = isPlaying;
        state.position = position;
        state.volume = volume;
        state.muted = muted;
        state.repeat = repeat;
        state.shuffle = shuffle;

        currentRepeatMode = repeat;
        dispatchStateChanges(state);
        lastState = state;
        return state;
    }

    /** sendSnapshot(): trigger an immediate state poll + dispatch. */
    public void sendSnapshot() {
        new Thread(() -> {
            try {
                pollStateAndDispatch();
            } catch (Exception e) {
                Log.e(TAG, "sendSnapshot failed", e);
                handleTransportFailure(e);
            }
        }, "ConnectSnapshot").start();
    }

    /**
     * Compare the newly polled state against the last state and dispatch per-field change
     * events plus the full state to listeners on the main thread.
     */
    private void dispatchStateChanges(PlayerState now) {
        PlayerState prev = lastState;
        boolean fullChanged = (prev == null)
                || !sameSong(prev.song, now.song)
                || prev.isPlaying != now.isPlaying
                || prev.position != now.position
                || prev.volume != now.volume
                || prev.muted != now.muted
                || !eq(prev.repeat, now.repeat)
                || prev.shuffle != now.shuffle;

        main.post(() -> {
            if (fullChanged) {
                for (Listener l : listeners) l.onState(now);
            }
            if (prev == null || prev.position != now.position) {
                for (Listener l : listeners) l.onPositionChanged(now.position);
            }
            if (prev == null || prev.volume != now.volume || prev.muted != now.muted) {
                for (Listener l : listeners) l.onVolumeChanged(now.volume, now.muted);
            }
            if (prev == null || !eq(prev.repeat, now.repeat)) {
                for (Listener l : listeners) l.onRepeatChanged(now.repeat);
            }
            if (prev == null || prev.shuffle != now.shuffle) {
                for (Listener l : listeners) l.onShuffleChanged(now.shuffle);
            }
            if (prev == null || !sameSong(prev.song, now.song)) {
                for (Listener l : listeners) l.onVideoChanged(now.song);
            }
        });
    }

    private static boolean sameSong(PlayerState.Song a, PlayerState.Song b) {
        if (a == null && b == null) return true;
        if (a == null || b == null) return false;
        return eq(a.videoId, b.videoId)
                && eq(a.title, b.title)
                && eq(a.artist, b.artist)
                && eq(a.thumbnail, b.thumbnail)
                && eq(a.duration, b.duration);
    }

    private static boolean eq(Object a, Object b) {
        if (a == null && b == null) return true;
        if (a == null || b == null) return false;
        return a.equals(b);
    }

    /* ---------------------------------------------------------------- commands (HTTP) */

    public void sendPlay() { postCommand("play", null); }
    public void sendPause() { postCommand("pause", null); }
    public void sendTogglePlay() { postCommand("toggle-play", null); }
    public void sendNext() { postCommand("next", null); }
    public void sendPrevious() { postCommand("previous", null); }
    public void sendMuteUnmute() { postCommand("toggle-mute", null); }
    public void sendSeek(int seconds) { postCommand("seek-to", arg("seconds", seconds)); }
    public void sendVolume(int volume) { postCommand("volume", arg("volume", volume)); }
    public void sendLike() { postCommand("like", null); }
    public void sendDislike() { postCommand("dislike", null); }
    public void sendAddToQueue(String videoId) {
        try {
            postCommand("queue", arg("videoId", videoId).put("insertPosition", "INSERT_AT_END"));
        } catch (org.json.JSONException ignored) {}
    }
    public void sendRemoveFromQueue(int index) { deleteCommand("queue/" + index); }
    public void sendMoveInQueue(int from, int to) {
        patchCommand("queue/" + from, arg("toIndex", to));
    }
    public void sendSetQueueIndex(int index) { patchCommand("queue", arg("index", index)); }
    public void sendClearQueue() { deleteCommand("queue"); }
    public void sendSearch(String query) { postCommand("search", arg("query", query)); }

    /**
     * Repeat with cycling. Track current mode from polled state; cycle is NONE->ALL->ONE.
     * iterations = (targetIdx - curIdx + 3) % 3; skip if 0. POST /api/v1/switch-repeat {iteration}.
     */
    public void sendRepeat(String mode) {
        if (mode == null) return;
        new Thread(() -> {
            try {
                String[] order = {"NONE", "ALL", "ONE"};
                int curIdx = -1, targetIdx = -1;
                for (int i = 0; i < 3; i++) {
                    if (order[i].equals(currentRepeatMode)) curIdx = i;
                    if (order[i].equals(mode)) targetIdx = i;
                }
                if (targetIdx < 0) return;
                if (curIdx < 0) curIdx = 0;
                int iterations = (targetIdx - curIdx + 3) % 3;
                if (iterations == 0) return;
                postCommand("switch-repeat", arg("iteration", iterations));
            } catch (Exception e) {
                Log.e(TAG, "sendRepeat failed", e);
                handleTransportFailure(e);
            }
        }, "ConnectRepeat").start();
    }

    /** One-shot shuffle. POST /api/v1/shuffle {enabled}. */
    public void sendShuffle(boolean enabled) {
        postCommand("shuffle", arg("enabled", enabled));
    }

    /* ---------------------------------------------------------------- HTTP transport */

    private void checkStillConnecting(String host) throws IOException {
        synchronized (ConnectManager.this) {
            if (connectedHost == null || !connectedHost.equals(host) || expectingClose) {
                throw new IOException("connect superseded or cancelled");
            }
        }
    }

    private void handleTransportFailure(Exception e) {
        main.post(() -> {
            if (expectingClose || connectedHost == null) return;
            stopPoller();
            disconnectInner();
            connectedHost = null;
            connectedDeviceId = null;
            bearerToken = null;
            for (Listener l : listeners) l.onDisconnected();
            scheduleReconnect();
        });
    }

    /**
     * Fire-and-forget POST command with a JSON body. Runs on a background thread.
     */
    private void postCommand(String endpoint, JSONObject body) {
        new Thread(() -> {
            try {
                String base = String.format("http://%s:%d/api/v1", connectedHost, connectedPort);
                httpRequest("POST", base + "/" + endpoint, body);
            } catch (Exception ex) {
                Log.e(TAG, "POST " + endpoint + " failed", ex);
                handleTransportFailure(ex);
            }
        }, "ConnectCommand").start();
    }

    /** Fire-and-forget DELETE command. Runs on a background thread. */
    private void deleteCommand(String endpoint) {
        new Thread(() -> {
            try {
                String base = String.format("http://%s:%d/api/v1", connectedHost, connectedPort);
                httpRequest("DELETE", base + "/" + endpoint, null);
            } catch (Exception ex) {
                Log.e(TAG, "DELETE " + endpoint + " failed", ex);
                handleTransportFailure(ex);
            }
        }, "ConnectCommand").start();
    }

    /** Fire-and-forget PATCH command with a JSON body. Runs on a background thread. */
    private void patchCommand(String endpoint, JSONObject body) {
        new Thread(() -> {
            try {
                String base = String.format("http://%s:%d/api/v1", connectedHost, connectedPort);
                httpRequest("PATCH", base + "/" + endpoint, body);
            } catch (Exception ex) {
                Log.e(TAG, "PATCH " + endpoint + " failed", ex);
                handleTransportFailure(ex);
            }
        }, "ConnectCommand").start();
    }

    /**
     * Perform an authenticated HTTP request and return the response body as a string.
     * Throws on non-2xx status or transport error.
     */
    private String httpRequest(String method, String urlStr, JSONObject body) throws Exception {
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(HTTP_CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(HTTP_READ_TIMEOUT_MS);
        conn.setRequestMethod(method);
        conn.setRequestProperty("Accept", "application/json");
        if (bearerToken != null) {
            conn.setRequestProperty("Authorization", "Bearer " + bearerToken);
        }
        boolean hasBody = body != null
                && ("POST".equals(method) || "PATCH".equals(method) || "PUT".equals(method));
        if (hasBody) {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
            conn.setRequestProperty("Content-Length", String.valueOf(bytes.length));
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }
        }
        int responseCode = conn.getResponseCode();
        String bodyText = readResponse(conn);
        try { conn.disconnect(); } catch (Exception ignored) {}
        if (responseCode < 200 || responseCode >= 300) {
            throw new IOException("HTTP " + responseCode + ": " + bodyText);
        }
        return bodyText;
    }

    private String httpGet(String urlStr) throws Exception {
        return httpRequest("GET", urlStr, null);
    }

    private String readResponse(HttpURLConnection conn) throws IOException {
        InputStream in;
        try {
            in = conn.getInputStream();
        } catch (IOException e) {
            in = conn.getErrorStream();
        }
        if (in == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            char[] buf = new char[1024];
            int n;
            while ((n = r.read(buf)) > 0) sb.append(buf, 0, n);
        }
        return sb.toString();
    }

    /**
     * Authenticate with the desktop: {@code POST /auth/{clientId}}. Returns the bearer token
     * from the response body. Works with authStrategy NONE; with AUTH_AT_FIRST the desktop
     * shows an allow dialog once, then the client is authorized.
     */
    private String authenticate(String clientId) throws Exception {
        // Auth is root-level on the Pear Desktop api-server: POST /auth/{clientId}
        // (NOT /api/v1/auth/{clientId} — that path 404s and connect() never authenticates).
        String base = String.format("http://%s:%d", connectedHost, connectedPort);
        String body = httpRequest("POST", base + "/auth/" + clientId, null);
        // Response is the bearer token (plain string). Trim whitespace/quotes defensively.
        String token = body.trim();
        if (token.startsWith("\"") && token.endsWith("\"") && token.length() >= 2) {
            token = token.substring(1, token.length() - 1);
        }
        if (token.isEmpty()) {
            throw new IOException("empty auth token");
        }
        return token;
    }

    /* ---------------------------------------------------------------- JSON helpers */

    private JSONObject parseJsonLenient(String text) {
        if (text == null) return null;
        String t = text.trim();
        if (t.isEmpty()) return null;
        try {
            return new JSONObject(t);
        } catch (Exception e) {
            return null;
        }
    }

    private static JSONObject arg(String k, Object v) {
        try { return new JSONObject().put(k, v); } catch (Exception e) { return new JSONObject(); }
    }

    private PlayerState.Song parseSong(JSONObject p) {
        if (p == null) return null;
        PlayerState.Song s = new PlayerState.Song();
        s.videoId = p.optString("videoId", null);
        s.title = p.optString("title", null);
        s.artist = p.optString("artist", null);
        s.thumbnail = p.optString("thumbnail", null);
        s.duration = p.optInt("duration", -1) < 0 ? null : p.optInt("duration");
        return s;
    }

    /* ---------------------------------------------------------------- reconnect */

    /** Start the reconnect loop if not already running. Idempotent. */
    private void scheduleReconnect() {
        if (!isEnabled()) return;
        if (!hasLastDevice()) return;
        if (reconnecting) return;
        reconnecting = true;
        reconnectAttempt = 0;
        attemptReconnect();
    }

    private void attemptReconnect() {
        if (!reconnecting) return;
        if (!isEnabled()) { reconnecting = false; reconnectNextRetryMillis = 0L; stopReconnectCountdown(); return; }
        if (connectedHost != null) { reconnecting = false; reconnectNextRetryMillis = 0L; stopReconnectCountdown(); return; }
        LastDevice ld = getLastDevice();
        if (ld == null) { reconnecting = false; reconnectNextRetryMillis = 0L; stopReconnectCountdown(); return; }

        connect(ld.deviceId, ld.host, ld.port);
        // connect() calls stopReconnect() which clears the flag; re-arm it so
        // the scheduled retry continues if the connection hasn't succeeded yet.
        reconnecting = true;

        long delay = Math.min(RECONNECT_BASE_MS * (1L << reconnectAttempt), RECONNECT_MAX_MS);
        delay += new Random().nextInt(RECONNECT_JITTER_MS + 1);
        reconnectAttempt++;
        reconnectNextRetryMillis = System.currentTimeMillis() + delay;
        main.postDelayed(() -> attemptReconnect(), delay);
        startReconnectCountdown();
    }

    /** Stop the reconnect loop. Idempotent. */
    private void stopReconnect() {
        reconnecting = false;
        reconnectAttempt = 0;
        reconnectNextRetryMillis = 0L;
        stopReconnectCountdown();
    }

    /** Post onReconnecting each second while a retry delay is pending. Idempotent. */
    private void startReconnectCountdown() {
        stopReconnectCountdown();
        reconnectCountdown = new Runnable() {
            @Override public void run() {
                long remaining = reconnectNextRetryMillis - System.currentTimeMillis();
                int seconds = remaining > 0 ? (int) ((remaining + 999) / 1000) : 0;
                if (seconds > 0) {
                    final int secs = seconds;
                    main.post(() -> {
                        for (Listener l : listeners) l.onReconnecting(secs);
                    });
                    main.postDelayed(this, 1000);
                }
            }
        };
        main.post(reconnectCountdown);
    }

    private void stopReconnectCountdown() {
        if (reconnectCountdown != null) {
            main.removeCallbacks(reconnectCountdown);
            reconnectCountdown = null;
        }
    }

    /* ---------------------------------------------------------------- discovery */

    /** Start UDP discovery. Callbacks fire on the main thread. No-op when disabled. */
    public synchronized void startDiscovery() {
        if (!isEnabled()) return;
        if (discovering) return;
        discovering = true;
        new Thread(() -> {
            DatagramSocket s = null;
            try {
                s = new DatagramSocket(DISCOVER_PORT);
                s.setBroadcast(true);
                s.setSoTimeout(1000);
                discoverSocket = s;
                WifiManager wifi =
                        (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
                if (wifi != null) {
                    multicastLock = wifi.createMulticastLock("ConnectDiscovery");
                    multicastLock.setReferenceCounted(true);
                    multicastLock.acquire();
                }
                byte[] buf = new byte[8192];
                while (discovering) {
                    DatagramPacket p = new DatagramPacket(buf, buf.length);
                    try {
                        s.receive(p);
                    } catch (SocketTimeoutException e) {
                        continue;
                    }
                    try {
                        String text = new String(p.getData(), 0, p.getLength(),
                                StandardCharsets.UTF_8);
                        JSONObject o = new JSONObject(text);
                        if (!"connect-announce".equals(o.optString("type"))) continue;
                        if (o.optInt("version", 0) != 1) continue;
                        String deviceId = o.optString("deviceId");
                        String name = o.optString("name", "Pear Desktop");
                        int port = o.optInt("port", DEFAULT_PORT);
                        String packetSource = p.getAddress().getHostAddress();
                        JSONArray hostsArray = o.optJSONArray("hosts");
                        String announcedHost = o.optString("host", null);

                        // Candidate connect addresses, in order: the packet source IP
                        // (proven reachable: the UDP announce arrived from it), then each
                        // host from the announce's `hosts` array, then the single `host`
                        // field as a last resort. Duplicates are skipped.
                        List<String> candidates = new ArrayList<>();
                        addConnectCandidate(candidates, packetSource);
                        if (hostsArray != null) {
                            for (int i = 0; i < hostsArray.length(); i++) {
                                addConnectCandidate(candidates, hostsArray.optString(i, null));
                            }
                        }
                        addConnectCandidate(candidates, announcedHost);
                        String[] connectCandidates = candidates.toArray(new String[0]);

                        main.post(() -> {
                            for (Listener l : listeners)
                                    l.onDeviceFound(deviceId, name, connectCandidates[0], port);
                            // Auto-connect to the saved device when it is discovered on the LAN,
                            // unless a user disconnect is pending (expectingClose) or we already
                            // have an active connection. A stale reconnect loop must not block
                            // reconnection when the device's host:port changed (e.g. new DHCP
                            // IP): always refresh the saved host/port, stop any pending reconnect,
                            // and try each candidate address until one connects.
                            if (isEnabled() && !expectingClose && connectedHost == null) {
                                LastDevice ld = getLastDevice();
                                if (ld != null && ld.deviceId.equals(deviceId)) {
                                    stopReconnect();
                                    connectCandidateHosts = connectCandidates;
                                    connectCandidateIndex = 0;
                                    connectPendingDeviceId = deviceId;
                                    connectPendingName = name;
                                    connectPendingPort = port;
                                    attemptNextConnectCandidate();
                                }
                            }
                        });
                    } catch (Exception e) {
                        Log.w(TAG, "malformed discovery packet", e);
                        continue;
                    }
                }
            } catch (java.net.BindException e) {
                Log.e(TAG, "discovery port " + DISCOVER_PORT + " already bound; discovery disabled", e);
                if (multicastLock != null) { multicastLock.release(); multicastLock = null; }
                return;
            } catch (Exception e) {
                Log.e(TAG, "discovery failed", e);
                main.post(() -> {
                    for (Listener l : listeners) l.onError("discovery: " + e.getMessage());
                });
            } finally {
                if (s != null) s.close();
                discoverSocket = null;
                if (multicastLock != null) { multicastLock.release(); multicastLock = null; }
            }
        }, "ConnectDiscovery").start();
    }

    public synchronized void stopDiscovery() {
        discovering = false;
        DatagramSocket s = discoverSocket;
        if (s != null) { s.close(); discoverSocket = null; }
        if (multicastLock != null) { multicastLock.release(); multicastLock = null; }
    }
}