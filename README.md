# ClearPath

Extremely lightweight, 100% offline Android calendar & task-blocking app built with **pure Kotlin, classic Android Views, and SQLite (`SQLiteOpenHelper`)** — **zero third-party runtime dependencies**, **no `INTERNET` permission**, **no storage permissions**, and `android:allowBackup="false"`.

- **Package**: `com.local.clearpath`
- **Minimum SDK**: API 26 (Android 8.0+)
- **Target / Compile SDK**: API 35 (Android 15)

## Features

1. **Daily, Weekly, and Monthly Views**
   - Week starts on **Monday**.
   - Custom `Canvas`-based 24-hour timelines for Daily and Weekly views (with current-time indicator line, status glyphs, continuation arrows for midnight-spanning blocks, and side-by-side layout when historical tasks share a slot with a new pending task).
   - Monthly 7-column grid showing color-coded task bars, daily completion ratio (`done/total`), and a selected-day task list underneath.
2. **One-Time & Recurring Time-Blocking**
   - Specific start & end datetimes; **supports tasks spanning across midnight**.
   - **Strict non-overlapping**: only **Pending** tasks block timeslots (`Done`, `Won't Do`, and `Rescheduled` remain visible as history and free the slot).
   - Recurrence: **None**, **Daily**, **Weekly** (weekday bitmask), **Monthly** (same date, clamped at month end), **Yearly** (same day, handles leap years), and **Every N days**, each with an optional end date.
   - Editing or deleting a recurring task offers **"This occurrence only"** or **"Stop series from this date onward"** (preserving past history).
3. **Status Actions & Reschedule Chain Tracker**
   - **Done**, **Won't Do**, and **Reschedule** are always available from task creation.
   - `Pending` ↔ `Done` ↔ `Won't Do` can be changed anytime.
   - Marking a task **Rescheduled** permanently **locks** its status, spawns a new one-time task at the new datetime, increments its **reschedule counter (`×N`)**, and links directly to the immediately previous rescheduled task (clickable jump in both directions!).
4. **Period Summary (Day / Week / Month)**
   - Shows **Total Tasks**, **Completed** *(Done + Won't Do)*, **Rescheduled**, and **Completed %** (`(Done + Won't Do) / Total`, counting all statuses in the denominator).
   - Tap the summary bar for the exact status breakdown.
5. **16-Color Fixed Palette**
   - Exactly **16 curated color swatches** (no labels) with precomputed high-contrast text colors, stored as index `0..15` in SQLite.
   - Follows system **Light / Dark** theme automatically.
6. **Per-Task Local Notifications**
   - Optional custom reminder time (`N` minutes before start, including quick presets `0m`, `5m`, `10m`, `15m`, `30m`, `1h`, or any custom integer).
   - Uses a rolling queue of up to 16 upcoming `AlarmManager` alarms (`setExactAndAllowWhileIdle`, gracefully falling back to `setAndAllowWhileIdle` if exact-alarm access isn't granted).

## Permissions (Strictly Minimal)

- `POST_NOTIFICATIONS` — requested at runtime (Android 13+) only when enabling a reminder.
- `SCHEDULE_EXACT_ALARM` — checked on Android 12+ only when enabling a reminder.
- `RECEIVE_BOOT_COMPLETED` — re-registers active task reminders after reboot.
- **No `INTERNET` permission** and **no storage permissions**.

## Building Locally

JDK, Gradle, and the Android SDK are required to compile the APK:

1. Install **Android Studio** (includes JDK 17+, Android SDK Platform 35, and Gradle).
2. Open `d:\Git\MyCalender` in Android Studio — it will sync Gradle and generate any missing wrapper files automatically.
3. Run on a device/emulator (`minSdk 26+`), or generate a tiny minified release APK (`Build > Generate Signed App Bundle / APK...` or `gradle assembleRelease`).
4. Run unit tests for recurrence, midnight slicing, overlap detection, and summary math via `gradle testDebugUnitTest`.
