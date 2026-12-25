# uTap Development & Device Testing Conventions

## Product & Data
- Native Android / Kotlin / Compose / Material 3, real Root eBPF capture first.
- Never replace real packet capture verification with generated records, demo modes, or faked success states.
- Resolve app names via UID / PackageManager; keep thread names strictly as diagnostic fields.
- Maintain HTTP/2 HPACK state per real TLS connection and direction, and reassemble by stream. Never mix dynamic tables across different connections.
- Explicitly preserve or indicate raw data, decode failures, truncation, and dropped events; do not promise full protocol coverage.

## Working Style
- Complete automatable changes, builds, unit tests, and device checks before asking the user for manual testing.
- The user has authorized automatic APK installation, device interaction, and test traffic generation via ADB; no need to ask repeatedly.
- Whenever capture or parsing logic changes, run relevant tests plus `assembleDebug` / `lintDebug`; confirm device connectivity with `adb devices` before interacting with a device.
- Do not modify global SELinux / Root / battery-saver policies, send messages, make purchases, or change other apps' account settings.
- Record test conclusions and failing/pending items in `docs/VALIDATION.md`; screenshots and evidence must not contain cookies, tokens, account info, or other sensitive payloads.

## Asking the User to Test
- User requirement: when manual testing is required, trigger a sound on the phone directly, then clearly state **"needs your testing"** in chat with brief steps and expected results.
- Prefer the debug-only test reminder broadcast protected by `android.permission.DUMP` to play a short chime and vibrate; respect the user's current volume and never force-unmute or alter system volume.
- Before sending the reminder, install the latest APK over the existing build, launch to the screen under test, and confirm the engine starts without errors. Do not treat user testing as a substitute for automated checks.
- If the device is disconnected or muted so sound cannot be confirmed, state that fact directly and notify in chat; never claim the sound was heard.
- Debug verification and chime entry points must never ship in release builds.

## Build
```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug --console=plain
adb -s 816aef4e install -r app/build/outputs/apk/debug/app-debug.apk
```
Native adapter: see `native/apk-uprobes/build.sh`; rebuild the APK after compiling it.
