package com.btsoftware.bios.core.rules

import android.content.Context
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** A notification source entry from notification_sources.json. */
@Serializable
data class NotificationSource(
    val id: String,
    val label: String,
    @SerialName("package_candidates") val packageCandidates: List<String>,
    val verified: Boolean = false,
    @SerialName("verification_method") val verificationMethod: String? = null,
    val evidence: String? = null,
    val enabled: Boolean = false,
    @SerialName("enabled_requires_verification") val enabledRequiresVerification: Boolean = true,
    val purposes: List<String> = emptyList(),
    @SerialName("retention_days") val retentionDays: Int = 30,
    @SerialName("sender_allowlist") val senderAllowlist: List<String> = emptyList(),
)

@Serializable
data class NotificationSourceConfig(
    @SerialName("config_version") val configVersion: Int = 1,
    val schema: String = "btbios.notification_sources.v1",
    val sources: List<NotificationSource> = emptyList(),
)

/**
 * Loads the editable private copy of notification_sources.json. Invalid or
 * unverified configuration fails closed; it never resolves a package by guess.
 */
class NotificationSourceRepository(private val context: Context) {
    private val json = Json {
        ignoreUnknownKeys = false
        coerceInputValues = false
        encodeDefaults = true
    }
    private val privateFile: File
        get() = File(context.filesDir, "config/notification_sources.json")

    fun loadResult(): Result<NotificationSourceConfig> = runCatching {
        val text = if (privateFile.isFile) {
            privateFile.readText()
        } else {
            context.assets.open("notification_sources.json").bufferedReader().use { it.readText() }
        }
        json.decodeFromString(NotificationSourceConfig.serializer(), text).also { validate(it) }
    }.onFailure {
        // Fail closed rather than resolving any source from a malformed file.
    }

    fun load(): NotificationSourceConfig = loadResult().getOrElse { NotificationSourceConfig() }

    /** verified package -> source id, only for enabled verified sources. */
    fun resolvedSources(config: NotificationSourceConfig): Map<String, String> =
        config.sources
            .filter { it.verified && it.enabled }
            .flatMap { src -> src.packageCandidates.map { it to src.id } }
            .toMap()

    fun isVerifiedPackage(config: NotificationSourceConfig, packageName: String): Boolean =
        config.sources.any { it.verified && it.enabled && packageName in it.packageCandidates }

    fun isEnabled(config: NotificationSourceConfig, packageName: String): Boolean =
        isVerifiedPackage(config, packageName)

    /**
     * Records a user's explicit ADB attestation without enabling ingestion.
     * This is not independent verification: the evidence must contain the
     * exact package and no shell command is constructed or executed here.
     * Enablement is a separate, explicit operation below.
     */
    fun recordAdbVerification(
        sourceId: String,
        packageName: String,
        adbEvidence: String,
    ): Result<NotificationSourceConfig> = runCatching {
        val current = loadResult().getOrThrow()
        val source = current.sources.firstOrNull { it.id == sourceId }
            ?: error("Unknown notification source id")
        require(PACKAGE.matches(packageName)) { "Invalid Android package name" }
        require(adbEvidence.isNotBlank() && adbEvidence.length <= 4_000) { "ADB evidence is required (max 4000 chars)" }
        require(adbEvidence.contains(packageName)) { "ADB evidence must contain the exact package name" }
        val candidates = (source.packageCandidates + packageName).distinct()
        val updatedSource = source.copy(
            packageCandidates = candidates,
            verified = true,
            enabled = false,
            verificationMethod = "USER_RECORDED_ADB_DUMPSYS_NOTIFICATION",
            evidence = adbEvidence.trim(),
        )
        val updated = current.copy(
            sources = current.sources.map { if (it.id == sourceId) updatedSource else it }
        )
        validate(updated)
        writeAtomically(updated)
        updated
    }

    /** Explicitly enables an attested source; attestation alone never enables ingestion. */
    fun enableSource(sourceId: String): Result<NotificationSourceConfig> = runCatching {
        val current = loadResult().getOrThrow()
        val source = current.sources.firstOrNull { it.id == sourceId }
            ?: error("Unknown notification source id")
        require(source.verified) { "Source must be verified before enablement" }
        require(source.packageCandidates.isNotEmpty()) { "Verified source requires an exact package" }
        require(!source.evidence.isNullOrBlank()) { "Verified source requires evidence" }
        val updated = current.copy(
            sources = current.sources.map { if (it.id == sourceId) it.copy(enabled = true) else it }
        )
        validate(updated)
        writeAtomically(updated)
        updated
    }

    fun resetToDefaults(): Result<NotificationSourceConfig> = runCatching {
        val text = context.assets.open("notification_sources.json").bufferedReader().use { it.readText() }
        val defaults = json.decodeFromString(NotificationSourceConfig.serializer(), text)
        validate(defaults)
        writeAtomically(defaults)
        defaults
    }

    private fun writeAtomically(config: NotificationSourceConfig) {
        val directory = privateFile.parentFile.apply { mkdirs() }
        require(directory.isDirectory) { "Cannot create private config directory" }
        val partial = File(directory, privateFile.name + ".part")
        partial.writeText(json.encodeToString(NotificationSourceConfig.serializer(), config))
        try {
            Files.move(
                partial.toPath(),
                privateFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(partial.toPath(), privateFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun validate(config: NotificationSourceConfig) {
        require(config.configVersion == 1) { "Unsupported notification-source config version" }
        require(config.schema == "btbios.notification_sources.v1") { "Unsupported notification-source schema" }
        val ids = mutableSetOf<String>()
        val packages = mutableSetOf<String>()
        config.sources.forEach { source ->
            require(SOURCE_ID.matches(source.id) && ids.add(source.id)) { "Invalid/duplicate source id" }
            require(source.label.isNotBlank() && source.label.length <= 120) { "Invalid source label" }
            require(source.packageCandidates.isNotEmpty() || (!source.verified && !source.enabled)) {
                "Verified or enabled source requires an exact package candidate"
            }
            source.packageCandidates.forEach { packageName ->
                require(PACKAGE.matches(packageName)) { "Invalid package candidate" }
                require(packages.add(packageName)) { "Package resolves to multiple sources" }
            }
            require(source.retentionDays in 1..3650) { "Invalid source retention" }
            require(source.purposes.size <= 20 && source.senderAllowlist.size <= 100) { "Source lists are too large" }
            require(!source.enabled || source.verified) { "Enabled sources must be verified" }
            if (source.verified) {
                require(!source.evidence.isNullOrBlank() && source.evidence.length <= 4_000) {
                    "Verified source requires bounded evidence"
                }
                require(!source.verificationMethod.isNullOrBlank()) { "Verified source requires a verification method" }
            }
        }
    }

    companion object {
        private val SOURCE_ID = Regex("^[a-z0-9_]{1,80}$")
        private val PACKAGE = Regex("^[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+$")
    }
}
