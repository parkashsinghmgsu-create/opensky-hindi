package com.skydive.hindi

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.*
import okhttp3.*
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONObject

class SonioxRealtimeClient(
    private val apiKey: String,
    private val onTranscriptUpdate: (fullText: String, hasEndpoint: Boolean) -> Unit,
    private val onError: (String) -> Unit
) {
    private val client = OkHttpClient()
    private var webSocket: WebSocket? = null
    private var audioJob: Job? = null
    private val confirmedText = StringBuilder()

    @SuppressLint("MissingPermission")
    fun start(scope: CoroutineScope) {
        confirmedText.clear()
        val request = Request.Builder()
            .url("wss://stt-rt.soniox.com/transcribe-websocket")
            .addHeader("Authorization", "Bearer $apiKey")
            .build()

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                val config = JSONObject().apply {
                    put("model", "stt-rt-v6")
                    put("audio_format", "pcm_s16le")
                    put("sample_rate", 16000)
                    put("num_channels", 1)
                    put("language_hints", JSONArray().apply {
                        put("hi")
                        put("en")
                    })
                    put("enable_endpoint_detection", true)
                }
                ws.send(config.toString())
                startAudioLoop(scope, ws)
            }

            override fun onMessage(ws: WebSocket, text: String) {
                val json = JSONObject(text)
                if (json.has("error_message")) {
                    onError(json.getString("error_message"))
                    return
                }
                val tokens = json.optJSONArray("tokens") ?: return
                val provisional = StringBuilder()
                var endpointReached = false

                for (i in 0 until tokens.length()) {
                    val tok = tokens.getJSONObject(i)
                    val t = tok.optString("text", "")
                    if (t == "<end>") {
                        endpointReached = true
                        continue
                    }
                    if (tok.optBoolean("is_final", false)) {
                        confirmedText.append(t)
                    } else {
                        provisional.append(t)
                    }
                }

                val current = (confirmedText.toString() + provisional.toString()).trim()
                if (current.isNotEmpty() || endpointReached) {
                    onTranscriptUpdate(current, endpointReached)
                }
                if (endpointReached) {
                    confirmedText.clear()
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                onError(t.message ?: "Soniox connection failed")
            }
        })
    }

    @SuppressLint("MissingPermission")
    private fun startAudioLoop(scope: CoroutineScope, ws: WebSocket) {
        val sampleRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuf * 2, 6400)
        )
        audioJob = scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(3200)
            recorder.startRecording()
            try {
                while (isActive) {
                    val read = recorder.read(buffer, 0, buffer.size)
                    if (read > 0) {
                        ws.send(buffer.toByteString(0, read))
                    }
                }
            } finally {
                recorder.stop()
                recorder.release()
            }
        }
    }

    fun stop() {
        audioJob?.cancel()
        webSocket?.close(1000, "Stopped")
        webSocket = null
    }
}
