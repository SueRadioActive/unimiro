# Unimiro

Shows the live status of a Uniformation (Chitu SDCP) 3D printer in the local
network, tested with a GK3 Pro. Printer status and device attributes are read
over the SDCP WebSocket and printed to the console. The camera stream and a
tray widget are planned.

## Requirements

- JDK 17 or newer.
- Printer and computer in the same network.

## Run

```bash
./gradlew run                            # find the printer via UDP broadcast
./gradlew run --args="192.168.1.50"      # or give its IP
```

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
| `sdcp.refresh-seconds` | `5` | Interval of the status request |
| `sdcp.connect-timeout-seconds` | `5` | WebSocket connect timeout |
| `sdcp.reconnect-delay-seconds` | `5` | Pause before reconnecting |
| `display.clear-screen` | `true` | Redraw the terminal on every update |

## Build and test

```bash
./gradlew build
```

## How it works

Unimiro talks to the printer in two steps: it first finds the printer with a
UDP broadcast, then it keeps a WebSocket open and reads status and attributes
using the SDCP protocol (version 3.0.0).

### Components

```mermaid
flowchart LR
    Cfg["Config.kt<br/>unimiro.properties"]
    Main["Main.kt<br/>startup + display loop"]
    Disc["Discovery.kt<br/>UDP broadcast"]
    Client["SdcpClient.kt<br/>WebSocket client"]
    Fmt["StatusFormat.kt<br/>readable text"]
    Printer[("Printer<br/>GK3 Pro")]

    Cfg -->|settings| Main
    Main -->|1. find printer| Disc
    Main -->|2. connect| Client
    Main -->|3. format messages| Fmt
    Disc <-->|UDP :3000| Printer
    Client <-->|WebSocket :3030| Printer
```

| Part | Responsibility |
|---|---|
| `Config.kt` | Reads `unimiro.properties` and provides the defaults |
| `Main.kt` | Loads the config, chooses the printer, starts the client, redraws the console, reconnects after errors |
| `Discovery.kt` | Sends `M99999` over UDP and parses the printer's answer into a `Printer` |
| `SdcpClient.kt` | Opens the WebSocket, sends SDCP requests, passes every incoming JSON message to a callback |
| `StatusFormat.kt` | Turns status and attribute JSON into readable text (state names, percentages, durations, units) |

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
after the connection opens. The status is then requested every 5 seconds
(`sdcp.refresh-seconds`). The
printer also pushes status messages on its own.

| Request | `Cmd` | Answer contains |
|---|---|---|
| Attributes | `1` | Model, firmware, resolution, build volume, capabilities, free memory, ... |
| Status | `0` | Machine state, print progress, counters, temperatures, ... |

```mermaid
sequenceDiagram
    participant M as Main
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
    loop every 5 s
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

Every incoming message is parsed as JSON and handed to `Main`. The message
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

If the connection fails or closes, `Main` waits 5 seconds and connects again.
The device attributes are requested again after every reconnect.

```mermaid
stateDiagram-v2
    [*] --> Searching
    Searching --> Connecting: printer found
    Searching --> [*]: no printer found
    Connecting --> Running: WebSocket open
    Connecting --> Waiting: connect timeout (5 s)
    Running --> Waiting: closed or error
    Waiting --> Connecting: after 5 s
```
