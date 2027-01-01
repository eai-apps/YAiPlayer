// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.stalker

import com.yai.player.core.common.HttpEngine
import com.yai.player.core.common.JsonStreamReader
import com.yai.player.core.common.JsonX
import com.yai.player.core.common.NetworkException
import com.yai.player.core.common.TextUtil
import com.yai.player.core.common.at
import com.yai.player.core.common.int
import com.yai.player.core.common.str
import com.yai.player.core.model.AuthException
import com.yai.player.core.model.HttpStatusException
import com.yai.player.core.model.ProtocolException
import com.yai.player.core.model.SourceException
import kotlin.concurrent.Volatile
import com.yai.player.core.model.StalkerSource
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Сеанс работы с порталом: handshake → token → get_profile (при необходимости вход по логину),
 * нужные cookies и заголовки, повторный вход при истёкшем токене.
 */
internal class StalkerSession(
    private val source: StalkerSource,
    private val engine: HttpEngine,
    val address: StalkerPortalAddress,
    val device: StalkerDevice,
    private val clock: () -> Long,
    val authMode: StalkerAuthMode = StalkerAuthMode.DO_AUTH,
) {
    private val authMutex = Mutex()

    @Volatile
    private var token: String? = null

    @Volatile
    private var endpoint: String? = null

    @Volatile
    var profile: JsonObject? = null
        private set

    private class Unauthorized(message: String) : Exception(message)

    /** Запрос к API с автоматическим входом и одним повтором при истёкшем токене. Возвращает содержимое «js». */
    suspend fun call(type: String, action: String, params: List<Pair<String, String>> = emptyList()): JsonElement? =
        withSession { endpoint, token -> raw(endpoint, type, action, params, token) }

    /**
     * То же, но ответ читается потоком: [read] получает разборщик и сам достаёт нужное.
     * Для больших ответов (все каналы, телепрограмма на неделю). При повторе [read] вызывается заново.
     */
    suspend fun <T> callStream(
        type: String,
        action: String,
        params: List<Pair<String, String>> = emptyList(),
        read: (JsonStreamReader) -> T,
    ): T = withSession { endpoint, token ->
        val query = TextUtil.query(listOf("type" to type, "action" to action) + params + ("JsHttpRequest" to "1-xml"))
        try {
            engine.json("$endpoint?$query", headers(token), read).also { PortalTrace.add("$type $action: ответ получен") }
        } catch (e: HttpStatusException) {
            PortalTrace.add("$type $action: HTTP ${e.code}")
            if (e.code == 401 || e.code == 403) throw Unauthorized("HTTP ${e.code}")
            throw e
        } catch (e: ProtocolException) {
            PortalTrace.add("$type $action: ответ не разобран (${e.message.orEmpty().take(120)})")
            // вместо JSON портал прислал текст «Authorization failed.» — токен устарел
            val message = e.message.orEmpty()
            if (message.contains("Authorization failed", ignoreCase = true) || message.contains(": Unauthorized")) {
                throw Unauthorized("authorization failed")
            }
            throw e
        }
    }

    private suspend fun <T> withSession(request: suspend (endpoint: String, token: String) -> T): T {
        val first = authorize(null)
        try {
            return request(endpoint!!, first)
        } catch (e: Unauthorized) {
            // токен устарел: входим заново и повторяем один раз
        }
        val second = authorize(first)
        try {
            return request(endpoint!!, second)
        } catch (e: Unauthorized) {
            throw AuthException("Stalker: portal rejected the session (${e.message})")
        }
    }

    /** Гарантирует, что вход выполнен. */
    suspend fun ensureAuthorized() {
        authorize(null)
    }

    /**
     * Возвращает действующий токен. [staleToken] — токен, который портал только что отверг;
     * если другой запрос уже успел его заменить, повторный вход не выполняется.
     */
    private suspend fun authorize(staleToken: String?): String = authMutex.withLock {
        val current = token
        if (current != null && current != staleToken) return@withLock current
        token = null
        val fresh = handshake()
        // Портал, отказавший в профиле, не должен считаться открытым при следующем запросе.
        loadProfile(fresh)
        token = fresh
        fresh
    }

    private suspend fun handshake(): String {
        val candidates = endpoint?.let { listOf(it) } ?: address.endpoints
        var lastError: Exception? = null
        for (candidate in candidates) {
            try {
                val js = raw(candidate, "stb", "handshake", listOf("token" to "", "prehash" to "0"), null)
                val newToken = js.at("token").str()
                if (newToken != null) {
                    endpoint = candidate
                    random = js.at("random").str()
                    return newToken
                }
                lastError = ProtocolException("Stalker: handshake returned no token")
            } catch (e: NetworkException) {
                throw e
            } catch (e: Unauthorized) {
                lastError = AuthException("Stalker: handshake rejected (${e.message})")
            } catch (e: SourceException) {
                lastError = e
            }
        }
        endpoint = null
        throw when (val e = lastError) {
            is AuthException -> e
            else -> ProtocolException("Stalker: portal API not found at ${address.baseUrl} (${e?.message})", e)
        }
    }

    private val model = source.model?.takeIf { it.isNotBlank() } ?: StalkerDevice.MODEL

    @Volatile
    private var random: String? = null

    private suspend fun loadProfile(token: String) {
        var js = profileRequest(token, secondStep = false)
        var status = js.at("status").int() ?: 0
        val hasId = js.at("id").str().let { it != null && it != "0" }
        val login = source.login?.takeIf { it.isNotBlank() }
        PortalTrace.add("профиль: status=$status, номер ${if (hasId) "есть" else "нет"}, логин ${if (login != null) "задан" else "не задан"}")
        if (status == 2 || (login != null && !hasId)) {
            if (login == null) throw AuthException("Stalker: portal requires login and password")
            executeAuth(login, token)
            js = profileRequest(token, secondStep = true)
            status = js.at("status").int() ?: 0
            if (status == 2) throw AuthException("Stalker: wrong login or password")
        }
        if (status == 1) {
            val reason = js.at("block_msg").str() ?: js.at("msg").str() ?: "device is blocked"
            throw AuthException("Stalker: $reason")
        }
        profile = js as? JsonObject
        PortalTrace.add("вход выполнен: status=$status, профиль ${if (hasId) "найден" else "без номера"}")
    }

    private suspend fun executeAuth(login: String, token: String) {
        val authParams = listOf(
            "login" to login,
            "password" to source.password.orEmpty(),
            "device_id" to device.deviceId,
            "device_id2" to device.deviceId2,
        )

        suspend fun tryAction(action: String): Boolean = try {
            val res = raw(endpoint!!, "stb", action, authParams, token)
            isAuthSuccessful(res)
        } catch (e: Unauthorized) {
            false
        } catch (e: SourceException) {
            false
        }

        val success = when (authMode) {
            StalkerAuthMode.DO_AUTH -> tryAction("do_auth")
            StalkerAuthMode.AUTH_SIMPLE -> tryAction("auth_simple")
            StalkerAuthMode.TRY_BOTH -> {
                if (tryAction("do_auth")) true else tryAction("auth_simple")
            }
        }

        if (!success) throw AuthException("Stalker: wrong login or password")
    }

    private fun isAuthSuccessful(result: JsonElement?): Boolean = when (val r = result.str()?.lowercase()) {
        null -> result is JsonObject // объект с данными профиля считается успехом
        else -> r == "true" || r == "1"
    }

    private suspend fun profileRequest(token: String, secondStep: Boolean): JsonElement? {
        val metrics = "{\"mac\":\"${device.mac}\",\"sn\":\"${device.serialNumber}\",\"model\":\"$model\"," +
            "\"type\":\"STB\",\"uid\":\"\",\"random\":\"${random.orEmpty()}\"}"
        val params = listOf(
            "hd" to "1",
            "ver" to "ImageDescription: 0.2.18-r14-pub-250; ImageDate: Fri Jan 15 15:20:44 EET 2016; " +
                "PORTAL version: 5.1.0; API Version: JS API version: 328; STB API version: 134; Player Engine version: 0x566",
            "num_banks" to "2",
            "sn" to device.serialNumber,
            "stb_type" to model,
            "client_type" to "STB",
            "image_version" to "218",
            "video_out" to "hdmi",
            "device_id" to device.deviceId,
            "device_id2" to device.deviceId2,
            "signature" to device.signature,
            "auth_second_step" to if (secondStep) "1" else "0",
            "hw_version" to "1.7-BD-00",
            "not_valid_token" to "0",
            "metrics" to metrics,
            "hw_version_2" to StalkerDevice.sha256Upper(device.mac).take(40).lowercase(),
            "timestamp" to clock().toString(),
            "api_signature" to "262",
            "prehash" to "0",
        )
        return try {
            raw(endpoint!!, "stb", "get_profile", params, token)
        } catch (e: Unauthorized) {
            throw AuthException("Stalker: profile request rejected (${e.message})")
        }
    }

    private fun headers(token: String?): Map<String, String> = buildMap {
        put("User-Agent", StalkerDevice.USER_AGENT)
        put("X-User-Agent", StalkerDevice.xUserAgent(model))
        put("Referer", address.referer)
        put("Accept", "*/*")
        put("Cookie", "mac=${device.mac}; stb_lang=${source.language}; timezone=${source.timezone}")
        if (token != null) put("Authorization", "Bearer $token")
    }

    private suspend fun raw(
        endpoint: String,
        type: String,
        action: String,
        params: List<Pair<String, String>>,
        token: String?,
    ): JsonElement? {
        val query = TextUtil.query(listOf("type" to type, "action" to action) + params + ("JsHttpRequest" to "1-xml"))
        val step = "$type $action [/${endpoint.substringAfter("://").substringAfter('/', "")}]"
        // Страницы списков не пишем: их тысячи.
        val quiet = params.any { it.first == "p" && it.second != "1" }
        val text = try {
            engine.text("$endpoint?$query", headers(token))
        } catch (e: NetworkException) {
            PortalTrace.add("$step: нет связи (${e.message.orEmpty().take(120)})")
            throw e
        } catch (e: HttpStatusException) {
            PortalTrace.add("$step: HTTP ${e.code}")
            if (e.code == 401 || e.code == 403) throw Unauthorized("HTTP ${e.code}")
            throw e
        }
        if (text.contains("Authorization failed", ignoreCase = true) || text.trim().equals("Unauthorized", ignoreCase = true)) {
            PortalTrace.add("$step: портал не принял вход")
            throw Unauthorized("authorization failed")
        }
        return try {
            JsonX.parse(text).at("js").also { if (!quiet) PortalTrace.add("$step: ок, ${text.length} зн.") }
        } catch (e: SourceException) {
            PortalTrace.add("$step: это не ответ портала (${text.length} зн.): ${text.trim().take(60)}")
            throw e
        }
    }
}
