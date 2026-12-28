# Data Diary

A lightweight, **100% offline** Android data-usage tracker with a clean fintech/telemetry UI, zero third-party dependencies, and permanent 90-day local history.

> **No `INTERNET` permission.** Your network stats never leave your device.

## Features

- **Overview Dashboard**
  - Animated radial progress ring gauge for today's mobile data with dynamic status colors (Cobalt -> Amber -> Red)
  - Side-by-side Mobile, Wi-Fi, and Combined totals
  - Smart 2x2 metrics grid: Streak (with all-time best), Monthly Mobile usage, Month-End Forecast with pace indicator, and 7-Day Rolling Average
  - Interactive trend bar chart with **7D / 14D / 30D** ranges, **Mobile / Wi-Fi / Both** modes, dashed daily limit line, and tap-to-inspect day readout
  - Top 3 apps preview with real app icons
- **Apps Breakdown**
  - Switchable **Today / 7 Days / This Month** ranges
  - **All / Mobile / Wi-Fi** traffic filters
  - Live app search bar
  - Stacked proportion bar and dual-segment micro bars per app
- **Diary & History**
  - Lifetime summary stats (days saved, % under limit, total mobile & Wi-Fi)
  - Interactive **70-day adherence heatmap** (last 10 weeks)
  - Monthly grouped history log with inline stacked proportion bars
  - Custom daily limit dialog with quick presets (`500 MB` to `5 GB`)
  - Configurable warning threshold (`75% / 80% / 90%`)
  - **CSV Export** via Android share sheet
- **Dark & Light Theme**
  - Clean high-contrast Midnight Obsidian & Crisp Alabaster themes with instant in-app toggle
- **Tiny Pure-SDK Build**
  - Zero Gradle/AndroidX bloat — builds directly with `aapt2`, `javac`, `d8`, `zipalign`, and `apksigner` into a ~50 KB APK in seconds

## Upgrading from v1.1

All existing `SharedPreferences` keys (`history`, `prefs`, `limit`) are preserved verbatim. Sign with your existing `key.jks` to upgrade in place without losing history.

## Building Locally

### Windows (PowerShell)
```powershell
.\build.ps1
```

### Linux / macOS
```bash
chmod +x build.sh
./build.sh
```

Requires JDK 11+ (JDK 17 recommended) and Android SDK (`platforms;android-34` and `build-tools;35.0.0`). Set `ANDROID_HOME` if your SDK is not in the default location.

### GitHub Actions CI
Every push to `main` builds `DataDiary.apk` and uploads it as a workflow artifact (`DataDiary-apk`). Tagging a release (`v2.0`, etc.) automatically attaches the APK to the GitHub Release.
