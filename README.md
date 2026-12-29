# Data Diary

A lightweight, **100% offline** Android data-usage tracker with a clean fintech/telemetry UI, executive PDF reports, lossless JSON backup & restore, zero third-party dependencies, and permanent local history.

> **No `INTERNET` permission.** Your network stats never leave your device.

## What's New in v3.0

- **Flexible Limits (GB / MB + Decimal Entry):** Switch between **GB** and **MB** with live conversion preview (`1.75 GB = 1792 MB`), quick presets, optional **Daily Wi-Fi Cap**, and app-wide **Display Unit** preference (`Auto / MB / GB`).
- **Custom Period Selection (From → To):** Filter **Overview**, **Apps**, **Diary**, **CSV**, and **PDF Reports** across `Today`, `Yesterday`, `7D`, `14D`, `28D`, `30D`, `This Month`, `Last Month`, `Plan Cycle`, or any **Custom Date Range** (`DatePickerDialog`) — with prior-period delta comparison.
- **Recharge / Plan Cycle Tracker:** Track prepaid data packs (start date, validity `28 / 30 / 56 / 84d` or custom, total pack GB) with remaining GB, days left, and safe daily budget.
- **Executive PDF Reports:** Generate print-ready multi-page **A4 PDF** statements natively via `PdfDocument` (hero header banner, KPI cards, plan/limits summary, vector stacked bar chart, top apps breakdown table, paginated daily usage log with status pills and page numbers).
- **Lossless JSON Backup & Restore:** Full backup/restore of history, manual overrides, and all settings via Android's document picker (`Merge` or `Replace`) — never lose history when switching phones or upgrading across signing keys.
- **CSV Export & Share:** Save CSV files via the document picker or share directly via the share sheet (respects your selected date range or all history).
- **App Detail Sheet & Hotspot Split:** Tap any app to view Mobile/Wi-Fi share, avg/day, and a real day-by-day bar chart. Automatically separates **Hotspot & Tethering** from **Your Apps**, plus a **Hide system/hotspot** toggle in Apps.
- **Manual Day Editor & Retention:** Tap any day in Diary (or **Add / Edit Day**) to log or correct Mobile & Wi-Fi usage in GB or MB (`MANUAL` badge, protected from auto-sync overwrite, resettable to auto). Retention: `90d / 1y / Forever`.
- **Peak & Usage Records:** Peak mobile day, lowest active day, weekday vs weekend averages.
- **Optional Offline Threshold Alerts:** Local notifications at your warning % and 100% daily limit (requests `POST_NOTIFICATIONS` on Android 13+ only when toggled ON).
- **4×1 Home Screen Widget:** Compact telemetry widget displaying today's mobile usage, Wi-Fi total, remaining budget, and progress bar.
- **Dark & Light Themes + Crash Diagnostics:** Midnight Obsidian & Crisp Alabaster themes with instant toggle, centered bottom navigation, and safe diagnostic error recovery.

## Upgrading

All existing `SharedPreferences` keys (`history`, `prefs`, `limit`) are preserved verbatim. If upgrading across different signing keys (e.g., GitHub Release APKs), use **Backup JSON** first, uninstall the old app, install the new APK, and tap **Restore JSON → Merge**.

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
Every push to `main` builds `DataDiary.apk` and uploads it as a workflow artifact (`DataDiary-apk`). Tagging a release (`v3.0`, etc.) automatically publishes the APK on GitHub Releases (APKs are never committed to git).
