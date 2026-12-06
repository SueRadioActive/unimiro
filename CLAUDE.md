# CLAUDE.md

## Project

Unimiro is a small Kotlin/JVM client meant to read status information and the cam feed from a Uniformation printer in the local network. Current state: prints live printer status and device attributes to the console. Planned next: camera stream (SDCP Cmd 386, RTSP), then a Linux Mint tray widget.

## Commands

```bash
./gradlew build                          # compile + test
./gradlew spotlessApply                  # format + remove unused imports (ktlint); spotlessCheck runs in build
./gradlew test                           # run tests (kotlin.test on JUnit Platform)
./gradlew test --tests 'dev.unimiro.*'   # run a subset
./gradlew run --args="192.168.1.50"      # run with printer host (defaults to localhost)
```

## Commit checks

`.githooks/pre-commit` (enable once: `git config core.hooksPath .githooks`) blocks secrets (gitleaks), private e-mails and private IPs in staged changes. Placeholders `192.168.1.x`, `10.0.0.x` and `noreply` addresses are allowed; add `privacy-ok` to a line for an intentional exception.

## Layout and conventions

- Gradle Kotlin DSL, Kotlin 2.5.0, JVM toolchain 17 (resolved via the foojay plugin in `settings.gradle.kts`).
- Package: `dev.unimiro`. Entry point is `src/main/kotlin/dev/unimiro/Main.kt`, main class `dev.unimiro.MainKt` (set in `build.gradle.kts`).
- Files: `Config` (`unimiro.properties`, example in `unimiro.properties.example`; the real file is git-ignored), `Discovery` (UDP `M99999`, port 3000), `SdcpClient` (WebSocket `ws://<ip>:3030/websocket`, Cmd 0 status / Cmd 1 attributes), `StatusFormat` (readable output).
- Only dependency: `kotlinx-serialization-json` (JsonElement API, no plugin). Unknown status fields are printed raw.
- Tests: `src/test/kotlin`, `kotlin.test`.
- Code style: `kotlin.code.style=official`.
