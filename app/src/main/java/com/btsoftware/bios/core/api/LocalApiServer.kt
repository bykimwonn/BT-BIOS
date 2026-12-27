package com.btsoftware.bios.core.api

import android.content.Context
import com.btsoftware.bios.core.data.AppDatabase
import com.btsoftware.bios.core.data.ApiRequestLogEntity
import com.btsoftware.bios.core.event.RawSensorEvent
import com.btsoftware.bios.core.event.SourceType
import com.btsoftware.bios.core.execution.ExecutionEngine
import com.btsoftware.bios.core.ingest.IngestController
import com.btsoftware.bios.core.security.ApiTokenManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Minimal loopback HTTP API. It binds only 127.0.0.1:7777, caps requests at
 * 64 KiB, rate-limits authentication, and has no shell/exec/command route.
 */
class LocalApiServer(
    private val context: Context,
    private val db: AppDatabase,
    private val tokens: ApiTokenManager,
    private val execution: ExecutionEngine,
) {
    @Volatile
    var running: Boolean = false
        private set

    private var server: ServerSocket? = null
    private var executor = newExecutor()
    private val authAttempts = mutableMapOf<String, MutableList<Long>>()

    fun start() {
        if (running) return
        if (executor.isShutdown) executor = newExecutor()
        tokens.ensureToken()
        val socket = ServerSocket()
        socket.reuseAddress = true
        socket.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT), 50)
        socket.soTimeout = 1_000
        server = socket
        running = true
        executor.execute { acceptLoop(socket) }
    }

    fun stop() {
        running = false
        runCatching { server?.close() }
        server = null
        executor.shutdownNow()
    }

    private fun newExecutor() = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "btbios-loopback-api").apply { isDaemon = true }
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (running) {
            try {
                val client = socket.accept()
                client.soTimeout = 5_000
                handle(client)
            } catch (_: Exception) {
                if (!running) break
            }
        }
    }

    private fun handle(client: Socket) {
        val started = System.currentTimeMillis()
        var endpoint = "unknown"
        var method = "unknown"
        var status = 500
        var bytesIn = 0
        var responseBody = "{\"error\":\"internal error\"}"
        try {
            client.use { socket ->
                val input = socket.getInputStream().buffered()
                val request = readRequest(input)
                bytesIn = request.body.size
                method = request.method
                endpoint = request.path
                val peer = socket.inetAddress.hostAddress ?: "unknown"
                if (!rateAllowed(peer)) {
                    status = 429
                    responseBody = "{\"error\":\"rate limited\"}"
                } else if (!request.authorized(tokens)) {
                    status = 401
                    responseBody = "{\"error\":\"unauthorized\"}"
                } else {
                    when {
                        method == "GET" && endpoint == "/health" -> {
                            status = 200
                            responseBody = JSONObject()
                                .put("status", "ok")
                                .put("queue", kotlinx.coroutines.runBlocking { db.processingQueueDao().recoverableCount() })
                                .toString()
                        }
                        method == "GET" && endpoint == "/v1/events" -> {
                            status = 200
                            responseBody = eventsJson()
                        }
                        method == "POST" && endpoint == "/v1/events" -> {
                            val event = eventFromJson(JSONObject(request.body.toString(Charsets.UTF_8)))
                            when (val result = kotlinx.coroutines.runBlocking { execution.submitAndWait(event) }) {
                                is IngestController.Result.Accepted -> {
                                    status = 202
                                    responseBody = JSONObject()
                                        .put("accepted", true)
                                        .put("event_id", result.eventId)
                                        .toString()
                                }
                                is IngestController.Result.Duplicate -> {
                                    status = 200
                                    responseBody = JSONObject()
                                        .put("accepted", true)
                                        .put("duplicate", true)
                                        .put("event_id", result.eventId)
                                        .toString()
                                }
                                is IngestController.Result.Rejected -> {
                                    status = 400
                                    responseBody = JSONObject()
                                        .put("accepted", false)
                                        .put("error", result.reason.take(300))
                                        .toString()
                                }
                            }
                        }
                        else -> {
                            // Deliberately no shell, exec, command, or arbitrary
                            // intent endpoint exists in this server.
                            status = 404
                            responseBody = "{\"error\":\"not found\"}"
                        }
                    }
                }
                writeResponse(socket, status, responseBody)
            }
        } catch (e: Exception) {
            status = if (status == 500) 400 else status
            responseBody = JSONObject().put("error", (e.message ?: "bad request").take(200)).toString()
            runCatching { writeResponse(client, status, responseBody) }
        } finally {
            runCatching {
                kotlinx.coroutines.runBlocking {
                    db.apiRequestLogDao().insert(
                        ApiRequestLogEntity(
                            requestId = UUID.randomUUID().toString(),
                            callerPackage = null,
                            callerCertSha256 = null,
                            endpoint = endpoint.take(200),
                            method = method.take(20),
                            statusCode = status,
                            bytesIn = bytesIn,
                            bytesOut = responseBody.toByteArray().size,
                            latencyMs = System.currentTimeMillis() - started,
                            errorCode = if (status >= 400) status.toString() else null,
                            createdAtUtcMillis = System.currentTimeMillis(),
                        )
                    )
                }
            }
        }
    }

    private fun eventsJson(): String {
        val array = JSONArray()
        // This method is called from the API worker, never the main thread.
        val events = kotlinx.coroutines.runBlocking { db.eventDao().recentSnapshot(100) }
        events.forEach { event ->
            array.put(
                JSONObject()
                    .put("event_id", event.eventId)
                    .put("source_type", event.sourceType)
                    .put("source_package", event.sourcePackage)
                    .put("title", event.title)
                    .put("event_time_utc_millis", event.eventTimeUtcMillis)
                    .put("outcome", event.outcome),
            )
        }
        return array.toString()
    }

    private fun eventFromJson(json: JSONObject): RawSensorEvent {
        val source = SourceType.valueOf(json.optString("source_type", "MANUAL").uppercase())
        return RawSensorEvent(
            idempotencyKey = json.optString("idempotency_key").ifBlank { UUID.randomUUID().toString() },
            sourceType = source,
            sourcePackage = json.optString("source_package", null),
            senderKey = json.optString("sender_key", null),
            senderDisplay = json.optString("sender_display", null),
            title = json.optString("title", null),
            body = json.optString("body", null),
            eventTimeUtcMillis = json.optLong("event_time_utc_millis", System.currentTimeMillis()),
        )
    }

    private fun rateAllowed(peer: String): Boolean {
        val now = System.currentTimeMillis()
        val window = authAttempts.getOrPut(peer) { mutableListOf() }
        window.removeAll { it < now - 60_000 }
        if (window.size >= 10) return false
        window.add(now)
        return true
    }

    private data class HttpRequest(
        val method: String,
        val path: String,
        val body: ByteArray,
        val authorization: String?,
    ) {
        fun authorized(tokens: ApiTokenManager): Boolean {
            val expected = authorization?.removePrefix("Bearer ") ?: return false
            return tokens.matches(expected)
        }
    }

    private fun readRequest(input: InputStream): HttpRequest {
        val requestLine = readLine(input) ?: error("Empty request")
        val parts = requestLine.split(" ")
        require(parts.size >= 2) { "Malformed request line" }
        val method = parts[0].uppercase()
        val path = parts[1].substringBefore('?')
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = readLine(input) ?: error("Truncated headers")
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) headers[line.substring(0, colon).lowercase()] = line.substring(colon + 1).trim()
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        require(length in 0..MAX_BODY_BYTES) { "Request body too large" }
        val body = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val count = input.read(body, offset, length - offset)
            if (count < 0) error("Truncated body")
            offset += count
        }
        return HttpRequest(method, path, body, headers["authorization"])
    }

    private fun readLine(input: InputStream): String? {
        val output = ByteArrayOutputStream()
        while (output.size() <= MAX_HEADER_BYTES) {
            val value = input.read()
            if (value < 0) return if (output.size() == 0) null else output.toString(Charsets.ISO_8859_1.name())
            if (value == '\n'.code) return output.toString(Charsets.ISO_8859_1.name()).trimEnd('\r')
            output.write(value)
        }
        error("Header line too long")
    }

    private fun writeResponse(socket: Socket, status: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val reason = when (status) {
            200 -> "OK"
            202 -> "Accepted"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            429 -> "Too Many Requests"
            else -> "Error"
        }
        val header = "HTTP/1.1 $status $reason\r\nContent-Type: application/json\r\n" +
            "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        socket.getOutputStream().apply {
            write(header.toByteArray(Charsets.ISO_8859_1))
            write(bytes)
            flush()
        }
    }

    companion object {
        const val PORT = 7777
        private const val MAX_BODY_BYTES = 64 * 1024
        private const val MAX_HEADER_BYTES = 8 * 1024
    }
}
