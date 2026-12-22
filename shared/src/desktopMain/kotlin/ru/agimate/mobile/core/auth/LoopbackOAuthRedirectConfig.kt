package ru.agimate.mobile.core.auth

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.getString
import ru.agimate.mobile.core.platform.Crypto
import ru.agimate.mobile.shared.generated.resources.Res
import ru.agimate.mobile.shared.generated.resources.oauth_callback_done

/**
 * Desktop-сторона возврата браузерного входа/привязки: временный HTTP-listener только на
 * `127.0.0.1` с эфемерным портом и случайным `state` на каждый круг.
 *
 * Listener живёт один круг: принимает ровно один валидный `GET /callback`, отдаёт полный URL
 * колбэка в [callbacks] и закрывается. Закрывается также по [closeRound], таймауту и замене круга.
 * URL, `state` и код нигде не логируются.
 */
class LoopbackOAuthRedirectConfig(
    private val crypto: Crypto,
    private val scope: CoroutineScope,
    private val timeoutMillis: Long = ROUND_TIMEOUT_MS,
) : OAuthRedirectConfig {

    private val lock = Any()
    private var currentRound: Round? = null
    private val callbackChannel = Channel<String>(Channel.BUFFERED)

    override val callbacks: Flow<String> = callbackChannel.receiveAsFlow()

    override val acceptsLoopbackRedirects: Boolean = true

    override suspend fun openRound(): String {
        closeRound()
        drainCallbacks()

        val state = crypto.base64UrlNoPad(crypto.randomBytes(STATE_BYTES))
        val server = ServerSocket()
        server.bind(InetSocketAddress(LOOPBACK_ADDRESS, 0))
        val port = server.localPort
        val round = Round(
            port = port,
            state = state,
            redirectUri = "http://127.0.0.1:$port$CALLBACK_PATH?state=$state",
            server = server,
        )
        // LAZY + invokeOnCompletion: если scope уже отменён, тело serve может не выполниться,
        // и его finally не закроет listener. Завершение задачи (в том числе до старта) обязано
        // закрыть сокеты в любом случае, иначе порт остался бы открытым навсегда.
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) { serve(round) }
        synchronized(lock) {
            currentRound = round
            round.job = job
        }
        job.invokeOnCompletion { closeRoundSockets(round) }
        job.start()
        if (!job.isActive) {
            closeRound()
            throw CancellationException("scope cancelled")
        }
        return round.redirectUri
    }

    override fun closeRound() {
        val round = synchronized(lock) {
            val current = currentRound
            currentRound = null
            current?.finished = true
            current
        } ?: return
        closeRoundSockets(round)
        round.job?.cancel()
    }

    /** Убирает недоставленные колбэки прошлого круга, чтобы они не всплыли в новом. */
    private fun drainCallbacks() {
        while (callbackChannel.tryReceive().isSuccess) {
            // намеренно пусто: старые URL больше не относятся ни к одному ожидающему кругу
        }
    }

    private suspend fun serve(round: Round) {
        try {
            withTimeoutOrNull(timeoutMillis) {
                supervisorScope {
                    // Blocking accept/read не реагируют на отмену корутин: при таймауте или
                    // closeRound сокеты закрывает этот наблюдатель, иначе приём и обработчики
                    // держали бы listener до soTimeout.
                    val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                        try {
                            awaitCancellation()
                        } finally {
                            closeRoundSockets(round)
                        }
                    }
                    try {
                        acceptLoop(round)
                    } finally {
                        watcher.cancel()
                        closeRoundSockets(round)
                    }
                }
            }
        } finally {
            closeRoundSockets(round)
        }
    }

    private suspend fun CoroutineScope.acceptLoop(round: Round) {
        while (isActive) {
            val socket = try {
                round.server.accept()
            } catch (_: IOException) {
                break
            }
            when (registerConnection(round, socket)) {
                Admission.ACCEPTED -> launch(Dispatchers.IO) {
                    handleConnection(round, socket)
                }

                Admission.BUSY -> closeQuietly(socket)

                Admission.FINISHED -> {
                    closeQuietly(socket)
                    break
                }
            }
        }
    }

    private fun registerConnection(round: Round, socket: Socket): Admission = synchronized(lock) {
        when {
            round.finished || currentRound !== round -> Admission.FINISHED
            round.connections.size >= MAX_CONNECTIONS -> Admission.BUSY
            else -> {
                round.connections += socket
                Admission.ACCEPTED
            }
        }
    }

    private suspend fun handleConnection(round: Round, socket: Socket) {
        try {
            socket.soTimeout = SOCKET_TIMEOUT_MS
            val request = readRequest(socket)
            if (request == null) {
                writeError(socket, 400, "Bad Request")
                return
            }
            when (val outcome = validate(round, request)) {
                is Outcome.Invalid -> writeError(socket, outcome.status, outcome.reason)
                is Outcome.Valid -> deliver(round, socket, outcome.url)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Ошибка отдельного соединения не должна ронять приём круга.
        } finally {
            synchronized(lock) { round.connections -= socket }
            closeQuietly(socket)
        }
    }

    private suspend fun deliver(round: Round, socket: Socket, url: String) {
        val body = getString(Res.string.oauth_callback_done)
        // Сокет ответа снимается с учёта под тем же lock, что и закрытие круга: ни таймаут, ни
        // closeRound из обработчика колбэка не закроют его посреди записи 200 браузеру. URL
        // кладётся в очередь здесь же и раньше ответа — к моменту, когда новый круг сможет
        // открыться, старый колбэк уже в очереди (и будет вычищен drainCallbacks при открытии).
        val accepted = synchronized(lock) {
            if (round.finished || currentRound !== round) {
                false
            } else {
                round.finished = true
                if (currentRound === round) currentRound = null
                round.connections -= socket
                callbackChannel.trySend(url)
                true
            }
        }
        if (!accepted) {
            writeError(socket, 400, "Bad Request")
            return
        }
        try {
            writeResponse(socket, 200, "OK", body)
        } catch (_: IOException) {
            // Браузер уже ушёл, но валидный колбэк пришёл — он уже доставлен в очередь.
        } finally {
            closeRoundSockets(round)
        }
    }

    private fun validate(round: Round, request: ParsedRequest): Outcome {
        val questionMark = request.target.indexOf('?')
        val rawPath = if (questionMark < 0) request.target else request.target.substring(0, questionMark)
        val rawQuery = if (questionMark < 0) "" else request.target.substring(questionMark + 1)
        if (rawPath != CALLBACK_PATH) return Outcome.Invalid(404, "Not Found")
        if (request.method != "GET") return Outcome.Invalid(405, "Method Not Allowed")
        val expectedHost = "$LOOPBACK_HOST:${round.port}"
        if (request.host == null || !request.host.equals(expectedHost, ignoreCase = true)) {
            return Outcome.Invalid(400, "Bad Request")
        }
        val parameters = parseQuery(rawQuery) ?: return Outcome.Invalid(400, "Bad Request")
        val state = parameters["state"] ?: return Outcome.Invalid(400, "Bad Request")
        val stateMatches = MessageDigest.isEqual(
            round.state.toByteArray(Charsets.UTF_8),
            state.toByteArray(Charsets.UTF_8),
        )
        if (!stateMatches) return Outcome.Invalid(400, "Bad Request")
        val completers = COMPLETER_PARAMETERS.count { parameters.containsKey(it) }
        if (completers != 1) return Outcome.Invalid(400, "Bad Request")
        return Outcome.Valid("http://$expectedHost${request.target}")
    }

    private fun parseQuery(rawQuery: String): Map<String, String>? {
        if (rawQuery.isEmpty()) return null
        val parameters = LinkedHashMap<String, String>()
        for (part in rawQuery.split('&')) {
            if (part.isEmpty()) return null
            val equals = part.indexOf('=')
            if (equals <= 0) return null
            val name = part.substring(0, equals)
            val value = part.substring(equals + 1)
            if (name !in ALLOWED_PARAMETERS || value.isEmpty()) return null
            if (parameters.put(name, value) != null) return null
        }
        return parameters
    }

    private fun readRequest(socket: Socket): ParsedRequest? {
        val input = socket.getInputStream()
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(512)
        var header: String? = null
        while (buffer.size() < MAX_REQUEST_BYTES) {
            val toRead = minOf(chunk.size, MAX_REQUEST_BYTES - buffer.size())
            val read = input.read(chunk, 0, toRead)
            if (read < 0) break
            buffer.write(chunk, 0, read)
            val bytes = buffer.toByteArray()
            val end = headerEnd(bytes)
            if (end >= 0) {
                header = String(bytes, 0, end, Charsets.ISO_8859_1)
                break
            }
        }
        val headerText = header ?: return null
        val lines = headerText.lineSequence().toList()
        if (lines.isEmpty() || lines[0].isEmpty()) return null
        val requestLine = lines[0].split(' ')
        if (requestLine.size != 3) return null
        val (method, target, version) = requestLine
        if (!version.startsWith("HTTP/") || !target.startsWith('/') || target.contains('#')) {
            return null
        }
        var host: String? = null
        for (line in lines.drop(1)) {
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val name = line.substring(0, colon).trim()
            if (!name.equals("Host", ignoreCase = true)) continue
            if (host != null) return null
            host = line.substring(colon + 1).trim()
        }
        return ParsedRequest(method, target, host)
    }

    private fun headerEnd(bytes: ByteArray): Int {
        var i = 0
        while (i + 1 < bytes.size) {
            if (bytes[i] == '\n'.code.toByte() && bytes[i + 1] == '\n'.code.toByte()) {
                return i + 2
            }
            if (i + 3 < bytes.size &&
                bytes[i] == '\r'.code.toByte() &&
                bytes[i + 1] == '\n'.code.toByte() &&
                bytes[i + 2] == '\r'.code.toByte() &&
                bytes[i + 3] == '\n'.code.toByte()
            ) {
                return i + 4
            }
            i++
        }
        return -1
    }

    private fun writeError(socket: Socket, status: Int, reason: String) {
        writeResponse(socket, status, reason, reason)
    }

    private fun writeResponse(socket: Socket, status: Int, reason: String, body: String) {
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            append("Content-Type: text/plain; charset=utf-8\r\n")
            append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            append("Referrer-Policy: no-referrer\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("Connection: close\r\n")
            if (status == 405) append("Allow: GET\r\n")
            append("\r\n")
        }
        val output = socket.getOutputStream()
        output.write(headers.toByteArray(Charsets.ISO_8859_1))
        output.write(bodyBytes)
        output.flush()
    }

    private fun closeRoundSockets(round: Round) {
        val connections = synchronized(lock) {
            round.finished = true
            if (currentRound === round) currentRound = null
            round.connections.toList().also { round.connections.clear() }
        }
        runCatching { round.server.close() }
        connections.forEach(::closeQuietly)
    }

    private fun closeQuietly(socket: Socket) {
        runCatching { socket.close() }
    }

    private enum class Admission { ACCEPTED, BUSY, FINISHED }

    private data class ParsedRequest(
        val method: String,
        val target: String,
        val host: String?,
    )

    private sealed interface Outcome {
        data class Valid(val url: String) : Outcome
        data class Invalid(val status: Int, val reason: String) : Outcome
    }

    private class Round(
        val port: Int,
        val state: String,
        val redirectUri: String,
        val server: ServerSocket,
    ) {
        val connections = mutableSetOf<Socket>()
        var job: Job? = null
        var finished = false
    }

    companion object {
        const val ROUND_TIMEOUT_MS = 10 * 60 * 1000L
        private const val STATE_BYTES = 32
        private const val LOOPBACK_HOST = "127.0.0.1"
        private const val CALLBACK_PATH = "/callback"
        private const val SOCKET_TIMEOUT_MS = 5_000
        private const val MAX_REQUEST_BYTES = 8 * 1024

        /**
         * Предел одновременных соединений одного круга: браузер открывает несколько
         * спекулятивных соединений, а локальный поток соединений не должен плодить потоки и
         * сокеты без границы. Сверх лимита соединение закрывается сразу, приём продолжается.
         */
        private const val MAX_CONNECTIONS = 16

        private val LOOPBACK_ADDRESS: InetAddress =
            InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        private val ALLOWED_PARAMETERS = setOf("state", "code", "link_proof", "error", "provider")
        private val COMPLETER_PARAMETERS = setOf("code", "link_proof", "error")
    }
}
