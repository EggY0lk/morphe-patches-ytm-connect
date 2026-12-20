package app.morphe.ytmconnect.extension.connect;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import android.media.session.MediaController;
import android.media.session.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;

/**
 * YouTube Music Connect remote control UI.
 * <p>
 * Lists discovered Pear Desktop hosts, connects to one, and forwards playback / queue / volume
 * commands over the shared HTTP api-client. Renders playback state polled from the host.
 * <p>
 * The entire UI is built in Java code so the activity has no dependency on layout resources or
 * the (absent) R class. All strings are hardcoded here.
 */
public class ConnectActivity extends Activity implements ConnectManager.Listener {

    private static final String TAG = "ConnectActivity";

    private ConnectManager manager;
    private List<String> deviceIds = new ArrayList<>();
    private List<String> deviceNames = new ArrayList<>();
    private List<String> deviceHosts = new ArrayList<>();
    private List<Integer> devicePorts = new ArrayList<>();
    private ArrayAdapter<String> adapter;

    private TextView statusView;
    private TextView deviceNameView;
    private TextView nowPlayingView;
    private Button scanButton;
    private Button connectButton;
    private Button forgetButton;
    private Button prevButton, playButton, nextButton, muteButton;
    private SeekBar volumeBar;
    private TextView volumeView;

    private CheckBox connectEnabled;
    private EditText connectHost, connectPort;
    private Button connectManually;

    private ListView devicesList;

    /** MediaController connected to YouTube Music's MediaSession (true sync). */
    private MediaController mediaController;

    private final Handler main = new Handler(Looper.getMainLooper());

    /** Last videoId synced to phone's YouTube Music, to avoid re-loading the same video. */
    private String lastSyncedVideoId = null;

    /** Request code for the Android 13+ post-notifications permission. */
    private static final int REQUEST_NOTIFICATION_PERMISSION = 1001;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // ---- Build the UI entirely in code (no layout resource, no R class) ----
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(16, 16, 16, 16);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(root);
        setContentView(scroll);

        TextView titleView = new TextView(this);
        titleView.setText("YT Music Connect");
        titleView.setTextSize(20f);
        titleView.setTypeface(null, android.graphics.Typeface.BOLD);
        root.addView(titleView);

        statusView = new TextView(this);
        statusView.setText("Disconnected");
        root.addView(statusView);

        deviceNameView = new TextView(this);
        deviceNameView.setVisibility(View.GONE);
        root.addView(deviceNameView);

        nowPlayingView = new TextView(this);
        nowPlayingView.setText("No song");
        root.addView(nowPlayingView);

        scanButton = new Button(this);
        scanButton.setText("Discover players");
        root.addView(scanButton);

        devicesList = new ListView(this);
        devicesList.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, deviceNames);
        devicesList.setAdapter(adapter);
        devicesList.setOnItemClickListener((parent, view, position, id) -> select(position));
        root.addView(devicesList);

        connectButton = new Button(this);
        connectButton.setText("Connect");
        root.addView(connectButton);

        forgetButton = new Button(this);
        forgetButton.setText("Forget device");
        forgetButton.setVisibility(View.GONE);
        root.addView(forgetButton);

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        prevButton = new Button(this);
        prevButton.setText("Prev");
        playButton = new Button(this);
        playButton.setText("Play");
        nextButton = new Button(this);
        nextButton.setText("Next");
        muteButton = new Button(this);
        muteButton.setText("Mute");
        controls.addView(prevButton);
        controls.addView(playButton);
        controls.addView(nextButton);
        controls.addView(muteButton);
        root.addView(controls);

        volumeBar = new SeekBar(this);
        volumeBar.setMax(100);
        volumeView = new TextView(this);
        volumeView.setText("0");
        LinearLayout volRow = new LinearLayout(this);
        volRow.setOrientation(LinearLayout.HORIZONTAL);
        volRow.addView(volumeBar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        volRow.addView(volumeView);
        root.addView(volRow);

        connectEnabled = new CheckBox(this);
        connectEnabled.setText("Enable YouTube Music Connect");
        root.addView(connectEnabled);

        connectHost = new EditText(this);
        connectHost.setHint("Host");
        connectPort = new EditText(this);
        connectPort.setHint("Port");
        connectManually = new Button(this);
        connectManually.setText("Connect manually");
        LinearLayout manualRow = new LinearLayout(this);
        manualRow.setOrientation(LinearLayout.HORIZONTAL);
        manualRow.addView(connectHost, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        manualRow.addView(connectPort, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        manualRow.addView(connectManually);
        root.addView(manualRow);

        manager = ConnectManagerHolder.get(getApplication());
        manager.addListener(this);

        connectEnabled.setChecked(manager.isEnabled());
        // Attach after setChecked() so the initial state does not trigger connect/service starts.
        connectEnabled.setOnCheckedChangeListener((buttonView, isChecked) -> {
            manager.setEnabled(isChecked);
            if (isChecked) {
                if (manager.hasLastDevice()) {
                    try {
                        ConnectForegroundService.start(this);
                    } catch (Exception e) {
                        // Android 12+: starting a foreground service may be restricted here.
                    }
                    manager.connectLastDevice();
                }
            } else {
                try {
                    ConnectForegroundService.stop(this);
                } catch (Exception e) {
                    // ignore: service may not be running
                }
            }
        });

        connectHost.setText(manager.getSavedHost() != null ? manager.getSavedHost() : "");
        connectPort.setText(String.valueOf(manager.getSavedPort()));

        connectManually.setOnClickListener(v -> {
            String host = connectHost.getText().toString().trim();
            int port;
            try {
                port = Integer.parseInt(connectPort.getText().toString().trim());
            } catch (NumberFormatException e) {
                port = manager.getSavedPort(); // DEFAULT_PORT (26538) when nothing saved
            }
            manager.setHostPort(host, port);
            manager.connect(host, port);
        });

        scanButton.setOnClickListener(v -> {
            deviceIds.clear();
            deviceNames.clear();
            deviceHosts.clear();
            devicePorts.clear();
            adapter.notifyDataSetChanged();
            statusView.setText("Discovering players…");
            manager.startDiscovery();
        });

        connectButton.setOnClickListener(v -> {
            if (manager.connectedHost() != null) {
                manager.disconnect();
                try {
                    ConnectForegroundService.stop(this);
                } catch (Exception e) {
                    // ignore: service may not be running
                }
            } else {
                int pos = devicesList.getCheckedItemPosition();
                if (pos >= 0) connect(pos);
            }
        });

        prevButton.setOnClickListener(v -> {
            manager.sendPrevious();
            if (mediaController != null) mediaController.getTransportControls().skipToPrevious();
        });
        playButton.setOnClickListener(v -> {
            manager.sendTogglePlay();
            if (mediaController != null) mediaController.getTransportControls().play();
        });
        nextButton.setOnClickListener(v -> {
            manager.sendNext();
            if (mediaController != null) mediaController.getTransportControls().skipToNext();
        });
        muteButton.setOnClickListener(v -> manager.sendMuteUnmute());

        volumeBar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                volumeView.setText(String.valueOf(progress));
                if (fromUser) manager.sendVolume(progress);
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
            }
        });

        // Auto-connect to the saved device and keep the socket alive via the foreground service.
        if (manager.isEnabled() && manager.hasLastDevice()) {
            manager.connectLastDevice();
            try {
                ConnectForegroundService.start(this);
            } catch (Exception e) {
                // Android 12+: starting a foreground service may be restricted here.
            }
        }

        refreshUI();
    }

    @Override
    protected void onStart() {
        super.onStart();
        refreshUI();
    }

    @Override
    protected void onStop() {
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (manager != null) manager.removeListener(this);
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        // Notification permission: granted or denied, nothing to change here.
    }

    private void select(int position) {
        devicesList.setItemChecked(position, true);
        connectButton.setEnabled(true);
        connectButton.setText(position >= 0 ? "Connecting…" : "Connect");
    }

    private void connect(int position) {
        manager.connect(
                deviceIds.get(position),
                deviceHosts.get(position),
                devicePorts.get(position));
    }

    private void refreshUI() {
        boolean connected = manager.connectedHost() != null;
        connectButton.setText(connected ? "Disconnect" : "Connect");
        playButton.setEnabled(connected);
        prevButton.setEnabled(connected);
        nextButton.setEnabled(connected);
        muteButton.setEnabled(connected);
        volumeBar.setEnabled(connected);
        if (!connected && !manager.isReconnecting()) statusView.setText("Disconnected");
        refreshSavedDeviceUI();
    }

    /** Show/hide the saved device name and the "Forget device" button. */
    private void refreshSavedDeviceUI() {
        ConnectManager.LastDevice ld = manager.getLastDevice();
        boolean have = ld != null;
        forgetButton.setVisibility(have ? View.VISIBLE : View.GONE);
        if (have && ld.name != null && !ld.name.isEmpty()) {
            deviceNameView.setText("Device: " + ld.name);
            deviceNameView.setVisibility(View.VISIBLE);
        } else {
            deviceNameView.setVisibility(View.GONE);
        }
    }

    // ---- ConnectManager.Listener ----

    @Override
    public void onDeviceFound(String deviceId, String name, String host, int port) {
        int idx = deviceIds.indexOf(deviceId);
        if (idx >= 0) {
            // Pear Desktop re-announces every few seconds: update the existing entry
            // (host/port/name may have changed) instead of adding a duplicate.
            deviceNames.set(idx, name);
            deviceHosts.set(idx, host);
            devicePorts.set(idx, port);
        } else {
            deviceIds.add(deviceId);
            deviceNames.add(name);
            deviceHosts.add(host);
            devicePorts.add(port);
        }
        adapter.notifyDataSetChanged();
        statusView.setText("Found " + deviceNames.size() + " player(s)");
    }

    @Override
    public void onDeviceLost(String deviceId) {
        int idx = deviceIds.indexOf(deviceId);
        if (idx >= 0) {
            deviceIds.remove(idx);
            deviceNames.remove(idx);
            deviceHosts.remove(idx);
            devicePorts.remove(idx);
            adapter.notifyDataSetChanged();
        }
    }

    @Override
    public void onConnecting(String host) {
        statusView.setText("Connecting to " + host + "…");
        connectButton.setEnabled(false);
    }

    @Override
    public void onConnected(String deviceId) {
        statusView.setText("Connected");
        refreshUI();
        // Connect to YouTube Music's MediaSession for true sync
        connectToYtMusicSession();
    }

    @Override
    public void onDisconnected() {
        lastSyncedVideoId = null;
        statusView.setText("Disconnected");
        refreshUI();
        // Release MediaController
        if (mediaController != null) {
            mediaController.unregisterCallback(callback);
            mediaController = null;
        }
    }

    @Override
    public void onReconnecting(int secondsRemaining) {
        statusView.setText("Reconnecting in " + secondsRemaining + "s");
    }

    @Override
    public void onError(String message) {
        statusView.setText(message);
    }

    @Override
    public void onState(ConnectManager.PlayerState state) {
        main.post(() -> {
            StringBuilder sb = new StringBuilder();
            if (state.song != null && state.song.title != null) {
                sb.append(state.song.title);
                if (state.song.artist != null) sb.append(" — ").append(state.song.artist);
            } else {
                sb.append("No song");
            }
            nowPlayingView.setText(sb);
            statusView.setText(state.isPlaying ? "Playing" : "Paused");
            volumeBar.setProgress(state.volume);
            volumeView.setText(String.valueOf(state.volume));
            playButton.setText(state.isPlaying ? "Pause" : "Play");
            refreshUI();
        });
    }

    @Override
    public void onPositionChanged(int position) {
        // optional: update a progress seekbar
    }

    @Override
    public void onVolumeChanged(int volume, boolean muted) {
        volumeBar.setProgress(volume);
        volumeView.setText(String.valueOf(volume));
        muteButton.setText(muted ? "Unmute" : "Mute");
    }

    @Override
    public void onRepeatChanged(String mode) {
    }

    @Override
    public void onShuffleChanged(boolean enabled) {
    }

    @Override
    public void onVideoChanged(ConnectManager.PlayerState.Song song) {
        if (song != null && song.videoId != null && !song.videoId.equals(lastSyncedVideoId)) {
            lastSyncedVideoId = song.videoId;
            // Load the same video on the phone's YouTube Music (true sync, no web link).
            if (mediaController != null) {
                mediaController.getTransportControls().playFromMediaId(song.videoId, null);
            } else {
                // MediaController not ready yet, try to connect
                connectToYtMusicSession();
                if (mediaController != null) {
                    mediaController.getTransportControls().playFromMediaId(song.videoId, null);
                }
            }
        }
    }

    private final MediaController.Callback callback = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            if (state == null) return;
            main.post(() -> {
                playButton.setText(state.getState() == PlaybackState.STATE_PLAYING ? "Pause" : "Play");
                statusView.setText(state.getState() == PlaybackState.STATE_PLAYING ? "Playing" : "Paused");
            });
        }

        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            if (metadata == null) return;
            main.post(() -> {
                String title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
                String artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST);
                StringBuilder sb = new StringBuilder();
                if (title != null) sb.append(title);
                if (artist != null) sb.append(" — ").append(artist);
                if (sb.length() == 0) sb.append("No song");
                nowPlayingView.setText(sb);
            });
        }
    };

    /** Connect to YouTube Music's MediaSession using MediaSessionManager. */
    private void connectToYtMusicSession() {
        MediaSessionManager msm = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
        if (msm == null) return;

        // Try existing sessions first
        try {
            java.lang.reflect.Method getActiveSessions =
                    MediaSessionManager.class.getMethod("getActiveSessions");
            java.util.List<?> sessions = (java.util.List<?>) getActiveSessions.invoke(msm);
            for (Object info : sessions) {
                String pkg = (String) info.getClass().getMethod("getPackageName").invoke(info);
                if ("com.google.android.apps.youtube.music".equals(pkg)) {
                    java.lang.reflect.Method getSessionToken =
                            info.getClass().getMethod("getSessionToken");
                    MediaSession.Token token =
                            (MediaSession.Token) getSessionToken.invoke(info);
                    mediaController = new MediaController(this, token);
                    mediaController.registerCallback(callback, main);
                    PlaybackState ps = mediaController.getPlaybackState();
                    if (ps != null) {
                        main.post(() -> {
                            playButton.setText(ps.getState() == PlaybackState.STATE_PLAYING ? "Pause" : "Play");
                            statusView.setText(ps.getState() == PlaybackState.STATE_PLAYING ? "Playing" : "Paused");
                        });
                    }
                    return; // Found it, no need to register listener
                }
            }
        } catch (Exception e) {
            android.util.Log.w(TAG, "getActiveSessions failed", e);
        }

        // Register listener for when YT Music's MediaSession becomes active
        try {
            java.lang.reflect.Method addListener =
                    MediaSessionManager.class.getMethod("addOnActiveSessionsChangedListener",
                            MediaSessionManager.OnActiveSessionsChangedListener.class,
                            android.content.ComponentName.class,
                            android.os.Handler.class);
            android.content.ComponentName cn = new android.content.ComponentName(this, ConnectActivity.class);
            addListener.invoke(msm, new MediaSessionManager.OnActiveSessionsChangedListener() {
                @Override
                public void onActiveSessionsChanged(java.util.List<MediaController> controllers) {
                    try {
                        for (MediaController controller : controllers) {
                            MediaSession.Token token = controller.getSessionToken();
                            if (token != null && "com.google.android.apps.youtube.music".equals(token.getPackageName())) {
                                mediaController = new MediaController(this, token);
                                mediaController.registerCallback(callback, main);
                                PlaybackState ps = mediaController.getPlaybackState();
                                if (ps != null) {
                                    main.post(() -> {
                                        playButton.setText(ps.getState() == PlaybackState.STATE_PLAYING ? "Pause" : "Play");
                                        statusView.setText(ps.getState() == PlaybackState.STATE_PLAYING ? "Playing" : "Paused");
                                    });
                                }
                                break;
                            }
                        }
                    } catch (Exception ex) {
                        android.util.Log.w(TAG, "Failed to get active sessions in listener", ex);
                    }
                }
            }, main);
        } catch (Exception e) {
            android.util.Log.w(TAG, "Failed to register active sessions listener", e);
        }
    }

    /** Holds a single ConnectManager instance bound to the application context. */
    public static class ConnectManagerHolder {
        private static ConnectManager instance;

        public static ConnectManager get(Context c) {
            if (instance == null) instance = new ConnectManager(c.getApplicationContext());
            return instance;
        }
    }

    /** Entry point called from the patched MusicActivity.onCreate. Starts LAN discovery. */
    public static void install(android.app.Activity activity) {
        ConnectManager manager = ConnectManagerHolder.get(activity.getApplicationContext());
        if (manager.isEnabled()) {
            if (manager.hasLastDevice()) {
                manager.connectLastDevice();
                try {
                    ConnectForegroundService.start(activity);
                } catch (Exception e) {
                    // Android 12+: starting a foreground service may be restricted here.
                }
            }
            manager.startDiscovery();
        }
        // Show floating button overlay on top of YouTube Music
        ConnectFloatingButtonService.start(activity);
    }
}