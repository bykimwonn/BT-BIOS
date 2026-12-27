package com.btsoftware.bios.core.ai

import android.content.Context
import android.os.Build
import com.btsoftware.bios.core.data.AppDatabase
import com.btsoftware.bios.core.data.ModelMetadataEntity
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** Runtime boundary: deterministic features never depend on this interface. */
interface LlmRuntime {
    val available: Boolean
    val backendName: String
    suspend fun ask(prompt: String, systemInstruction: String, maxOutputTokens: Int = 256): Result<String>
    /** Serialized with inference so native engine/conversation handles are never closed mid-request. */
    suspend fun close()
}

class NoOpRuntime : LlmRuntime {
    override val available: Boolean get() = false
    override val backendName: String get() = "none"
    override suspend fun ask(prompt: String, systemInstruction: String, maxOutputTokens: Int): Result<String> =
        Result.failure(IllegalStateException("No on-device model is loaded"))
    override suspend fun close() = Unit
}

/**
 * Single-owner LiteRT-LM runtime. Engine initialization and every native call
 * are serialized; a conversation is created and closed once per request.
 */
class LitertLmRuntime(
    private val context: Context,
    private val db: AppDatabase,
) : LlmRuntime {
    private val mutex = Mutex()
    @Volatile private var engine: Engine? = null
    @Volatile private var activeConversation: Conversation? = null
    @Volatile private var modelPath: String? = null
    @Volatile override var backendName: String = "none"
        private set

    override val available: Boolean get() = engine?.isInitialized() == true

    suspend fun load(path: String, useGpu: Boolean = false): Result<Unit> = mutex.withLock {
        try {
            val file = File(path).canonicalFile
            val modelsRoot = File(context.filesDir, "models").canonicalFile
            require(file.isFile && file.name == "model.litertlm" &&
                file.parentFile?.parentFile == modelsRoot) {
                "Select a model downloaded into app-private storage"
            }
            require(file.length() in 1..ModelDownloader.MAX_MODEL_BYTES) {
                "Model is empty or exceeds the download size limit"
            }
            require(supportedAbi()) { "LiteRT-LM requires arm64-v8a or x86_64 ABI" }
            val actualHash = sha256(file)
            val sidecar = File(file.parentFile, "model.sha256").canonicalFile
            require(sidecar.parentFile == file.parentFile) { "Invalid model checksum sidecar path" }
            require(sidecar.isFile && sidecar.length() <= 128) {
                "Model must come from the checksum-verified downloader"
            }
            val expectedHash = sidecar.readText().trim()
            require(expectedHash.matches(Regex("^[0-9a-fA-F]{64}$")) &&
                expectedHash.equals(actualHash, true)) {
                "Model SHA-256 does not match the verified download metadata"
            }
            val modelId = file.parentFile.name
            require(modelId.matches(Regex("^[A-Za-z0-9_-]{1,64}$"))) { "Invalid downloaded model id" }
            // The sidecar is written only by ModelDownloader after hash
            // verification. It also permits an explicit, verified replacement;
            // changing the model without changing that sidecar is rejected above.
            releaseLocked()
            val attempts = if (useGpu) listOf(Backend.GPU(), Backend.CPU(threadCount = 2))
            else listOf(Backend.CPU(threadCount = 2))
            val failures = mutableListOf<String>()
            attempts.forEach { backend ->
                if (engine != null) return@forEach
                val candidate = Engine(
                    EngineConfig(
                        modelPath = file.absolutePath,
                        backend = backend,
                        cacheDir = context.cacheDir.absolutePath,
                        speculativeDecodingConfig = SpeculativeDecodingConfig(SpeculativeDecodingMode.OFF),
                    )
                )
                try {
                    // initialize() blocks and can take several seconds.
                    withContext(Dispatchers.IO) { candidate.initialize() }
                    engine = candidate
                    backendName = backend.name
                    modelPath = file.absolutePath
                    db.modelMetadataDao().replaceActive(
                        ModelMetadataEntity(
                            modelId = modelId,
                            runtime = "LiteRT-LM",
                            version = "0.19.1",
                            sha256 = actualHash,
                            licence = "Check the model repository licence before use",
                            sizeBytes = file.length(),
                            contextWindow = null,
                            loadedAtUtcMillis = System.currentTimeMillis(),
                            lastBenchmarkJson = null,
                            schemaValidRate = null,
                            isActive = true,
                        )
                    )
                    return@withLock Result.success(Unit)
                } catch (e: CancellationException) {
                    engine = null
                    backendName = "none"
                    modelPath = null
                    runCatching { candidate.close() }
                    throw e
                } catch (e: Exception) {
                    engine = null
                    backendName = "none"
                    modelPath = null
                    // Engine.close() requires a successfully initialized engine;
                    // runCatching also covers a partially failed native init.
                    runCatching { candidate.close() }
                    failures += "${backend.name}: ${e.message ?: e.javaClass.simpleName}"
                }
            }
            Result.failure(IllegalStateException("Model could not be loaded (${failures.joinToString("; ")})"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun ask(
        prompt: String,
        systemInstruction: String,
        maxOutputTokens: Int,
    ): Result<String> {
        val boundedPrompt = prompt.take(MAX_INPUT_CHARS)
        return mutex.withLock {
            try {
                val current = engine ?: error("No model loaded")
                val outputLimit = maxOutputTokens.coerceIn(1, 512)
                val config = ConversationConfig(
                    systemInstruction = Contents.of(systemInstruction.take(1_000)),
                    samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.0),
                    maxOutputToken = outputLimit,
                    speculativeDecodingConfig = SpeculativeDecodingConfig(SpeculativeDecodingMode.OFF),
                )
                val conversation = current.createConversation(config)
                activeConversation = conversation
                val output = StringBuilder()
                var exceeded = false
                try {
                    withContext(Dispatchers.IO) {
                        conversation.sendMessageAsync(boundedPrompt).takeWhile { chunk ->
                            val text = chunk.toString()
                            if (output.length + text.length > MAX_OUTPUT_CHARS) {
                                exceeded = true
                                false
                            } else {
                                output.append(text)
                                true
                            }
                        }.collect { }
                    }
                    if (exceeded) {
                        runCatching { conversation.cancelProcess() }
                        error("Model output exceeds the bounded output budget; no partial output used")
                    }
                    Result.success(output.toString())
                } catch (e: CancellationException) {
                    runCatching { conversation.cancelProcess() }
                    throw e
                } finally {
                    activeConversation = null
                    // The Flow API closes onDone; close is idempotent here only
                    // through runCatching because that API may already have closed it.
                    runCatching { conversation.close() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    suspend fun unload() = mutex.withLock {
        releaseLocked()
        db.modelMetadataDao().active()?.let {
            db.modelMetadataDao().upsert(it.copy(isActive = false))
        }
    }

    private fun releaseLocked() {
        val conversation = activeConversation
        activeConversation = null
        conversation?.let {
            runCatching { it.cancelProcess() }
            runCatching { it.close() }
        }
        val oldEngine = engine
        engine = null
        backendName = "none"
        modelPath = null
        oldEngine?.let { runCatching { it.close() } }
    }

    override suspend fun close() = mutex.withLock {
        releaseLocked()
    }

    private fun supportedAbi(): Boolean = Build.SUPPORTED_ABIS.any {
        it.equals("arm64-v8a", true) || it.equals("x86_64", true)
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val MAX_INPUT_CHARS = 4_000
        const val MAX_OUTPUT_CHARS = 4_096
    }
}
