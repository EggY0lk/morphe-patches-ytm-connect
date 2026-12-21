package app.morphe.patches.connect

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patches.connect.fingerprints.MusicActivityOnCreateFingerprint
import app.morphe.patches.connect.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC

private const val CONNECT_ACTIVITY = "app.morphe.ytmconnect.extension.connect.ConnectActivity"
private const val CONNECT_FOREGROUND_SERVICE = "app.morphe.ytmconnect.extension.connect.ConnectForegroundService"
private const val CONNECT_FLOATING_BUTTON_SERVICE = "app.morphe.ytmconnect.extension.connect.ConnectFloatingButtonService"

private val CONNECT_STRINGS = mapOf(
    "morphe_music_connect_disconnected" to "Disconnected",
    "morphe_music_connect_no_song" to "No song",
    "morphe_music_connect_discover" to "Discover players",
    "morphe_music_connect_discovering" to "Discovering players…",
    "morphe_music_connect_connect" to "Connect",
    "morphe_music_connect_connecting" to "Connecting…",
    "morphe_music_connect_found" to "Found %d player(s)",
    "morphe_music_connect_connecting_to" to "Connecting to %s…",
    "morphe_music_connect_connected" to "Connected",
    "morphe_music_connect_playing" to "Playing",
    "morphe_music_connect_paused" to "Paused",
    "morphe_music_connect_enabled_title" to "Enable YouTube Music Connect",
    "morphe_music_connect_enabled_summary" to "Discover and remote-control Pear Desktop players on your LAN",
    "morphe_music_connect_disconnect" to "Disconnect",
    "morphe_music_connect_screen_title" to "YouTube Music Connect",
    "morphe_music_connect_screen_summary" to "Control Pear Desktop players on your network",
    "morphe_settings_title" to "Connect settings",
    "morphe_misc_screen_title" to "Miscellaneous",
)

/** Connect resources injected into YouTube Music: permissions and the ConnectActivity manifest entry. */
private val connectResources = patch {
    execute {
        resourceXml("AndroidManifest.xml").use { manifest ->
            val perms = setOf(
                "android.permission.INTERNET",
                "android.permission.ACCESS_WIFI_STATE",
                "android.permission.CHANGE_WIFI_MULTICAST_STATE",
                "android.permission.FOREGROUND_SERVICE",
                "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
                "android.permission.POST_NOTIFICATIONS",
                "android.permission.ACCESS_NETWORK_STATE",
                "android.permission.WAKE_LOCK",
                "android.permission.SYSTEM_ALERT_WINDOW",
                "android.permission.SYSTEM_OVERLAY_WINDOW",
                "android.permission.MEDIA_CONTENT_CONTROL"
            )
            val existing = manifest.elements("uses-permission")
                    .associateBy { it.attribute("android:name") ?: "" }
            perms.forEach { name ->
                if (!existing.containsKey(name)) {
                    manifest.root.appendChild("uses-permission") {
                        setAttribute("android:name", name)
                    }
                }
            }

            val application = manifest.elements("application").firstOrNull()
                    ?: manifest.root.appendChild("application")
            val existingActivities = application.elements("activity")
                    .associateBy { it.attribute("android:name") ?: "" }
            if (!existingActivities.containsKey(CONNECT_ACTIVITY)) {
                application.appendChild("activity") {
                    setAttribute("android:name", CONNECT_ACTIVITY)
                    setAttribute("android:exported", "false")
                    setAttribute("android:label", "YT Music Connect")
                    setAttribute("android:theme", "@android:style/Theme.DeviceDefault.Dialog.NoActionBar")
                    appendChild("intent-filter") {
                        appendChild("action") {
                            setAttribute("android:name", "android.intent.action.MAIN")
                        }
                    }
                }
            }

            val existingServices = application.elements("service")
                    .associateBy { it.attribute("android:name") ?: "" }
            if (!existingServices.containsKey(CONNECT_FOREGROUND_SERVICE)) {
                application.appendChild("service") {
                    setAttribute("android:name", CONNECT_FOREGROUND_SERVICE)
                    setAttribute("android:exported", "false")
                    setAttribute("android:foregroundServiceType", "specialUse")
                }
            }

            if (!existingServices.containsKey(CONNECT_FLOATING_BUTTON_SERVICE)) {
                application.appendChild("service") {
                    setAttribute("android:name", CONNECT_FLOATING_BUTTON_SERVICE)
                    setAttribute("android:exported", "false")
                }
            }
        }

        resourceXml("res/values/strings.xml", copy = false).use { strings ->
            CONNECT_STRINGS.forEach { (name, value) ->
                if (strings.resourceOrNull(name) == null) {
                    strings.root.appendChild("string") {
                        setAttribute("name", name)
                        text = value
                    }
                }
            }
        }
    }
}

/** Fingerprint for YouTube Music's ez.g(Context, String): MediaSession — creates YT Music's MediaSession.
 * Hooked to register ez instance with ConnectActivity for true sync.
 * Using ez.g() instead of ez.<init>() because `this` is fully initialized in non-constructor methods,
 * avoiding the Dalvik verifier error: "register v1 has type Uninitialized This Reference: ez but expected Reference java.lang.Object". */
val EzGFingerprint = app.morphe.patcher.Fingerprint(
    name = "g",
    returnType = "Landroid/media/session/MediaSession;",
    parameters = listOf("Landroid/content/Context;", "Ljava/lang/String;"),
)

/** Patch ez.g() to register its instance with ConnectActivity for true MediaSession sync. */
val ezTokenPatch = patch {
    dependsOn(connectResources)
    execute {
        app.morphe.patcher.Fingerprint(
            name = "g",
            returnType = "Landroid/media/session/MediaSession;",
            parameters = listOf("Landroid/content/Context;", "Ljava/lang/String;"),
        ).method.addInstructions(
            0,
            """
            invoke-static {p0}, Lapp/morphe/ytmconnect/extension/connect/ConnectActivity;->registerEzInstance(Ljava/lang/Object;)V
            """.trimIndent()
        )
    }
}

/** YouTube Music Connect: discover Pear Desktop players on the LAN and remote-control playback. */
val youTubeMusicConnectPatch = patch(
    name = "YouTube Music Connect",
    description = "Discover Pear Desktop players on the LAN and remote-control playback, queue and volume. " +
            "Requires the YouTube Music Connect host plugin on the desktop. by EggY0lk",
) {
    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    dependsOn(
        connectResources,
        ezTokenPatch,
    )

    extendWith("extensions/extension.mpe")

    execute {
        // Hook ConnectActivity.install into YouTube Music's MusicActivity.onCreate so discovery starts.
        MusicActivityOnCreateFingerprint.method.addInstructions(
            0,
            "invoke-static/range {p0 .. p0}, Lapp/morphe/ytmconnect/extension/connect/ConnectActivity;->install(Landroid/app/Activity;)V",
        )
    }
}
