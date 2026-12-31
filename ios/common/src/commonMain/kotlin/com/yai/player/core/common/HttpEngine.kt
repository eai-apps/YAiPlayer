// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.common

import com.yai.player.core.model.HttpStatusException
import com.yai.player.core.model.ProtocolException
import com.yai.player.core.model.SourceException
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/** Сеть недоступна или соединение оборвалось, и повторы не помогли. */
class NetworkException(message: String, cause: Throwable? = null) : SourceException(message, cause)

/** Не даёт открыть к одному серверу больше [maxPerHost] запросов одновременно. */
class HostLimiter(private val maxPerHost: Int = 4) {
    init {
        require(maxPerHost > 0) { "maxPerHost must be positive" }
    }

    private val mutex = Mutex()
    private val semaphores = HashMap<String, Semaphore>()

    suspend fun <T> withPermit(host: String, block: suspend () -> T): T {
        val semaphore = mutex.withLock {
            semaphores.getOrPut(host.lowercase()) { Semaphore(maxPerHost) }
        }
        return semaphore.withPermit { block() }
    }
}

/**
 * Человек ждёт ответа прямо сейчас (открывает канал): такой запрос не стоит в очереди за страницами каталога,
 * который в это время обновляется в фоне. Включается через withContext(UrgentRequest).
 */
object UrgentRequest : kotlin.coroutines.AbstractCoroutineContextElement(Key) {
    object Key : kotlin.coroutines.CoroutineContext.Key<UrgentRequest>
}

/** Когда и с какой паузой повторять запрос. */
data class RetryPolicy(
    /** Всего попыток, включая первую. */
    val maxAttempts: Int = 3,
    val baseDelayMillis: Long = 500,
    val maxDelayMillis: Long = 10_000,
    val retryStatuses: Set<Int> = setOf(429, 500, 502, 503, 504),
) {
    /** Пауза перед следующей попыткой: Retry-After сервера либо удвоение базовой паузы. */
    fun delayMillis(attempt: Int, retryAfterSeconds: Long? = null): Long {
        if (retryAfterSeconds != null && retryAfterSeconds >= 0) {
            return (retryAfterSeconds * 1000).coerceAtMost(maxDelayMillis)
        }
        val shift = (attempt - 1).coerceIn(0, 20)
        return (baseDelayMillis shl shift).coerceIn(0, maxDelayMillis)
    }

    companion object {
        val NONE = RetryPolicy(maxAttempts = 1)
    }
}

/** GET-запрос без привязки к конкретной HTTP-библиотеке. */
class HttpRequest(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
)

/** Успешный ответ: тело читается потоком, пока открыт вызов [HttpEngine.call]. */
class HttpCallResponse(
    val code: Int,
    private val channel: ByteReadChannel,
    private val headerLookup: (String) -> String?,
) {
    val body: HttpBody = HttpBody(channel, headerLookup(HttpHeaders.ContentLength)?.toLongOrNull())

    fun header(name: String): String? = headerLookup(name)
}

class HttpBody(private val channel: ByteReadChannel, private val contentLength: Long? = null) {
    fun byteStream(): ByteInput = ChannelByteInput(channel, contentLength)

    fun charStream(): CharInput = DecodingCharInput(byteStream(), "utf-8")

    fun bytes(): ByteArray {
        val out = ArrayList<Byte>()
        val buf = ByteArray(16 * 1024)
        val stream = byteStream()
        while (true) {
            val n = stream.read(buf, 0, buf.size)
            if (n <= 0) break
            for (i in 0 until n) out += buf[i]
        }
        return out.toByteArray()
    }

    fun string(): String = CharsetCodec.decode(bytes(), "utf-8")
}

/**
 * Общий HTTP-слой: ограничение параллельных запросов к одному серверу,
 * повтор при 429/5xx/обрыве и отмена запроса вместе с корутиной.
 */
class HttpEngine(
    private val client: HttpClient = defaultClient(),
    private val limiter: HostLimiter = HostLimiter(),
    private val retry: RetryPolicy = RetryPolicy(),
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
) {
    /**
     * Выполняет запрос и отдаёт успешный ответ в [read].
     * [read] вызывается заново при повторе, поэтому должен собирать результат с нуля.
     */
    suspend fun <T> call(request: HttpRequest, read: (HttpCallResponse) -> T): T {
        val hostKey = hostOf(request.url)
        val urgent = kotlin.coroutines.coroutineContext[UrgentRequest.Key] != null
        suspend fun run(): T {
            var attempt = 1
            var result: Result<T>? = null
            while (result == null) {
                var retryAfter: Long? = null
                val failure: Exception = try {
                    result = Result.success(once(request, read))
                    continue
                } catch (e: CancellationException) {
                    throw e
                } catch (e: RetryableStatus) {
                    retryAfter = e.retryAfterSeconds
                    HttpStatusException(e.code, redact(request.url))
                } catch (e: HttpStatusException) {
                    throw e
                } catch (e: ProtocolException) {
                    throw e
                } catch (e: SourceException) {
                    throw e
                } catch (e: Exception) {
                    NetworkException("Network error: ${e.message ?: e::class.simpleName}", e)
                }
                if (attempt >= retry.maxAttempts) throw failure
                sleeper(retry.delayMillis(attempt, retryAfter))
                attempt++
            }
            return result.getOrThrow()
        }
        return if (urgent) run() else limiter.withPermit(hostKey) { run() }
    }

    suspend fun text(url: String, headers: Map<String, String> = emptyMap()): String =
        call(get(url, headers)) { it.body.string() }

    suspend fun bytes(url: String, headers: Map<String, String> = emptyMap()): ByteArray =
        call(get(url, headers)) { it.body.bytes() }

    /**
     * Потоковое чтение JSON-ответа: документ разбирается по мере поступления и целиком в память не попадает.
     * Как и в [call], [read] вызывается заново при повторе запроса и должен собирать результат с нуля.
     */
    suspend fun <T> json(url: String, headers: Map<String, String> = emptyMap(), read: (JsonStreamReader) -> T): T =
        call(get(url, headers)) { response ->
            val chars = response.body.charStream()
            val reader = JsonStreamReader(CharSource { buffer, offset, length -> chars.read(buffer, offset, length) })
            if (reader.peek() == JsonStreamReader.Token.END) throw ProtocolException("Empty response instead of JSON")
            read(reader)
        }

    private suspend fun <T> once(request: HttpRequest, read: (HttpCallResponse) -> T): T {
        return client.prepareGet(request.url) {
            for ((k, v) in request.headers) {
                if (k.isNotBlank()) header(k, v)
            }
        }.execute { response: HttpResponse ->
            val code = response.status.value
            if (code in retry.retryStatuses) {
                throw RetryableStatus(code, response.headers[HttpHeaders.RetryAfter]?.trim()?.toLongOrNull())
            }
            if (!response.status.isSuccess()) {
                throw HttpStatusException(code, redact(request.url))
            }
            val wrapped = HttpCallResponse(code, response.bodyAsChannel()) { name -> response.headers[name] }
            read(wrapped)
        }
    }

    private class RetryableStatus(val code: Int, val retryAfterSeconds: Long?) : Exception("HTTP $code")

    companion object {
        fun defaultClient(): HttpClient = HttpClient(platformHttpEngine()) {
            followRedirects = true
            expectSuccess = false
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                requestTimeoutMillis = 120_000
                socketTimeoutMillis = 30_000
            }
        }

        /** GET-запрос; неверный адрес превращается в [SourceException]. */
        fun get(url: String, headers: Map<String, String> = emptyMap()): HttpRequest {
            val trimmed = url.trim()
            if (!trimmed.contains("://") || trimmed.substringAfter("://").isEmpty()) {
                throw SourceException("Invalid URL: $url")
            }
            val clean = LinkedHashMap<String, String>()
            for ((k, v) in headers) {
                if (k.any { it.code < 0x20 || it == ':' } || v.any { it == '\n' || it == '\r' }) continue
                clean[k] = v
            }
            return HttpRequest(trimmed, clean)
        }

        /** Адрес без строки запроса: в ней бывают логин и пароль, им не место в тексте ошибки. */
        fun redact(url: String): String = url.substringBefore('?').substringBefore('#')

        private fun hostOf(url: String): String {
            val rest = url.substringAfter("://", url)
            val hostPort = rest.substringBefore('/').substringBefore('?')
            return hostPort.ifEmpty { url }
        }
    }
}

/** Движок Ktor для текущей платформы. */
expect fun platformHttpEngine(): io.ktor.client.engine.HttpClientEngineFactory<*>

/** Блокирующее чтение канала Ktor: разборщики M3U/XMLTV/JSON остаются синхронными. */
private class ChannelByteInput(
    private val channel: ByteReadChannel,
    private val contentLength: Long?,
) : ByteInput {
    private val one = ByteArray(1)
    private var received = 0L

    override fun read(): Int {
        val n = read(one, 0, 1)
        return if (n <= 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length <= 0) return 0
        val n = runBlocking { channel.readAvailable(buffer, offset, length) }
        if (n < 0) {
            // обрыв посреди тела: канал закрыт с причиной, это не нормальный конец файла
            channel.closedCause?.let { throw it }
            if (contentLength != null && received < contentLength) {
                throw IllegalStateException("Connection closed before the response body was complete")
            }
            return -1
        }
        received += n
        return n
    }
}
