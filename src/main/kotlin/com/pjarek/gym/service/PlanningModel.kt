package com.pjarek.gym.service

import java.net.http.HttpClient
import java.time.Duration
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

typealias Schema = Map<String, Any>

fun fields(vararg properties: Pair<String, Schema>): Schema = mapOf(
    "type" to "object", "additionalProperties" to false,
    "properties" to properties.toMap(), "required" to properties.map { it.first }
)

fun sequenceOfItems(item: Schema, min: Int, max: Int): Schema =
    mapOf("type" to "array", "items" to item, "minItems" to min, "maxItems" to max)

fun number(min: Int, max: Int): Schema = mapOf("type" to "integer", "minimum" to min, "maximum" to max)
val textField: Schema = mapOf("type" to "string")

class PlanningFailure(message: String) : RuntimeException(message)

@Service
class PlanningModel(
    private val mapper: JsonMapper,
    @Value("\${app.ai.url:}") private val url: String,
    @Value("\${app.ai.model:qwen3:4b-instruct}") private val model: String
) {
    val enabled get() = url.isNotBlank()
    private val client by lazy {
        val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
        RestClient.builder().baseUrl(url.trimEnd('/')).requestFactory(
            JdkClientHttpRequestFactory(http).apply { setReadTimeout(Duration.ofSeconds(90)) }
        ).build()
    }

    fun ask(prompt: String, schema: Schema): JsonNode {
        if (!enabled) throw PlanningFailure("Routine generation is disabled.")
        val messages = listOf(
            mapOf("role" to "system", "content" to "Design training routines. Follow the constraints. Return only JSON matching the schema."),
            mapOf("role" to "user", "content" to prompt)
        )
        val payload = mapOf(
            "model" to model, "stream" to false, "messages" to messages, "format" to schema,
            "options" to mapOf("temperature" to 0.4, "num_ctx" to 4096, "num_predict" to 1400)
        )
        try {
            val result = client.post().uri("/api/chat").body(payload).retrieve().body(JsonNode::class.java)
            val json = result?.path("message")?.path("content")?.asString("")
            if (!json.isNullOrBlank() && result.path("done_reason").asString("") != "length") {
                val parsed = mapper.readTree(json)
                if (parsed.isObject) return parsed
            }
        } catch (_: RestClientException) {
            throw PlanningFailure("Could not reach the routine model. Check that it is running and try again.")
        } catch (_: JacksonException) {
            throw PlanningFailure("The model returned invalid JSON. Try again.")
        }
        throw PlanningFailure("Incomplete model response. Try a shorter request.")
    }
}
