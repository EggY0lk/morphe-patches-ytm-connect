package app.morphe.patches.connect.fingerprints

import app.morphe.patcher.Fingerprint

/** Fingerprint for YouTube Music's ez.<init> (obfuscated MediaSession wrapper). */
val EzInitFingerprint = Fingerprint(
    definingClass = "Ldefpackage/ez;",
    name = "<init>",
    returnType = "V",
    parameters = listOf("Landroid/content/Context;", "Ljava/lang/String;"),
)

/** Fingerprint for YouTube Music's ez.a() - returns the ex callback wrapper.
 *  Hooked to register YT Music's MediaSession token with ConnectActivity. */
val EzAFingerprint = Fingerprint(
    name = "a",
    returnType = "Ldefpackage/ex;",
    parameters = emptyList(),
)

/** Fingerprint for YouTube Music's ez.getSessionToken() - returns the MediaSession.Token. */
val EzGetSessionTokenFingerprint = Fingerprint(
    definingClass = "Ldefpackage/ez;",
    name = "getSessionToken",
    returnType = "Landroid/media/session/MediaSession\$Token;",
    parameters = emptyList(),
)
