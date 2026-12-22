# 👋🧩 YouTube Music Connect

[![GitHub release](https://img.shields.io/github/release/EggY0lk/morphe-patches-ytm-connect.svg?style=for-the-badge&color=1a1b26)](https://github.com/EggY0lk/morphe-patches-ytm-connect/releases/)
[![GitHub license](https://img.shields.io/github/license/EggY0lk/morphe-patches-ytm-connect.svg?style=for-the-badge&color=1a1b26)](https://github.com/EggY0lk/morphe-patches-ytm-connect/blob/main/LICENSE)

Patches for YouTube Music to enable Spotify Connect-style remote playback control via Pear Desktop on your LAN.

## ❓ About

YouTube Music Connect patches the YouTube Music app to discover Pear Desktop players on your LAN and remote-control playback, queue and volume — no separate app needed. The connect UI appears as a floating button overlay on top of YouTube Music.

## How to use these patches

Click the button below, or manually add this repo url to Morphe Manager: https://morphe.software/add-source?github=EggY0lk/morphe-patches-ytm-connect

<a href="https://morphe.software/add-source?github=EggY0lk/morphe-patches-ytm-connect">
  <img src=".github/assets/add-to-morphe.svg" alt="Add to Morphe" height="48">
</a>

## 🔗 Using with Pear Desktop

YouTube Music Connect works alongside Pear Desktop to give you Spotify Connect-style remote playback control over your LAN.

1. **Install Pear Desktop** — grab it from the [Pear Desktop releases](https://github.com/pear-devs/pear-desktop/releases) or install via Scoop (`scoop install extras/pear-desktop`) / Winget (`winget install pear-devs.pear-desktop`).
2. **Enable the HTTP API** — in Pear Desktop settings, turn on the API server / LAN sync so playback, queue and volume can be controlled over your local network.
3. **Same network** — connect your Android phone (running the patched YouTube Music) and your PC (running Pear Desktop) to the same Wi-Fi / LAN.
4. **Open YouTube Music** — the patch adds a floating connect button overlay on top of YouTube Music, and Pear Desktop players on your LAN are discovered automatically.
5. **Control playback** — play/pause, skip, manage the queue and adjust volume from the overlay or Pear Desktop. YouTube Music stays in-app on your phone.

> **Note:** Opening links in-app is not sync. Sync means LAN-based playback, queue and volume control through Pear Desktop's HTTP API — the Connect plugin, overlay permission and enable toggle are not required.

## 🩹 Patches list

<!-- PATCHES_START -->
> **[v1.2.20](https://github.com/EggY0lk/morphe-patches-ytm-connect/releases/tag/v1.2.20)**&nbsp;&nbsp;&middot;&nbsp;&nbsp;`main`&nbsp;&nbsp;&middot;&nbsp;&nbsp;**1 patch** across **1 app**&nbsp;&nbsp;&middot;&nbsp;&nbsp;[Full details](PATCHES.md)

| # | App | Patches | Version | Package |
|---|---|---|---|---|
| 1 | [**YouTube Music**](PATCHES.md#youtube-music-comgoogleandroidappsyoutubemusic) | 1 | — | [`com.google.android.apps.youtube.music`](https://play.google.com/store/apps/details?id=com.google.android.apps.youtube.music) |
<!-- PATCHES_END -->

### 🛠️ Building locally

- Run `./gradlew buildAndroid`
- The built patches .mpp file is found in `patches/build/libs/patches-*.mpp`
- Patch the mpp file using [Morphe-Desktop](https://github.com/MorpheApp/morphe-desktop)
  like any other patch bundle.

See the [Morphe documentation](https://github.com/MorpheApp/morphe-documentation) for more information.

## 🙏 Credits

- [Pear Desktop](https://github.com/pear-devs/pear-desktop) by pear-devs — desktop YouTube Music client exposing the LAN HTTP API used for playback/queue/volume sync.
- [Morphe](https://morphe.software) · [Morphe Manager](https://github.com/MorpheApp/morphe-manager) · [Morphe-Desktop](https://github.com/MorpheApp/morphe-desktop) by MorpheApp — patching framework and tooling used to build and apply the `.mpp` patch bundles.
- [YouTube Music](https://play.google.com/store/apps/details?id=com.google.android.apps.youtube.music) by Google LLC — the app being patched. Trademarks belong to their respective owners.
- [YouTube Music Connect](https://github.com/EggY0lk/morphe-patches-ytm-connect) — these patches.

## 📜 License

YouTube Music Connect patches are licensed under the [GNU General Public License v3.0](LICENSE).

## 🤖 AI Credit

This project was developed with AI assistance.