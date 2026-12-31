// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.common

import com.yai.player.core.model.HttpStatusException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class HttpEngineTest {
    private lateinit var server: MockWebServer
    private val sleeps = mutableListOf<Long>()

    private fun engine(retry: RetryPolicy = RetryPolicy(), limiter: HostLimiter = HostLimiter()) =
        HttpEngine(limiter = limiter, retry = retry, sleeper = { sleeps += it })

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun returnsBodyAndSendsHeaders() = runBlocking {
        server.enqueue(MockResponse().setBody("hello"))
        val text = engine().text(server.url("/a").toString(), mapOf("User-Agent" to "YAi/1"))
        assertEquals("hello", text)
        assertEquals("YAi/1", server.takeRequest().getHeader("User-Agent"))
    }

    @Test
    fun retriesOn503WithGrowingPause() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setResponseCode(502))
        server.enqueue(MockResponse().setBody("ok"))
        assertEquals("ok", engine().text(server.url("/").toString()))
        assertEquals(3, server.requestCount)
        assertEquals(listOf(500L, 1000L), sleeps)
    }

    @Test
    fun honoursRetryAfterOn429() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "2"))
        server.enqueue(MockResponse().setBody("ok"))
        assertEquals("ok", engine().text(server.url("/").toString()))
        assertEquals(listOf(2000L), sleeps)
    }

    @Test
    fun givesUpAfterMaxAttempts() = runBlocking {
        repeat(3) { server.enqueue(MockResponse().setResponseCode(500)) }
        try {
            engine().text(server.url("/x?password=secret").toString())
            fail("expected HttpStatusException")
        } catch (e: HttpStatusException) {
            assertEquals(500, e.code)
            assertFalse("password must not leak into the message", e.message!!.contains("secret"))
        }
        assertEquals(3, server.requestCount)
    }

    @Test
    fun doesNotRetryOn404() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404))
        try {
            engine().text(server.url("/").toString())
            fail("expected HttpStatusException")
        } catch (e: HttpStatusException) {
            assertEquals(404, e.code)
        }
        assertEquals(1, server.requestCount)
        assertTrue(sleeps.isEmpty())
    }

    @Test
    fun retriesAfterDroppedConnection() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(MockResponse().setBody("ok"))
        assertEquals("ok", engine().text(server.url("/").toString()))
        assertEquals(1, sleeps.size)
    }

    @Test
    fun retriesWhenBodyBreaksMidway() = runBlocking {
        server.enqueue(
            MockResponse().setBody("0123456789".repeat(100)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
        )
        server.enqueue(MockResponse().setBody("full"))
        assertEquals("full", engine().text(server.url("/").toString()))
    }

    @Test
    fun reportsNetworkErrorWhenRetriesRunOut() = runBlocking {
        repeat(2) { server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)) }
        try {
            engine(RetryPolicy(maxAttempts = 2)).text(server.url("/").toString())
            fail("expected NetworkException")
        } catch (e: NetworkException) {
            assertEquals(2, server.requestCount)
        }
    }

    @Test
    fun limitsParallelRequestsPerHost() = runBlocking {
        val running = AtomicInteger()
        val peak = AtomicInteger()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val now = running.incrementAndGet()
                peak.updateAndGet { maxOf(it, now) }
                Thread.sleep(60)
                running.decrementAndGet()
                return MockResponse().setBody("ok")
            }
        }
        val engine = engine(limiter = HostLimiter(maxPerHost = 2))
        val url = server.url("/").toString()
        (1..8).map { async(Dispatchers.Default) { engine.text(url) } }.awaitAll()
        assertEquals(8, server.requestCount)
        assertTrue("peak was ${peak.get()}", peak.get() <= 2)
    }

    @Test
    fun cancellationStopsTheRequest() = runBlocking {
        server.enqueue(MockResponse().setBody("late").setHeadersDelay(2, TimeUnit.SECONDS))
        val engine = engine()
        var cancelled = false
        val job = launch(Dispatchers.Default) {
            try {
                engine.text(server.url("/").toString())
            } catch (e: CancellationException) {
                cancelled = true
                throw e
            }
        }
        delay(200)
        withTimeout(3000) { job.cancelAndJoin() }
        assertTrue(cancelled)
    }

    @Test
    fun retryDelayIsCapped() {
        val policy = RetryPolicy(baseDelayMillis = 1000, maxDelayMillis = 3000)
        assertEquals(1000, policy.delayMillis(1))
        assertEquals(2000, policy.delayMillis(2))
        assertEquals(3000, policy.delayMillis(3))
        assertEquals(3000, policy.delayMillis(1, retryAfterSeconds = 60))
    }

    /** Каталог занял все места у сервера, а канал всё равно открывается сразу. */
    @Test
    fun urgentRequestDoesNotWaitForTheCatalogue(): Unit = runBlocking {
        val server = okhttp3.mockwebserver.MockWebServer()
        val hold = java.util.concurrent.CountDownLatch(1)
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                if (request.path == "/slow") hold.await(10, java.util.concurrent.TimeUnit.SECONDS)
                return okhttp3.mockwebserver.MockResponse().setBody("ok")
            }
        }
        server.start()
        try {
            val engine = HttpEngine(limiter = HostLimiter(1))
            val slow = kotlinx.coroutines.GlobalScope.async(kotlinx.coroutines.Dispatchers.IO) { engine.text(server.url("/slow").toString()) }
            kotlinx.coroutines.delay(300)
            val fast = kotlinx.coroutines.withTimeoutOrNull(5_000) {
                kotlinx.coroutines.withContext(UrgentRequest) { engine.text(server.url("/link").toString()) }
            }
            assertEquals("ok", fast)
            hold.countDown()
            slow.await()
        } finally {
            hold.countDown()
            server.shutdown()
        }
    }
}
