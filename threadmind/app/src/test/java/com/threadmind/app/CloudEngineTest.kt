package com.threadmind.app

import com.sun.net.httpserver.HttpServer
import com.threadmind.app.ai.AiException
import com.threadmind.app.ai.AiRequest
import com.threadmind.app.ai.CloudEngine
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class CloudEngineTest {
    private val calls = ArrayList<String>()
    private var answer: (String) -> Pair<Int, String> = { 200 to "" }
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x ->
            x.requestBody.readBytes()
            calls += x.requestURI.path + " " + x.requestHeaders.getFirst("x-goog-api-key")
            val (code, body) = answer(x.requestURI.path)
            x.sendResponseHeaders(code, body.toByteArray().size.toLong())
            x.responseBody.use { it.write(body.toByteArray()) }
        }
        start()
    }
    private val engine = CloudEngine({ "k" }, "http://127.0.0.1:${server.address.port}/models")

    @After fun stop() = server.stop(0)

    private fun part(t: String, thought: Boolean = false) =
        "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"$t\",\"thought\":$thought}]}}]}\r\n\r\n"

    @Test fun `streams text, hides thoughts and falls back when the first model is busy`() = runBlocking {
        answer = { if ("hydrogen" in it) 503 to "{}" else 200 to part("hmm", true) + part("Hel") + part("lo") + "data: {\"usageMetadata\":{}}\n\n" }
        assertEquals(listOf("Hel", "Hello"), engine.stream(AiRequest("hi")).toList())
        assertEquals(2, calls.size)
        assertTrue(calls.all { it.endsWith(" k") })
    }

    @Test fun `a bad key is explained and not retried`() = runBlocking {
        answer = { 400 to """{"error":{"code":400,"message":"API key not valid. Please pass a valid API key."}}""" }
        try { engine.stream(AiRequest("hi")).toList(); fail() } catch (e: AiException) { assertEquals(AiException.Kind.NOT_READY, e.kind) }
        assertEquals(1, calls.size)
    }
}
