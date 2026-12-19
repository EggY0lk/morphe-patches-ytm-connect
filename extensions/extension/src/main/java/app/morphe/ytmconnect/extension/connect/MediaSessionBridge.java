package app.morphe.ytmconnect.extension.connect;

import android.content.ComponentName;
import android.content.Context;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;

/**
 * Bridge between YouTube Music's internal MediaSession and ConnectManager.
 * <p>
 * YouTube Music creates its MediaSession in {@code ez} constructor. We hook that constructor
 * (via ConnectPatch) to call {@link #onSessionCreated(MediaSession.Token)}, which builds a
 * framework {@link MediaController} connected to YT Music's session.
 * Through that controller we can play/pause/seek/skip/volume and read playback state — true
 * Spotify Connect-style sync without opening web links or launching a second YT Music instance.
 * <p>
 * Uses the framework {@link MediaController} API (API 21+) so no androidx dependency is required
 * in the extension module.
 */
public class MediaSessionBridge {

    private static final String TAG = "MediaSessionBridge";

    private static MediaController controller;
    private static MediaSession.Token sessionToken;
    private static final Handler main = new Handler(Looper.getMainLooper());

    private static final MediaController.Callback callback =
            new MediaController.Callback() {
                @Override
                public void onPlaybackStateChanged(PlaybackState state) {
                    if (state == null) return;
                    main.post(() -> {
                        if (listener != null) {
                            listener.onPlaybackState(state);
                        }
                    });
                }

                @Override
                public void onMetadataChanged(MediaSession.MediaMetadata metadata) {
                    if (metadata == null) return;
                    main.post(() -> {
                        if (listener != null) {
                            listener.onMetadata(metadata);
                        }
                    });
                }
            };

    public interface Listener {
        void onPlaybackState(PlaybackState state);
        void onMetadata(MediaSession.MediaMetadata metadata);
    }

    private static Listener listener;

    /** Called from patched ez constructor when YT Music creates its MediaSession. */
    public static void onSessionCreated(MediaSession.Token token) {
        stop();
        sessionToken = token;
    }

    /** Set the application context and create the MediaController if a session token is known. */
    public static void setContext(Context ctx) {
        if (sessionToken == null || controller != null) return;
        controller = new MediaController(ctx, sessionToken);
        controller.registerCallback(callback, main);
        PlaybackState ps = controller.getPlaybackState();
        if (ps != null && listener != null) listener.onPlaybackState(ps);
        MediaSession.MediaMetadata md = controller.getMetadata();
        if (md != null && listener != null) listener.onMetadata(md);
    }

    public static void setListener(Listener l) {
        listener = l;
    }

    public static MediaController getController() {
        return controller;
    }

    public static boolean isConnected() {
        return controller != null;
    }

    public static void stop() {
        if (controller != null) {
            controller.unregisterCallback(callback);
            controller = null;
        }
        sessionToken = null;
    }

    /** Load a specific video on the phone's YouTube Music. */
    public static void loadVideo(String videoId) {
        if (controller == null || videoId == null) return;
        controller.getTransportControls().playFromMediaId(videoId, null);
    }

    public static void play() {
        if (controller == null) return;
        controller.getTransportControls().play();
    }

    public static void pause() {
        if (controller == null) return;
        controller.getTransportControls().pause();
    }

    public static void togglePlay() {
        if (controller == null) return;
        PlaybackState ps = controller.getPlaybackState();
        boolean playing = ps != null && ps.getState() == PlaybackState.STATE_PLAYING;
        if (playing) pause(); else play();
    }

    public static void skipToNext() {
        if (controller == null) return;
        controller.getTransportControls().skipToNext();
    }

    public static void skipToPrevious() {
        if (controller == null) return;
        controller.getTransportControls().skipToPrevious();
    }

    public static void seekTo(long millis) {
        if (controller == null) return;
        controller.getTransportControls().seekTo(millis);
    }

    public static void setVolume(int volume) {
        // Volume via MediaSession is limited; skip for now.
    }
}
