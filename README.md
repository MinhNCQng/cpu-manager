# CPU Manager

A modern, offline-only Android CPU frequency, governor, and thermal manager built with **Kotlin**, **Jetpack Compose (Material 3)**, **Clean Architecture**, and **`libsu` 6.0.0**.

## Key Features
- **Persistent Root Shell (`libsu` 6.0.0):** Single persistent root session with batched single-command `sysfs` polling per tick for minimal CPU and battery overhead.
- **Dynamic Multi-Cluster Discovery:** Automatically detects all `/sys/devices/system/cpu/cpufreq/policy*` clusters, including boost frequencies (`cpuinfo_max_freq`).
- **Accurate Thermal Monitoring:** Automatically resolves dedicated CPU (`cpuss*` / `cpu-*`) and Battery (`battery` / `batt-therm`) sensors from `/sys/class/thermal/thermal_zone*/type`.
- **Safe Profile Application + Read-Back Verification:**
  - Sanitizes governors against hardware whitelists and clamps frequencies to hardware bounds.
  - Handles `scaling_min_freq` / `scaling_max_freq` write ordering safely to avoid kernel `EINVAL` rejections.
  - Executes writes independently and immediately reads back actual values, showing whether each setting was applied, adjusted by PowerHAL/thermal, or failed.
- **Lifecycle-Aware Polling:** Automatically pauses hardware polling when the app moves to the background.
- **Apply on Boot with Boot-Loop Safety Guard:** Uses `WorkManager` with configurable delay and an in-progress guard that auto-disables Apply on Boot if a previous boot apply was interrupted.

## Build & Test
```bash
./gradlew testDebugUnitTest assembleRelease
```

## CI/CD (GitHub Actions)
Every push to `main` runs unit tests, builds a minified release APK, and publishes a GitHub Release (`v2.0.<run_number>`) with the APK and `SHA256SUMS.txt`.

To sign releases with your own keystore, add these repository secrets:
- `RELEASE_KEYSTORE_BASE64`
- `RELEASE_KEYSTORE_PASSWORD`
- `RELEASE_KEY_ALIAS`
- `RELEASE_KEY_PASSWORD`
