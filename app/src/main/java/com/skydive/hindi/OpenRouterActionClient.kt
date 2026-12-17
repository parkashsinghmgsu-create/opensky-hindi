package com.skydive.hindi

import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import org.json.JSONArray
import org.json.JSONObject

class OpenRouterActionClient(private val apiKey: String) {
    private val client = OkHttpClient()

    private val systemPrompt = """
        You are Skydive Hindi, a real-time Android voice agent.
        The user speaks Hindi, Hinglish, or English.
        Reply ONLY with plain action lines (one per line, NO markdown, NO explanations):
        OPEN <app_name>
        TAP <x> <y>
        RISKY_TAP <x> <y>
        TYPE <text>
        SWIPE <x1> <y1> <x2> <y2>
        HOME
        BACK
        WAIT <ms>
        DONE
        Use RISKY_TAP for Send, Pay, Post, Delete, or Confirm.
    """.trimIndent()

    fun streamActions(
        userCommand: String,
        uiTree: String,
        screenshotBase64: String?,
        model: String = "google/gemini-2.5-flash",
        onActionLine: (String) -> Unit,
        onComplete: () -> Unit,
        onError: (String) -> Unit
    ): EventSource {
        val contentArr = JSONArray().apply {
            put(JSONObject().apply {
                put("type", "text")
                put("text", "Command: $userCommand\n\nUI Tree:\n$uiTree")
            })
            if (screenshotBase64 != null) {
                put(JSONObject().apply {
                    put("type", "image_url")
                    put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$screenshotBase64"))
                })
            }
        }

        val bodyJson = JSONObject().apply {
            put("model", model)
            put("stream", true)
            put("temperature", 0.1)
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", systemPrompt))
                put(JSONObject().put("role", "user").put("content", contentArr))
            })
        }

        val request = Request.Builder()
            .url("https://openrouter.ai/api/v1/chat/completions")
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
            .build()

        val lineBuffer = StringBuilder()

        return EventSources.createFactory(client).newEventSource(
            request,
            object : EventSourceListener() {
                override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                    if (data == "[DONE]") {
                        val rem = lineBuffer.toString().trim()
                        if (rem.isNotEmpty()) onActionLine(rem)
                        onComplete()
                        return
                    }
                    val delta = runCatching {
                        JSONObject(data)
                            .getJSONArray("choices")
                            .getJSONObject(0)
                            .getJSONObject("delta")
                            .optString("content", "")
                    }.getOrNull().orEmpty()

                    lineBuffer.append(delta)
                    while (true) {
                        val nl = lineBuffer.indexOf("\n")
                        if (nl == -1) break
                        val line = lineBuffer.substring(0, nl).trim()
                        lineBuffer.delete(0, nl + 1)
                        if (line.isNotEmpty()) onActionLine(line)
                    }
                }

                override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                    onError(t?.message ?: "OpenRouter error ${response?.code}")
                }
            }
        )
    }
}
