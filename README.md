# CPU Manager

A modern, offline-only Android CPU frequency, governor, and thermal manager built with **Kotlin**, **Jetpack Compose (Material 3)**, **Clean Architecture**, and **`libsu` 6.0.0**.

## Key Features
- **Persistent Root Shell (`libsu` 6.0.0):** Single persistent root session with batched single-command `sysfs` polling per tick for minimal CPU and battery overhead.
- **Dynamic Multi-Cluster Discovery:** Automatically detects all `/sys/devices/system/cpu/cpufreq/policy*` clusters, including boost frequencies (`cpuinfo_max_freq`).
- **Accurate Thermal Monitoring:** Automatically resolves dedicated CPU (`cpuss*` / `cpu-*`) and Battery (`battery` / `batt-therm`) sensors from `/sys/class/thermal/thermal_zone*/type`.
- **Safe Profile Application:**
  - Sanitizes governors against hardware whitelists and clamps frequencies to hardware bounds.
  - Handles `scaling_min_freq` / `scaling_max_freq` write ordering safely to avoid kernel `EINVAL` rejections.
  - Executes writes independently and reports failed writes from shell exit codes.
- **Lifecycle-Aware Polling:** Automatically pauses hardware polling when the app moves to the background.
- **On-Demand Charging Power Monitor:** Opt-in real-time chart of battery charging power (W) with voltage, current, and battery percentage; reads `/sys/class/power_supply` plus OPlus dual-cell `bcc_parms`/`aging_ffc_data` in a single shell call with a `BatteryManager` fallback. On dual-cell (2S) Realme/Oplus phones (e.g. Realme GT6) it reports pack voltage (both cells summed) and full pack power instead of half. Runs via a foreground service (notification + partial wake lock) so sampling continues with the screen off until stopped; prompts to disable battery optimization for OEMs that proxy/release background wake locks (e.g. ColorOS/Realme).
- **Android 16 Live Update:** While monitoring, the charging notification is posted as a promoted Live Update (ColorOS Live Alerts / fluid cloud): a lightning-bolt status-bar chip shows signed power (`+45W` charging, `-1.2W` draining), and the expanded card draws a color-coded power bar (charging: cyan/sky/violet; discharging: green/amber/red) with a bolt tracker.
- **Apply on Boot with Boot-Loop Safety Guard:** Uses `WorkManager` with configurable delay and an in-progress guard that auto-disables Apply on Boot if a previous boot apply was interrupted.

## Build & Test
```bash
./gradlew testDebugUnitTest assembleRelease
```

## CI/CD (GitHub Actions)
Every push to `main` runs unit tests, builds a minified release APK, and publishes a GitHub Release with the APK and `SHA256SUMS.txt`. Release versions derive from the base version in `version.properties` plus the workflow run number (e.g. `v2.5.0.<run_number>`). Pull requests run unit tests and lint without publishing a release.

To sign releases with your own keystore, add these repository secrets:
- `RELEASE_KEYSTORE_BASE64`
- `RELEASE_KEYSTORE_PASSWORD`
- `RELEASE_KEY_ALIAS`
- `RELEASE_KEY_PASSWORD`
