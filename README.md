<p align="center">
  <img src="images/finflow-banner.png" alt="FinFlow" width="520" />
</p>

# FinFlow

![GitHub release](https://img.shields.io/github/v/release/jam7ee/FinFlow?style=for-the-badge)
![GitHub stars](https://img.shields.io/github/stars/jam7ee/FinFlow?style=for-the-badge)
![GitHub issues](https://img.shields.io/github/issues/jam7ee/FinFlow?style=for-the-badge)
![License](https://img.shields.io/github/license/jam7ee/FinFlow?style=for-the-badge)

**FinFlow** is a modified Android Phone & Android TV client for Jellyfin, forked from [Findroid](https://github.com/jarnedemeulemeester/findroid) by Jarne Demeulemeester.

FinFlow adds **3-tier bitrate limits, auto LAN/external URL switching, live in-player bitrate/track switching, subtitle offset adjustment, and full Android TV support** while preserving Findroid's clean native UI and independent client-side subtitle rendering.

---

## Key Enhancements (vs. Upstream Findroid)

- **3-Tier Default Max Bitrate & Auto URL Switching** (`Settings → Player → Streaming quality`)
  - Set independent default bitrate caps for LAN, Wi-Fi, and mobile data (LAN / Wi-Fi on Android TV), from `Original` down to `1 Mbps`.
  - Automatically switches between local LAN and external server addresses based on network status, with pull-to-switch support on the phone home header.
- **In-Player Live Bitrate & Transcode Track Switching**
  - Switch streaming bitrate, audio streams, and subtitles on the fly while preserving playback position, playback speed, and subtitle selection.
  - Properly stops previous server-side transcode sessions (`PlaybackStopped` with `playSessionId`) when switching bitrates or exiting.
- **Independent Text Subtitle Rendering, Offset & Track Memory**
  - Explicitly disables subtitle burn-in when transcoding (`subtitleStreamIndex = -1`, `alwaysBurnInSubtitleWhenTranscoding = false`) and renders text subtitles (`SRT`, `ASS`, `SSA`, `VTT`, `TTML`) independently on the client.
  - Live subtitle timing offset adjustment (`±0.1s` / `±0.5s`) with per-movie and per-season persistence.
  - Pre-playback track selection and automatic audio/subtitle persistence across resume and episode transitions.
- **Full Android TV Support (`io.github.jam7ee.finflow.tv`)**
  - D-Pad optimized player: tap Left/Right to skip in cumulative `10s` steps, hold to scrub smoothly, and press OK/Down for controls (Audio, Subtitles + Offset, Bitrate, Speed, Prev/Next episode).
  - Includes Quick Connect login, TV Search, About screen, TV bitrate settings, and memory-tuned image caching for 2 GB RAM smart TVs.
- **Independent Package IDs (`io.github.jam7ee.finflow` / `io.github.jam7ee.finflow.tv`)**
  - Installs cleanly alongside the official Findroid app.

## 简体中文简介

**FinFlow** 是基于开源 Jellyfin 安卓客户端 [Findroid](https://github.com/jarnedemeulemeester/findroid) 维护的**手机端 & Android TV 端**衍生版本，主要新增与优化：

- **三档默认最大码率 & 内外网自动切换**：分设局域网 / Wi-Fi / 移动网络默认码率上限（TV 端支持局域网 / Wi-Fi），自动或手动切换内外网地址。
- **播放器内实时切换码率与音轨**：自动保留当前播放进度、倍速与字幕选择，并及时释放服务端转码进程。
- **转码独立字幕渲染、时间轴微调与跨集记忆**：转码时不烧录文本字幕，支持客户端实时调整字幕偏移（±0.1s/±0.5s）、片前选轨，以及按单集/整季记忆音轨、字幕与偏移量。
- **完整 Android TV 端适配（`io.github.jam7ee.finflow.tv`）**：遥控器短按左右键累加 ±10 秒、长按加速快进/快退，补全搜索页、关于页与 2GB 内存智能电视优化。
- **独立包名**：手机端 `io.github.jam7ee.finflow`、TV 端 `io.github.jam7ee.finflow.tv`，可与原版 Findroid 同机共存。

## Download & Install

- Download the latest signed release APKs from [GitHub Releases](https://github.com/jam7ee/FinFlow/releases):
  - **Phone**:
    - `finflow-v*-libre-arm64-v8a.apk` for modern 64-bit Android phones (recommended).
    - `finflow-v*-libre-armeabi-v7a.apk` for older 32-bit ARM phones.
  - **Android TV**:
    - `finflow-tv-v*-libre-arm64-v8a.apk` for 64-bit Android TV boxes / Google TV devices.
    - `finflow-tv-v*-libre-armeabi-v7a.apk` for 32-bit userland smart TVs (e.g., Xiaomi TV ES43).
- Pre-release debug builds for testing are also available in [GitHub Actions](https://github.com/jam7ee/FinFlow/actions).
- Requires a Jellyfin server with transcoding enabled if you select a bitrate lower than the source media bitrate.

## Credits & License

- Upstream project: [jarnedemeulemeester/findroid](https://github.com/jarnedemeulemeester/findroid) by Jarne Demeulemeester.
- This project is licensed under the **GNU General Public License v3.0 ([LICENSE](LICENSE))**, in full compliance with upstream Findroid's GPLv3 license.
