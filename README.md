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

## 📜 License

YouTube Music Connect patches are licensed under the [GNU General Public License v3.0](LICENSE).

## 🤖 AI Credit

This project was developed with AI assistance.