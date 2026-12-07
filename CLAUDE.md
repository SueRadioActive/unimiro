# CLAUDE.md

## Project

Unimiro is a small Kotlin/JVM client meant to read status information and the cam feed from a Uniformation printer in the local network. Current state: prints live printer status and device attributes to the console, shows the camera stream (`--camera`, or in the tray details window), and has a tray widget (Linux Mint via StatusNotifierItem, Windows via AWT). Planned next: lock-screen print progress (MPRIS).

## Commands

```bash
./gradlew build                          # compile + test
./gradlew spotlessApply                  # format + remove unused imports (ktlint); spotlessCheck runs in build
./gradlew test                           # run tests (kotlin.test on JUnit Platform)
./gradlew test --tests 'dev.unimiro.*'   # run a subset
./gradlew run --args="192.168.1.50"      # run with printer host (defaults to localhost)
./gradlew run --args="--tray"             # tray widget
./install-linux.sh                       # install for the current user (app menu launcher + icon, no autostart); --uninstall removes it
```

## Commit checks

`.githooks/pre-commit` (enable once: `git config core.hooksPath .githooks`) blocks secrets (gitleaks), private e-mails and private IPs in staged changes. Placeholders `192.168.1.x`, `10.0.0.x` and `noreply` addresses are allowed; add `privacy-ok` to a line for an intentional exception.

## Layout and conventions

- Gradle Kotlin DSL, Kotlin 2.5.0, JVM toolchain 17 (resolved via the foojay plugin in `settings.gradle.kts`).
- Packages (dependencies point one way only: `ui` → `camera` → `printer`; nothing in `printer` knows about the camera or the UI):
  - `dev.unimiro`: `Main` (entry point, main class `dev.unimiro.MainKt`, set in `build.gradle.kts`), `Config` (`unimiro.properties`, example in `unimiro.properties.example`; the real file is git-ignored), `SingleInstance` (file lock, no second tray).
  - `dev.unimiro.printer` (data fetching): `Discovery` (UDP `M99999`, port 3000), `SdcpClient` (WebSocket `ws://<ip>:3030/websocket`, Cmd 0 status / Cmd 1 attributes), `PrinterStatus`/`PrinterAttributes` (a message parsed once into typed values; the SDCP key names live only there), `StatusFormat` (readable text from those models), `PrinterMonitor` (background connection + reconnect → `PrinterState`; a switched-off printer is normal: "Printer offline", checks every `sdcp.reconnect-delay-seconds`).
  - `dev.unimiro.camera`: `Camera` (`--camera`: Cmd 386 → RTSP URL; relay mode pipes the repaired H.264 into mpv/ffplay/vlc; `CameraFeed` for JPEG frames), `CameraGuard` (slot check, cooldown, lock), `RtspSession`, `H264Depacketizer` (fixes the printer's non-standard FU-A and keeps its plain Annex-B packets, which carry SPS/PPS), `AnnexBGate` (starts at the first SPS, holds slices after packet loss until the next IDR), `Players` (player commands, JPEG helpers), `RtpStats` (`--camera-stats[=s]`). Stream findings: `docs/camera-stream.md`.
  - `dev.unimiro.ui`: `Tray` (`--tray`: AWT tray on Windows, else `StatusNotifierTray` = StatusNotifierItem over D-Bus via dbus-java, needed on Cinnamon/Mint where AWT has no tray; dorkbox SystemTray was dropped: it deadlocks on large `ps x` output), `TrayIconImage` (percent badge), `DetailsWindow` (click on the printer picture toggles Status / Printer info; Camera and Refresh are `PillButton`s), `QuitPopup` (the only context menu), `StatusPanel` (printer picture, progress, layer view), `Thumbnails`.
- Dependencies: `kotlinx-serialization-json`, dbus-java (tray) (JsonElement API, no plugin). Unknown status fields are printed raw.
- Tests: `src/test/kotlin`, mirroring the packages, `kotlin.test`.
- Code style: `kotlin.code.style=official`.
- Output: diagnostics and the console status go through `java.util.logging` (one logger per package, format set in `Main`), no `println`.

## Camera rules

Never exhaust the printer's 2 stream slots (often only freed by a printer restart): every session ends with RTSP TEARDOWN + `Enable: 0`, no automatic retries, no rapid repeated test runs. Keep `CameraGuard` checks in every camera path.
