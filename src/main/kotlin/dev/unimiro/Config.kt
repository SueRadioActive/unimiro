package dev.unimiro

import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties

/**
 * Settings from `unimiro.properties`. Missing file or keys fall back to the defaults below.
 * Lookup order: explicit path, `./unimiro.properties`, `~/.config/unimiro/unimiro.properties`.
 */
data class Config(
    /** Printer IP; null means "find it via UDP broadcast". */
    val printerIp: String? = null,
    val discoveryTarget: String = "255.255.255.255",
    val discoveryPort: Int = 3000,
    val discoveryTimeoutMs: Int = 3000,
    val sdcpPort: Int = 3030,
    val refreshSeconds: Long = 5,
    val connectTimeoutSeconds: Long = 5,
    val reconnectDelaySeconds: Long = 5,
    val clearScreen: Boolean = true,
) {
    companion object {
        const val FILE_NAME = "unimiro.properties"

        fun load(explicit: Path? = null): Config {
            val candidates =
                listOfNotNull(
                    explicit,
                    Path.of(FILE_NAME),
                    Path.of(System.getProperty("user.home"), ".config", "unimiro", FILE_NAME),
                )
            val file =
                if (explicit != null) {
                    require(Files.isRegularFile(explicit)) { "Config file not found: $explicit" }
                    explicit
                } else {
                    candidates.firstOrNull { Files.isRegularFile(it) }
                } ?: return Config()
            val props = Properties()
            Files.newBufferedReader(file).use(props::load)
            return from(props)
        }

        internal fun from(props: Properties): Config {
            val d = Config()

            fun str(key: String) = props.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() }

            fun <T : Any> value(
                key: String,
                default: T,
                parse: (String) -> T?,
            ): T {
                val raw = str(key) ?: return default
                return parse(raw) ?: throw IllegalArgumentException("Invalid value for '$key': $raw")
            }

            fun positiveInt(
                key: String,
                default: Int,
            ) = value(key, default) { it.toIntOrNull()?.takeIf { n -> n > 0 } }

            fun positiveLong(
                key: String,
                default: Long,
            ) = value(key, default) { it.toLongOrNull()?.takeIf { n -> n > 0 } }
            return Config(
                printerIp = str("printer.ip"),
                discoveryTarget = str("discovery.target") ?: d.discoveryTarget,
                discoveryPort = positiveInt("discovery.port", d.discoveryPort),
                discoveryTimeoutMs = positiveInt("discovery.timeout-ms", d.discoveryTimeoutMs),
                sdcpPort = positiveInt("sdcp.port", d.sdcpPort),
                refreshSeconds = positiveLong("sdcp.refresh-seconds", d.refreshSeconds),
                connectTimeoutSeconds = positiveLong("sdcp.connect-timeout-seconds", d.connectTimeoutSeconds),
                reconnectDelaySeconds = positiveLong("sdcp.reconnect-delay-seconds", d.reconnectDelaySeconds),
                clearScreen = value("display.clear-screen", d.clearScreen) { it.lowercase().toBooleanStrictOrNull() },
            )
        }
    }
}
