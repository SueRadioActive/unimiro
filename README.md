# Unimiro

Shows the live status of a Uniformation (Chitu SDCP) 3D printer in the local
network, tested with a GK3 Pro. Printer status and device attributes are read
over the SDCP WebSocket and logged to the console or shown in a tray widget
(print percent in the icon, details window with progress and a live camera
view). The camera stream can also be opened in a video player.

## Disclaimer: use at your own risk

Unimiro is an independent hobby project. It is **not affiliated with, endorsed by or supported by** UniFormation,
Chitu or any other printer maker; product and company names are used only to say which devices it works with and
belong to their owners. It was built from the public SDCP protocol description and from observing the behavior of
one GK3 Pro (firmware V1.5.1) on the author's own network. Other printers and firmware versions may behave
differently.

The software is provided "as is", without warranty of any kind (see [LICENSE](LICENSE)). You use it at your own
risk, and you are responsible for using it only with devices you own or are allowed to access. In particular:

- **Camera slots:** the printer has only two camera streams, and a stream that is not ended properly can block them
  until the printer is restarted, which is not possible during a print. Unimiro takes precautions (see
  [Camera](#camera)), but it cannot rule this out, for example after a crash or `kill -9`.
- **Running prints:** Unimiro only reads status and starts or stops the camera stream. It never starts, pauses or
  stops a print, but extra network traffic and a started camera could in theory affect a printer that is busy.
  Do not rely on it for monitoring a print unattended; it is no replacement for a smoke detector or for watching
  resin printing.
- **Network:** the printer is found with a UDP broadcast, and the printer protocol is unencrypted and
  unauthenticated. Use it only in a network you trust.

The author is not liable for damage to printers, prints, data or anything else.

## Requirements

- JDK 17 or newer.
- Printer and computer in the same network.

## Run

```bash
./gradlew run                            # find the printer via UDP broadcast
./gradlew run --args="192.168.1.50"      # or give its IP
```

## Tray widget (Linux, Windows)

```bash
./gradlew run --args="--tray"          # printer icon with print percent in the system tray
```

Click the icon for the details window (click the printer picture there for the general printer information),
hover over it to see the progress in the panel tooltip, right-click for Quit. Only one instance runs at a time. If the printer is switched
off the icon shows "Printer offline" and the connection is retried every `sdcp.reconnect-delay-seconds`.

On Linux, `./install-linux.sh` installs Unimiro for the current user: it appears in the application menu (and can be
added to the panel from there) and does not start automatically. `./install-linux.sh --uninstall` removes it.

## Camera

```bash
./gradlew run --args="--tray"              # tray icon with print percent; click for details
./gradlew run --args="--camera"            # show the camera
./gradlew run --args="--camera-stats=30"   # analyze the stream for 30 s instead
```

Unimiro asks the printer to enable its camera (SDCP `Cmd 386`, `{"Enable": 1}`)
and gets an RTSP URL (H.264 over UDP, for example `rtsp://<ip>:554/video`).
Install a player with `sudo apt install mpv` (or ffplay/vlc).

**Relay mode (default):** The GK3 Pro does not packetize H.264 as RTP requires
(RFC 6184): it cuts its raw stream including start codes into FU-A fragments
with NAL type 0, sends its SPS/PPS and some slices as plain Annex-B packets, and
never sets the marker bit. Players depacketize this only partly, which shows as
stripes, purple frames or a smeared picture, although no packets are lost.
Unimiro therefore receives the RTP packets itself, restores the original H.264
stream and pipes it into the player. With `camera.mode=direct` the player opens
the URL itself as before; then the player owns the RTSP session, so a player that has to be killed leaves its slot
taken (Unimiro warns). Details: [docs/camera-stream.md](docs/camera-stream.md).

**Stream slots:** The printer allows 2 streams (`Video streams: n of 2` in the
device info). A session that ends without RTSP `TEARDOWN` keeps its slot, and
`Enable: 0` does not free it; then only a printer restart helps, which is not
possible during a print. Unimiro therefore:

- starts only if a slot is free, and never retries on its own,
- allows one camera session per computer at a time,
- waits `camera.cooldown-seconds` (60) between two sessions,
- ends every session with `TEARDOWN` and `Enable: 0`, also on errors and on
  Ctrl+C/SIGTERM. Close the player normally; do not kill Unimiro with `kill -9`.

The printer also needs `RTP/AVP/UDP` in the RTSP `SETUP` request; it ignores TCP.
This is observed behavior of one GK3 Pro (firmware V1.5.1). The vendor's mobile
app does not use this stream; it gets the video through the vendor's cloud.

## Configuration

All settings are optional. Copy `unimiro.properties.example` to
`unimiro.properties` and change what you need. The file is git-ignored because
it contains your printer IP.

```bash
cp unimiro.properties.example unimiro.properties
./gradlew run --args="--config /path/to/other.properties"   # use a different file
```

The file is searched in this order: `--config <file>`, `./unimiro.properties`,
`~/.config/unimiro/unimiro.properties`. Without a file the defaults apply. An
IP given on the command line overrides `printer.ip`.

| Key | Default | Meaning |
|---|---|---|
| `printer.ip` | empty | Printer IP; empty means find it via UDP broadcast |
| `discovery.target` | `255.255.255.255` | Address of the discovery broadcast |
| `discovery.port` | `3000` | UDP discovery port |
| `discovery.timeout-ms` | `3000` | How long to wait for discovery answers |
| `sdcp.port` | `3030` | WebSocket port |
| `sdcp.refresh-seconds` | `10` | Interval of the status request |
| `sdcp.connect-timeout-seconds` | `5` | WebSocket connect timeout |
| `sdcp.reconnect-delay-seconds` | `10` | Pause before reconnecting / between checks while the printer is off |
| `display.clear-screen` | `true` | Redraw the terminal on every update |
| `camera.player` | `auto` | `auto`, `mpv`, `ffplay`, `vlc` or `none` |
| `camera.mode` | `relay` | `relay` (Unimiro repairs the stream) or `direct` (player opens the URL) |
| `camera.cooldown-seconds` | `60` | Minimum pause between two camera sessions |

## Build and test

```bash
./gradlew build
```

## How it works

Unimiro talks to the printer in two steps: it first finds the printer with a
UDP broadcast, then it keeps a WebSocket open and reads status and attributes
using the SDCP protocol (version 3.0.0).

### Components

The code is split into three packages that depend on each other in one direction only
(`ui` → `camera` → `printer`). `Main`, `Config` and `SingleInstance` in `dev.unimiro` tie them together.

```mermaid
flowchart LR
    subgraph root["dev.unimiro"]
        Main["Main<br/>command line"]
        Cfg["Config<br/>unimiro.properties"]
    end
    subgraph ui["dev.unimiro.ui"]
        Tray["Tray, StatusNotifierTray<br/>icon + details window"]
    end
    subgraph camera["dev.unimiro.camera"]
        Cam["Camera, CameraGuard<br/>RtspSession, H264Depacketizer,<br/>AnnexBGate, Players"]
    end
    subgraph printer["dev.unimiro.printer"]
        Mon["PrinterMonitor<br/>reconnects, PrinterState"]
        Disc["Discovery"]
        Client["SdcpClient"]
        Fmt["PrinterStatus, PrinterAttributes<br/>StatusFormat"]
    end
    Dev[("Printer<br/>GK3 Pro")]
    Player["mpv / ffplay / vlc"]

    Cfg -->|settings| Main
    Main -->|tray mode| Tray
    Main -->|camera mode| Cam
    Main -->|console loop| Client
    Tray -->|state| Mon
    Tray -->|show camera| Cam
    Cam -->|Cmd 386| Client
    Mon --> Disc
    Mon --> Client
    Mon --> Fmt
    Disc <-->|UDP :3000| Dev
    Client <-->|WebSocket :3030| Dev
    Cam <-->|RTSP :554 + RTP/UDP| Dev
    Cam -->|H.264 on stdin| Player
```

| Package | Part | Responsibility |
|---|---|---|
| `dev.unimiro` | `Main` | Parses the command line and starts the console loop, `--camera`, `--camera-stats` or `--tray` |
| | `Config` | Reads `unimiro.properties` and provides the defaults |
| | `SingleInstance` | File lock so that only one tray runs |
| `printer` | `Discovery` | Sends `M99999` over UDP and parses the printer's answer into a `Printer` |
| | `SdcpClient` | Opens the WebSocket, sends SDCP requests, passes every incoming JSON message to a callback |
| | `PrinterStatus`, `PrinterAttributes` | Parse a status or attributes message once into typed values (percent, progress, thumbnail, model, stream slots); unknown codes and fields stay raw |
| | `StatusFormat` | Turns those models into readable text (state names, durations, units) |
| | `PrinterMonitor` | Background connection that reconnects forever and reports a `PrinterState`; a switched-off printer is normal ("Printer offline") |
| `camera` | `Camera`, `CameraFeed` | Enables the stream (Cmd 386), runs a session, shows it in a player or hands out JPEG frames |
| | `CameraGuard` | Slot check, one session at a time, cooldown, error texts |
| | `RtspSession` | RTSP over TCP (DESCRIBE, SETUP over UDP, PLAY, keep-alive, TEARDOWN) |
| | `H264Depacketizer`, `AnnexBGate` | Restore the printer's non-standard H.264 stream and hold it back after packet loss |
| | `Players`, `RtpStats` | Player commands and JPEG helpers; the `--camera-stats` report |
| `ui` | `Tray`, `StatusNotifierTray`, `TrayIconImage` | System tray icon (AWT, or StatusNotifierItem over D-Bus on Linux) with the percent badge |
| | `DetailsWindow`, `StatusPanel`, `QuitPopup`, `Thumbnails` | Details window with progress, layer view and camera, quit menu, print thumbnail |

### 1. Discovering the printer

The printer answers a UDP broadcast with its IP address, name and
`MainboardID`. The `MainboardID` is required later, because every SDCP request
carries it. If an IP is passed as argument, the same message is sent directly
to that address (unicast) to learn its `MainboardID`.

```mermaid
sequenceDiagram
    participant U as Unimiro
    participant N as Local network
    participant P as Printer

    U->>N: UDP "M99999" to 255.255.255.255:3000
    N->>P: broadcast reaches all devices
    P-->>U: JSON {Id, Data: {Name, MainboardIP, MainboardID, ...}}
    Note over U: collect answers for 3 s (discovery.timeout-ms),<br/>parse into Printer(ip, mainboardId, name)
    alt printer found
        U->>U: continue with WebSocket
    else nothing found
        U->>U: print error, exit
    end
```

### 2. Retrieving the information

Unimiro opens `ws://<ip>:3030/websocket` and sends two SDCP requests right
after the connection opens. The status is then requested every 10 seconds
(`sdcp.refresh-seconds`). The
printer also pushes status messages on its own.

| Request | `Cmd` | Answer contains |
|---|---|---|
| Attributes | `1` | Model, firmware, resolution, build volume, capabilities, free memory, ... |
| Status | `0` | Machine state, print progress, counters, ... |

```mermaid
sequenceDiagram
    participant M as Main / PrinterMonitor
    participant C as SdcpClient
    participant P as Printer

    M->>C: runOnce()
    C->>P: WebSocket connect ws://ip:3030/websocket
    P-->>C: connection open
    C->>P: Cmd 1 (attributes)
    C->>P: Cmd 0 (status)
    P-->>C: Attributes message
    C-->>M: JSON object
    P-->>C: Status message
    C-->>M: JSON object
    loop every sdcp.refresh-seconds (10 s)
        C->>P: Cmd 0 (status)
        P-->>C: Status message
        C-->>M: JSON object
    end
```

A request looks like this (`Id` and `RequestID` are the same random UUID):

```json
{
  "Id": "<uuid>",
  "Data": {
    "Cmd": 0,
    "Data": {},
    "RequestID": "<uuid>",
    "MainboardID": "<id from discovery>",
    "TimeStamp": 1700000000000,
    "From": 0
  },
  "Topic": "sdcp/request/<id>"
}
```

### 3. Processing the messages

Every incoming message is parsed as JSON and handed to the caller (`Main` for the console, `PrinterMonitor` for the tray). The message
type is recognized by its content: a message with an `Attributes` object is
stored, a message with a `Status` object is formatted and shown together with
the stored attributes. Other messages are ignored.

```mermaid
flowchart TD
    A["WebSocket text frame"] --> B{"Complete message?<br/>(last fragment)"}
    B -- no --> A
    B -- yes --> C["Parse JSON"]
    C -- invalid --> X["Ignore"]
    C -- valid --> D{"Contains<br/>Attributes?"}
    D -- yes --> E["Store attributes"]
    D -- no --> F
    E --> F{"Contains<br/>Status?"}
    F -- no --> X
    F -- yes --> G["StatusFormat.format<br/>(status + stored attributes)"]
    G --> H["Clear screen (terminal only)<br/>print status and device info"]
```

What `StatusFormat` does with the values:

- Machine and print state codes become names (for example `1` becomes "Printing").
- Layer progress is shown as `current / total (percent)`.
- Times are converted into `h:mm:ss`, including the remaining time.
- The release film counter is compared with the maximum from the attributes.
- Free memory is shown in GiB, the screen counter as on-time.
- Fields without a special format are printed unchanged.

### Connection handling

If the connection fails or closes, the console loop (`Main`) and `PrinterMonitor` wait
`sdcp.reconnect-delay-seconds` (10 s) and connect again; the tray keeps trying forever and shows
"Printer offline" while the printer is switched off. The device attributes are requested again after every reconnect.

```mermaid
stateDiagram-v2
    [*] --> Searching
    Searching --> Connecting: printer found
    Searching --> Waiting: no printer found (tray) / exit (console)
    Connecting --> Running: WebSocket open
    Connecting --> Waiting: connect timeout (5 s)
    Running --> Waiting: closed or error
    Waiting --> Searching: after 10 s
```

### 4. The camera stream

`--camera` and the tray's camera view enable the stream with SDCP `Cmd 386` and then receive it directly over RTSP.
The printer does not follow RFC 6184, so Unimiro repairs the stream before a player sees it
(details: [docs/camera-stream.md](docs/camera-stream.md)).

```mermaid
sequenceDiagram
    participant G as CameraGuard
    participant C as Camera
    participant P as Printer
    participant D as H264Depacketizer
    participant A as AnnexBGate
    participant V as Player (mpv)

    C->>G: acquire (free slot? cooldown? lock)
    C->>P: SDCP Cmd 386 {"Enable": 1}
    P-->>C: rtsp://ip:554/video
    C->>P: RTSP DESCRIBE, SETUP (RTP/AVP/UDP), PLAY
    loop until stopped
        P-->>D: RTP packet (FU-A with Annex-B, or plain Annex-B)
        D->>A: Annex-B bytes (loss: resync)
        A->>V: from the first SPS, after a loss only from the next IDR
    end
    C->>P: RTSP TEARDOWN
    C->>P: SDCP Cmd 386 {"Enable": 0}
    C->>G: release (records the stop time for the cooldown)
```

## Third-party software

Unimiro is MIT licensed. It uses [kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization) and the
Kotlin standard library (Apache License 2.0), [dbus-java](https://github.com/hypfvieh/dbus-java) (MIT) and
[SLF4J](https://www.slf4j.org/) (MIT), and the Gradle wrapper (Apache License 2.0). Video players such as mpv, ffplay
and vlc are started as separate programs and are not part of this project.
