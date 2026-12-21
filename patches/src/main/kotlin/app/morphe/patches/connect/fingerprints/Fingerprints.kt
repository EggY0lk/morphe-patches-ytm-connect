package app.morphe.patches.connect.fingerprints

import app.morphe.patcher.Fingerprint

/** Fingerprint for YouTube Music's MusicActivity.onCreate, used to hook ConnectActivity.install.
 * The morphe-patches-library jar does not expose app.morphe.patches.music.shared.MusicActivityOnCreateFingerprint,
 * so this is kept inline. */
val MusicActivityOnCreateFingerprint = Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/music/activities/MusicActivity;",
    name = "onCreate",
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
)

/** Fingerprint for YouTube Music's ez.g(Context, String): MediaSession — creates YT Music's MediaSession.
 * Hooked to register ez instance with ConnectActivity for true sync.
 * Using ez.g() instead of ez.<init>() because `this` is fully initialized in non-constructor methods,
 * avoiding the Dalvik verifier error: "register v1 has type Uninitialized This Reference: ez but expected Reference java.lang.Object". */
val EzGFingerprint = Fingerprint(
    name = "g",
    returnType = "Landroid/media/session/MediaSession;",
    parameters = listOf("Landroid/content/Context;", "Ljava/lang/String;"),
)
