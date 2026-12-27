package com.btsoftware.bios.core.ai

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Bounded, checksum-verified model download to app-private storage. */
class ModelDownloader(private val context: Context) {
    data class Request(val url: String, val expectedSha256: String, val modelId: String)

    fun download(request: Request, onProgress: (Long, Long?) -> Unit = { _, _ -> }): Result<File> = runCatching {
        val initialUri = validateUrl(request.url, requireResolvePath = true)
        require(request.expectedSha256.matches(Regex("^[0-9a-fA-F]{64}$"))) {
            "A 64-character SHA-256 from the model repository is required"
        }
        require(request.modelId.matches(Regex("^[A-Za-z0-9_-]{1,64}$"))) { "Invalid model id" }
        val directory = File(context.filesDir, "models/${request.modelId}")
        require(directory.isDirectory || directory.mkdirs()) { "Cannot create model directory" }
        val destination = File(directory, "model.litertlm")
        val partial = File(directory, "model.litertlm.part")
        val sidecar = File(directory, "model.sha256")
        val partialSidecar = File(directory, "model.sha256.part")
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        var expectedLength: Long? = null
        var current = initialUri
        var response: HttpURLConnection? = null
        var downloadComplete = false
        var finalized = false
        try {
            for (redirect in 0..MAX_REDIRECTS) {
                val connection = current.toURL().openConnection() as HttpURLConnection
                response = connection
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 30_000
                connection.readTimeout = 30_000
                connection.requestMethod = "GET"
                connection.setRequestProperty("Accept", "application/octet-stream")
                val code = connection.responseCode
                if (code in REDIRECTS) {
                    val location = connection.getHeaderField("Location") ?: error("Redirect without Location")
                    current = validateUrl(current.resolve(location).toString(), requireResolvePath = false)
                    connection.disconnect()
                    response = null
                    continue
                }
                require(code == HttpURLConnection.HTTP_OK) { "Model server returned HTTP $code" }
                expectedLength = connection.contentLengthLong.takeIf { it > 0 }
                require(expectedLength == null || expectedLength!! <= MAX_MODEL_BYTES) { "Model is too large" }
                connection.inputStream.buffered().use { input ->
                    partial.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= MAX_MODEL_BYTES) { "Model exceeds size limit" }
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                            onProgress(total, expectedLength)
                        }
                    }
                }
                connection.disconnect()
                response = null
                downloadComplete = true
                break
            }
            require(downloadComplete) { "Too many model-download redirects" }
            require(total > 0) { "Downloaded model is empty" }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            require(actual.equals(request.expectedSha256, true)) { "SHA-256 mismatch; partial file deleted" }

            // Write and rename the checksum only after the complete model has
            // passed verification. No unverified model becomes loadable.
            partialSidecar.outputStream().buffered().use { it.write("$actual\n".toByteArray()) }
            commitVerifiedFiles(partial, destination, partialSidecar, sidecar)
            finalized = true
            destination
        } finally {
            response?.disconnect()
            if (!finalized) {
                partial.delete()
                partialSidecar.delete()
            }
        }
    }

    /** Replaces model + checksum together, restoring the previous pair on failure. */
    private fun commitVerifiedFiles(
        partialModel: File,
        destination: File,
        partialSidecar: File,
        sidecar: File,
    ) {
        val modelBackup = File(destination.parentFile, "model.litertlm.previous")
        val sidecarBackup = File(sidecar.parentFile, "model.sha256.previous")
        modelBackup.delete()
        sidecarBackup.delete()
        var modelBackedUp = false
        var sidecarBackedUp = false
        var modelInstalled = false
        var sidecarInstalled = false
        try {
            if (destination.exists()) {
                moveReplacing(destination, modelBackup)
                modelBackedUp = true
            }
            if (sidecar.exists()) {
                moveReplacing(sidecar, sidecarBackup)
                sidecarBackedUp = true
            }
            moveReplacing(partialModel, destination)
            modelInstalled = true
            moveReplacing(partialSidecar, sidecar)
            sidecarInstalled = true
            modelBackup.delete()
            sidecarBackup.delete()
        } catch (e: Exception) {
            if (sidecarInstalled) sidecar.delete()
            if (modelInstalled) destination.delete()
            if (modelBackedUp) moveReplacing(modelBackup, destination)
            if (sidecarBackedUp) moveReplacing(sidecarBackup, sidecar)
            throw e
        }
    }

    private fun moveReplacing(from: File, to: File) {
        try {
            Files.move(
                from.toPath(),
                to.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    fun installedModels(): List<File> =
        File(context.filesDir, "models").listFiles()?.mapNotNull { dir ->
            val model = File(dir, "model.litertlm")
            val sidecar = File(dir, "model.sha256")
            val validSidecar = runCatching {
                sidecar.isFile && sidecar.length() <= 128 &&
                    sidecar.readText().trim().matches(Regex("^[0-9a-fA-F]{64}$"))
            }.getOrDefault(false)
            if (model.isFile && validSidecar) model else null
        }?.sortedBy { it.parentFile.name } ?: emptyList()

    private fun validateUrl(value: String, requireResolvePath: Boolean): URI {
        val uri = URI(value)
        require(uri.scheme.equals("https", true)) { "Model download must use HTTPS" }
        require(uri.userInfo == null) { "Model URLs must not contain credentials" }
        val host = uri.host?.lowercase()
        require(host != null && host in ALLOWED_HOSTS) { "Model host is not allowlisted" }
        if (requireResolvePath) require(uri.path?.contains("/resolve/") == true) {
            "Use a Hugging Face /resolve/ model URL"
        }
        return uri
    }

    companion object {
        const val MAX_MODEL_BYTES = 1_000_000_000L
        private const val MAX_REDIRECTS = 5
        private val REDIRECTS = setOf(301, 302, 303, 307, 308)
        private val ALLOWED_HOSTS = setOf(
            "huggingface.co",
            "cdn-lfs.huggingface.co",
            "cas-bridge.xethub.hf.co",
        )
    }
}
