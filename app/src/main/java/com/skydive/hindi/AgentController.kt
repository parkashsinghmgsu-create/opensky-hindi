package com.skydive.hindi

import kotlinx.coroutines.*
import okhttp3.sse.EventSource

class AgentController(
    private val scope: CoroutineScope,
    private val openRouter: OpenRouterActionClient,
    private val onStatus: (heard: String, doing: String, countdownSec: Int?) -> Unit
) {
    private var activeStream: EventSource? = null
    private var executionJob: Job? = null
    private var cancelledByUser = false
    private var earlyLaunchedForTurn = false

    fun onTranscript(text: String, isEndpoint: Boolean) {
        val lower = text.lowercase().trim()
        onStatus(text, "सुन रहा हूँ...", null)

        when {
            lower in listOf("stop", "रुको", "रोको", "बंद करो", "रुक जाओ") -> {
                abortCurrent("रुक गया / Stopped")
                return
            }
            lower in listOf("home", "होम", "होम स्क्रीन") -> {
                abortCurrent("होम जा रहे हैं")
                AgentAccessibilityService.instance?.goHome()
                return
            }
            lower in listOf("back", "वापस", "पीछे") -> {
                abortCurrent("पीछे जा रहे हैं")
                AgentAccessibilityService.instance?.goBack()
                return
            }
            lower.contains("scroll down") || lower.contains("नीचे स्क्रॉल") || lower == "नीचे जाओ" -> {
                scope.launch { AgentAccessibilityService.instance?.swipe(540f, 1600f, 540f, 600f) }
                return
            }
        }

        val words = lower.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (!earlyLaunchedForTurn && words.size >= 2 && !isEndpoint) {
            if (words[0] == "open" || words.contains("खोलो")) {
                val appGuess = words.filterNot { it in listOf("open", "the", "app", "खोलो", "करो") }.firstOrNull()
                if (appGuess != null && AgentAccessibilityService.instance?.launchAppByName(appGuess) == true) {
                    earlyLaunchedForTurn = true
                    onStatus(text, "खोल रहा हूँ: $appGuess", null)
                }
            }
        }

        if (isEndpoint && text.isNotBlank()) {
            earlyLaunchedForTurn = false
            runCommand(text)
        }
    }

    private fun runCommand(command: String) {
        abortCurrent("सोच रहा हूँ...")
        cancelledByUser = false

        executionJob = scope.launch(Dispatchers.Main) {
            val svc = AgentAccessibilityService.instance ?: return@launch
            val tree = svc.dumpUiTree()
            val shot = withContext(Dispatchers.IO) { svc.captureScreenBase64() }

            val queue = ArrayDeque<String>()
            var streamFinished = false

            activeStream = openRouter.streamActions(
                userCommand = command,
                uiTree = tree,
                screenshotBase64 = shot,
                onActionLine = { line -> synchronized(queue) { queue.addLast(line) } },
                onComplete = { streamFinished = true },
                onError = { err -> onStatus(command, "Error: $err", null); streamFinished = true }
            )

            while (!cancelledByUser && (!streamFinished || queue.isNotEmpty())) {
                val nextLine = synchronized(queue) { if (queue.isNotEmpty()) queue.removeFirst() else null }
                if (nextLine == null) {
                    delay(40)
                    continue
                }
                executeLine(nextLine, command)
            }
        }
    }

    private suspend fun executeLine(line: String, command: String) {
        val svc = AgentAccessibilityService.instance ?: return
        val parts = line.split(" ")
        when (parts.firstOrNull()) {
            "OPEN" -> {
                val app = line.removePrefix("OPEN ").trim()
                onStatus(command, "खोल रहा हूँ: $app", null)
                svc.launchAppByName(app)
                delay(450)
            }
            "TAP" -> {
                val x = parts.getOrNull(1)?.toFloatOrNull() ?: return
                val y = parts.getOrNull(2)?.toFloatOrNull() ?: return
                onStatus(command, "टैप ($x, $y)", null)
                svc.tap(x, y)
                delay(150)
            }
            "RISKY_TAP" -> {
                val x = parts.getOrNull(1)?.toFloatOrNull() ?: return
                val y = parts.getOrNull(2)?.toFloatOrNull() ?: return
                for (sec in 3 downTo 1) {
                    if (cancelledByUser) return
                    onStatus(command, "जरूरी टैप ${sec} सेकंड में...", sec)
                    delay(1000)
                }
                if (!cancelledByUser) {
                    onStatus(command, "टैप हो रहा है", null)
                    svc.tap(x, y)
                }
            }
            "TYPE" -> {
                val txt = line.removePrefix("TYPE ")
                onStatus(command, "लिख रहा हूँ: $txt", null)
                svc.typeText(txt)
                delay(150)
            }
            "SWIPE" -> {
                if (parts.size >= 5) {
                    svc.swipe(parts[1].toFloat(), parts[2].toFloat(), parts[3].toFloat(), parts[4].toFloat())
                }
            }
            "HOME" -> svc.goHome()
            "BACK" -> svc.goBack()
            "WAIT" -> delay(parts.getOrNull(1)?.toLongOrNull() ?: 500L)
            "DONE" -> onStatus(command, "पूरा हुआ", null)
        }
    }

    fun abortCurrent(reason: String) {
        cancelledByUser = true
        activeStream?.cancel()
        activeStream = null
        executionJob?.cancel()
        executionJob = null
        onStatus("", reason, null)
    }
}
