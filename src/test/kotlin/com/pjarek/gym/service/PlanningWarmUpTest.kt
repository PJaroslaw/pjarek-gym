package com.pjarek.gym.service

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.core.task.TaskExecutor
import tools.jackson.databind.json.JsonMapper

class PlanningWarmUpTest {
    private val mapper = JsonMapper.builder().build()

    @Test
    fun `disabled generation opt out zero keep alive and other providers schedule no work`() {
        val unexpected = TaskExecutor { error("Unexpected warm-up") }
        val url = "http://127.0.0.1:11434"
        PlanningModel(mapper, "", "test", executor = unexpected).warmUp()
        PlanningModel(mapper, url, "test", warmUpEnabled = false, executor = unexpected).warmUp()
        PlanningModel(mapper, url, "test", keepAliveMinutes = 0, executor = unexpected).warmUp()
        PlanningModel(mapper, url, "test", provider = "openai", executor = unexpected).warmUp()
    }

    private val requests = LinkedBlockingQueue<String>()

    private fun withProvider(preloadStatus: Int, release: CountDownLatch = CountDownLatch(0), test: (String) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val pool = Executors.newVirtualThreadPerTaskExecutor()
        server.executor = pool
        server.createContext("/api/chat") { exchange ->
            val body = exchange.requestBody.bufferedReader().readText()
            requests.add(body)
            val chat = mapper.readTree(body).has("messages")
            if (!chat) release.await(10, TimeUnit.SECONDS)
            val response = if (chat) """{"message":{"content":"{}"}}""" else """{"done":true,"done_reason":"load"}"""
            val bytes = response.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(if (chat) 200 else preloadStatus, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            test("http://127.0.0.1:${server.address.port}")
        } finally {
            release.countDown()
            server.stop(0)
            pool.shutdownNow()
        }
    }

    @Test
    fun `a slow preload sends only text model settings and does not hold up normal requests`() {
        val release = CountDownLatch(1)
        val tasks = LinkedBlockingQueue<Runnable>()
        withProvider(200, release) { url ->
            val model = PlanningModel(mapper, url, "text", vision = "image",
                keepAliveMinutes = 17, executor = TaskExecutor { tasks.add(it) })
            model.warmUp()
            val preload = Thread.startVirtualThread(tasks.remove())
            val payload = mapper.readTree(requireNotNull(requests.poll(5, TimeUnit.SECONDS)))
            val expected = """{"model":"text","options":{"num_ctx":4096},"stream":false,"keep_alive":"17m"}"""
            assertEquals(mapper.readTree(expected), payload)
            model.warmUp()
            assertTrue(tasks.isEmpty())
            assertTrue(model.ask("my training goal", fields()).isObject)
            assertTrue(requests.remove().contains("my training goal"))
            assertTrue(preload.isAlive)
            release.countDown()
            preload.join(5000)
            assertFalse(preload.isAlive)
            model.warmUp()
            assertTrue(tasks.isEmpty())
        }
    }

    @Test
    fun `failed preload and rejected scheduling leave generation available`() {
        withProvider(503) { url ->
            val model = PlanningModel(mapper, url, "text", executor = TaskExecutor { it.run() })
            model.warmUp()
            model.warmUp()
            assertEquals(1, requests.size)
            assertTrue(model.ask("request", fields()).isObject)
            val busy = PlanningModel(mapper, url, "text", executor = TaskExecutor { throw RejectedExecutionException() })
            busy.warmUp()
            assertTrue(busy.ask("request", fields()).isObject)
            assertEquals(3, requests.size)
        }
    }
}
