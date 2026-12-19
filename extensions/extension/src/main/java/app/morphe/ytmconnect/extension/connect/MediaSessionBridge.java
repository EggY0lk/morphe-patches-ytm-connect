package app.morphe.ytmconnect.extension.connect;

import android.content.Context;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaControllerCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;

/**
 * Bridge between YouTube Music's internal MediaSession and ConnectManager.
 * <p>
 * YouTube Music creates its MediaSession in {@code ez} constructor. We hook that constructor
 * (via ConnectPatch) to call {@link #onSessionCreated(MediaSessionCompat.Token)}, which builds a
 * {@link MediaControllerCompat} connected to YT Music's session. Through that controller we can
 * play/pause/seek/skip/volume and read playback state — true Spotify Connect-style sync without
 * opening web links or launching a second YT Music instance.
 */
public class MediaSessionBridge {

    private static final String TAG = "MediaSessionBridge";

    private static MediaControllerCompat controller;
    private static MediaSessionCompat.Token sessionToken;
    private static final Handler main = new Handler(Looper.getMainLooper());

    private static final MediaControllerCompat.Callback callback =
            new MediaControllerCompat.Callback() {
                @Override
                public void onPlaybackStateChanged(PlaybackStateCompat state) {
                    if (state == null) return;
                    main.post(() -> {
                        if (listener != null) {
                            listener.onPlaybackState(state);
                        }
                    });
                }

                @Override
                public void onMetadataChanged(MediaMetadataCompat metadata) {
                    if (metadata == null) return;
                    main.post(() -> {
                        if (listener != null) {
                            listener.onMetadata(metadata);
                        }
                    });
                }
            };

    public interface Listener {
        void onPlaybackState(PlaybackStateCompat state);
        void onMetadata(MediaMetadataCompat metadata);
    }

    private static Listener listener;

    /** Called from patched ez constructor when YT Music creates its MediaSession. */
    public static void onSessionCreated(MediaSessionCompat.Token token) {
        stop();
        sessionToken = token;
        Context ctx = null;
        // Context is not available from the static hook; caller must set it via setContext.
        if (ctx == null) return;
        controller = new MediaControllerCompat(ctx, token);
        controller.registerCallback(callback, main);
        // Emit current state immediately
        PlaybackStateCompat ps = controller.getPlaybackState();
        if (ps != null && listener != null) listener.onPlaybackState(ps);
        MediaMetadataCompat md = controller.getMetadata();
        if (md != null && listener != null) listener.onMetadata(md);
    }

    /** Set the application context and (re)create the controller if a session token is known. */
    public static void setContext(Context ctx) {
        if (sessionToken != null && controller == null) {
            controller = new MediaControllerCompat(ctx, sessionToken);
            controller.registerCallback(callback, main);
            PlaybackStateCompat ps = controller.getPlaybackState();
            if (ps != null && listener != null) listener.onPlaybackState(ps);
            MediaMetadataCompat md = controller.getMetadata();
            if (md != null && listener != null) listener.onMetadata(md);
        }
    }

    public static void setListener(Listener l) {
        listener = l;
    }

    public static MediaControllerCompat getController() {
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
        PlaybackStateCompat ps = controller.getPlaybackState();
        boolean playing = ps != null && ps.getState() == PlaybackStateCompat.STATE_PLAYING;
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
        // Volume via MediaSession is limited; use AudioManager instead if needed.
        // For now, skip: Android media session volume control is device-dependent.
    }
}