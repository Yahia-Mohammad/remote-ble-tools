package dev.warsha.remoteble.tools.core

import dev.warsha.remoteble.protocol.AgentFingerprint
import kotlin.time.Duration
import kotlinx.serialization.Serializable

@Serializable
data class FileConfig(
    val schemaVersion: Int = 1,
    val agent: AgentConfig = AgentConfig(),
    val defaults: DefaultsConfig = DefaultsConfig(),
    val policy: PolicyConfig = PolicyConfig(),
    val profiles: Map<String, ProfileConfig> = emptyMap(),
)

@Serializable
data class ProfileConfig(
    val agent: AgentProfileConfig? = null,
    val defaults: DefaultsProfileConfig? = null,
    val policy: PolicyProfileConfig? = null,
)

@Serializable
data class AgentProfileConfig(
    val endpoint: String? = null,
    val tokenEnvironmentVariable: String? = null,
    val clientId: String? = null,
    val operatorTokenEnvironmentVariable: String? = null,
    val fingerprint: String? = null,
    val allowCleartext: Boolean? = null,
)

@Serializable
data class DefaultsProfileConfig(val scanDuration: String? = null, val operationTimeout: String? = null, val output: String? = null, val logLevel: String? = null, val logDirectory: String? = null)

@Serializable
data class PolicyProfileConfig(
    val readOnly: Boolean? = null,
    val maximumWriteBytes: Int? = null,
    val maximumNotificationCount: Int? = null,
    val allowUnboundedStreams: Boolean? = null,
    val writeRules: List<WriteRuleConfig>? = null,
    val maximumWritesPerWindow: Int? = null,
    val writeRateWindow: String? = null,
)

@Serializable
data class AgentConfig(
    val endpoint: String = "ws://127.0.0.1:8080/agent",
    val tokenEnvironmentVariable: String = "REMOTE_BLE_TOKEN",
    val clientId: String? = null,
    val operatorTokenEnvironmentVariable: String? = null,
    /**
     * The agent's TLS identity, `sha256:<64 hex>`, as RemoteBLE 0.14+ agents print it. Pins a
     * `wss://` [endpoint]: the agent is trusted exactly when its key hashes to this, with no
     * certificate authority consulted. Not a secret.
     */
    val fingerprint: String? = null,
    /**
     * Silences the warning for a bearer token sent over `ws://` to a host other than loopback.
     * For networks that already encrypt the link (a VPN, a tailnet, an SSH tunnel); it does not
     * encrypt anything itself.
     */
    val allowCleartext: Boolean = false,
)

@Serializable
data class DefaultsConfig(
    val scanDuration: String = "5s",
    val operationTimeout: String = "20s",
    val output: String = "human",
    val logLevel: String = "audit",
    val logDirectory: String? = null,
)

@Serializable
data class PolicyConfig(
    val readOnly: Boolean = true,
    val maximumWriteBytes: Int = 64,
    val maximumNotificationCount: Int = 1000,
    val allowUnboundedStreams: Boolean = false,
    val writeRules: List<WriteRuleConfig> = emptyList(),
    val maximumWritesPerWindow: Int = 60,
    val writeRateWindow: String = "60s",
)

/** A local advisory allowlist entry. Every routing value is exact; wildcards are not supported. */
@Serializable
data class WriteRuleConfig(
    val endpoint: String,
    val device: String,
    val serviceUuid: String,
    val characteristicUuid: String,
    val maximumBytes: Int,
    val withResponse: Set<Boolean>,
)

data class ResolvedConfig(
    val agent: AgentConfig,
    val scanDuration: Duration,
    val operationTimeout: Duration,
    val policy: PolicyConfig,
)

fun FileConfig.withProfile(name: String?): FileConfig {
    if (name == null) return this
    val profile = profiles[name] ?: throw CliFailure(ExitCode.USAGE, "Unknown configuration profile '$name'")
    return copy(
        agent = profile.agent?.mergeOnto(agent) ?: agent,
        defaults = profile.defaults?.mergeOnto(defaults) ?: defaults,
        policy = profile.policy?.mergeOnto(policy) ?: policy,
    )
}

private fun AgentProfileConfig.mergeOnto(base: AgentConfig) = AgentConfig(
    endpoint = endpoint ?: base.endpoint,
    tokenEnvironmentVariable = tokenEnvironmentVariable ?: base.tokenEnvironmentVariable,
    clientId = clientId ?: base.clientId,
    operatorTokenEnvironmentVariable = operatorTokenEnvironmentVariable ?: base.operatorTokenEnvironmentVariable,
    fingerprint = fingerprint ?: base.fingerprint,
    allowCleartext = allowCleartext ?: base.allowCleartext,
)

private fun DefaultsProfileConfig.mergeOnto(base: DefaultsConfig) = DefaultsConfig(
    scanDuration = scanDuration ?: base.scanDuration,
    operationTimeout = operationTimeout ?: base.operationTimeout,
    output = output ?: base.output,
    logLevel = logLevel ?: base.logLevel,
    logDirectory = logDirectory ?: base.logDirectory,
)

private fun PolicyProfileConfig.mergeOnto(base: PolicyConfig) = PolicyConfig(
    readOnly = readOnly ?: base.readOnly,
    maximumWriteBytes = maximumWriteBytes ?: base.maximumWriteBytes,
    maximumNotificationCount = maximumNotificationCount ?: base.maximumNotificationCount,
    allowUnboundedStreams = allowUnboundedStreams ?: base.allowUnboundedStreams,
    writeRules = writeRules ?: base.writeRules,
    maximumWritesPerWindow = maximumWritesPerWindow ?: base.maximumWritesPerWindow,
    writeRateWindow = writeRateWindow ?: base.writeRateWindow,
)

fun FileConfig.resolve(
    endpointOverride: String? = null,
    clientIdOverride: String? = null,
    fingerprintOverride: String? = null,
): ResolvedConfig =
    ResolvedConfig(
        agent = agent.copy(
            endpoint = endpointOverride ?: agent.endpoint,
            clientId = (clientIdOverride ?: agent.clientId)?.let(::validateClientIdentity),
            fingerprint = (fingerprintOverride ?: agent.fingerprint)?.let(::validateFingerprint),
        ).also(::validateEndpointPin),
        scanDuration = Duration.parse(defaults.scanDuration),
        operationTimeout = Duration.parse(defaults.operationTimeout),
        policy = policy,
    )

fun PolicyConfig.allowsWrite(
    endpoint: String,
    device: String,
    serviceUuid: String,
    characteristicUuid: String,
    payloadBytes: Int,
    withResponse: Boolean,
): Boolean {
    if (payloadBytes > maximumWriteBytes) return false
    // Enabling writes is deliberately not an allow-all switch. An empty local allowlist is a
    // configuration mistake that must not reach the radio.
    if (writeRules.isEmpty()) return false
    return writeRules.any { rule ->
        rule.endpoint == endpoint &&
            rule.device == device &&
            runCatching { normalizeUuid(rule.serviceUuid) == normalizeUuid(serviceUuid) }.getOrDefault(false) &&
            runCatching { normalizeUuid(rule.characteristicUuid) == normalizeUuid(characteristicUuid) }.getOrDefault(false) &&
            payloadBytes <= rule.maximumBytes &&
            withResponse in rule.withResponse
    }
}

/** Normalizes a configured fingerprint to the lower-case form agents print, or refuses it. */
fun validateFingerprint(value: String): String =
    AgentFingerprint.parseOrNull(value)?.toString()
        ?: throw CliFailure(ExitCode.USAGE, "agent.fingerprint must be sha256: followed by 64 hex digits, got '$value'")

/**
 * A fingerprint pins a TLS key, so it means nothing on a cleartext endpoint. Refusing the pair
 * catches the likelier mistake: an agent switched to `--tls` while the endpoint still says `ws://`.
 */
fun validateEndpointPin(agent: AgentConfig) {
    if (agent.fingerprint != null && !agent.endpoint.trim().startsWith("wss://", ignoreCase = true)) {
        throw CliFailure(ExitCode.USAGE, "agent.fingerprint pins a wss:// agent, but the endpoint is ${agent.endpoint}")
    }
}

/**
 * The warning owed when a bearer token is about to cross the network unencrypted, or `null` when
 * the endpoint is `wss://`, is loopback, or [AgentConfig.allowCleartext] says the network already
 * protects it. Names only the host: the endpoint itself may carry credentials.
 *
 * A warning rather than a refusal: phone agents can run with encryption off, the Linux native
 * executable cannot open `wss://` at all, and `ws://` across a tailnet or tunnel is already
 * encrypted by the network.
 */
fun cleartextTokenWarning(agent: AgentConfig): String? {
    if (agent.allowCleartext || agent.endpoint.trim().startsWith("wss://", ignoreCase = true)) return null
    val host = endpointHost(agent.endpoint)
    if (host != null && isLoopbackHost(host)) return null
    return "warning: the agent token is sent unencrypted to ${host ?: "the configured endpoint"}. " +
        "Use a wss:// endpoint with agent.fingerprint (on Linux, the JVM distribution supports wss://), " +
        "or set agent.allowCleartext: true if a VPN, tailnet, or SSH tunnel already encrypts this link."
}

/** The host of a `scheme://[userinfo@]host[:port]/...` endpoint, lower-cased and unbracketed. */
internal fun endpointHost(endpoint: String): String? {
    val afterScheme = endpoint.trim().substringAfter("://", missingDelimiterValue = "")
    val authority = afterScheme.takeWhile { it != '/' && it != '?' && it != '#' }.substringAfterLast('@')
    val host = if (authority.startsWith('[')) {
        authority.substringAfter('[').substringBefore(']', missingDelimiterValue = "")
    } else {
        authority.substringBefore(':')
    }
    return host.lowercase().takeIf { it.isNotEmpty() }
}

internal fun isLoopbackHost(host: String): Boolean {
    if (host == "localhost" || host.endsWith(".localhost")) return true
    if (host == "::1" || host == "0:0:0:0:0:0:0:1") return true
    val octets = host.split('.')
    return octets.size == 4 && octets[0] == "127" && octets.all { octet -> octet.toIntOrNull()?.let { it in 0..255 } == true }
}
