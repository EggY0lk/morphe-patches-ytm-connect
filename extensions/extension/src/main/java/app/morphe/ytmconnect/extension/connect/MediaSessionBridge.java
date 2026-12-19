package app.morphe.ytmconnect.extension.connect;

import android.content.Context;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;

import java.lang.ref.WeakReference;

/**
 * Bridge between YouTube Music's internal MediaSession and ConnectManager.
 * <p>
 * YouTube Music creates its MediaSession in {@code ez} constructor. We hook that constructor
 * (via ConnectPatch) to call {@link #onSessionCreated(MediaSession.SessionToken)}, which builds a
 * framework {@link android.media.session.MediaController} connected to YT Music's session.
 * Through that controller we can play/pause/seek/skip/volume and read playback state — true
 * Spotify Connect-style sync without opening web links or launching a second YT Music instance.
 * <p>
 * Uses the framework {@link android.media.session.MediaController} API (API 21+) so no androidx
 * dependency is required in the extension module.
 */
public class MediaSessionBridge {

    private static final String TAG = "MediaSessionBridge";

    private static android.media.session.MediaController controller;
    private static android.media.session.MediaSession.Token sessionToken;
    private static final Handler main = new Handler(Looper.getMainLooper());

    private static final android.media.session.MediaController.Callback callback =
            new android.media.session.MediaController.Callback() {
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
                public void onMetadataChanged(android.media.session.MediaMetadata metadata) {
                    if (metadata == null) return;
                    main.post(() -> {
                        if (listener != null) {
                            listener.onMetadata(metadata);
                        }
                    });
                }
            };

    public interface Listener {
        void onPlaybackState(android.media.session.PlaybackState state);
        void onMetadata(android.media.session.MediaMetadata metadata);
    }

    private static Listener listener;

    /** Called from patched ez constructor when YT Music creates its MediaSession. */
    public static void onSessionCreated(android.media.session.MediaSession.Token token) {
        stop();
        sessionToken = token;
        // Context is set separately via setContext(); the MediaController needs a Context.
    }

    /** Set the application context and create the MediaController if a session token is known. */
    public static void setContext(Context ctx) {
        if (sessionToken == null || controller != null) return;
        MediaSessionManager msm = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
        if (msm == null) return;
        msm.getMediaController(sessionToken, new MediaSessionManager.MediaControllerCallback() {
            @Override
            public void onMediaControllerConnected(MediaController controller) {
                MediaSessionBridge.controller = controller;
                controller.registerCallback(callback, main);
                android.media.session.PlaybackState ps = controller.getPlaybackState();
                if (ps != null && listener != null) listener.onPlaybackState(ps);
                android.media.session.MediaMetadata md = controller.getMetadata();
                if (md != null && listener != null) listener.onMetadata(md);
            }
        }, main);
    }

    public static void setListener(Listener l) {
        listener = l;
    }

    public static android.media.session.MediaController getController() {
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
        android.media.session.PlaybackState ps = controller.getPlaybackState();
        boolean playing = ps != null && ps.getState() == android.media.session.PlaybackState.STATE_PLAYING;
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
