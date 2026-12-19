package app.morphe.patches.connect.fingerprints

import app.morphe.patcher.Fingerprint

/** Fingerprint for YouTube Music's ez.<init> (obfuscated MediaSession wrapper).
 *  Hooked to register YT Music's MediaSession token with our MediaSessionBridge. */
val EzInitFingerprint = Fingerprint(
    definingClass = "Ldefpackage/ez;",
    name = "<init>",
    returnType = "V",
    parameters = listOf("Landroid/content/Context;", "Ljava/lang/String;"),
)

/** Fingerprint for YouTube Music's ez.a() - returns the ex callback wrapper.
 *  Hooked to register the MediaSessionCompat.Token with our MediaSessionBridge. */
val EzGetExFingerprint = Fingerprint(
    definingClass = "Ldefpackage/ez;",
    name = "a",
    returnType = "Ldefpackage/ex;",
    parameters = emptyList(),
)
