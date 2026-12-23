package com.shubhamrevatkar.liyon

import android.content.Context
import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Fixed Gemini Live WebSocket Session (v1beta + binary frame decoding + auto model fallback!)
 * Never gets silently stuck on "Setting up..." again!
 */
class LiveSession(
    private val ctx: Context,
    private val onStatus: (String) -> Unit,
    private val onLog: (String) -> Unit,
    private val onAudio24k: (ByteArray) -> Unit,
    private val onInterrupt: () -> Unit,
    private val onToolCall: (name: String, args: JSONObject) -> String
) {
    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .connectTimeout(12, TimeUnit.SECONDS)
        .build()

    private var ws: WebSocket? = null
    @Volatile
    var isConnected: Boolean = false
    @Volatile
    var setupReady: Boolean = false
    private var triedFallback = false

    fun connect(overrideModel: String? = null) {
        val apiKey = Prefs.getApiKey(ctx)
        if (apiKey.isBlank()) {
            onStatus("API Key missing")
            onLog("ERROR: Pehle Settings me apna Gemini API Key dalein!")
            return
        }
        val model = overrideModel ?: Prefs.getModel(ctx)
        val url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$apiKey"
        setupReady = false
        onStatus("Connecting...")
        onLog("Connecting v1beta -> $model (voice=${Prefs.getVoice(ctx)})")

        val req = Request.Builder().url(url).build()
        ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                isConnected = true
                onStatus("Setting up...")
                onLog("WS Open! Sending setup for $model")
                sendSetup(webSocket, model)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleServerJson(webSocket, text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                handleServerJson(webSocket, bytes.utf8())
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                isConnected = false
                setupReady = false
                val msg = t.message ?: "Connection failed"
                onLog("WS FAIL: $msg")
                onStatus("Error: ${msg.take(28)}")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                isConnected = false
                val wasReady = setupReady
                setupReady = false
                onLog("WS Closed ($code): $reason")
                if (!wasReady && !triedFallback && code != 1000) {
                    triedFallback = true
                    val fb = "gemini-2.5-flash-native-audio-preview-12-2025"
                    if (model != fb) {
                        onLog("Retrying fallback model: $fb")
                        connect(fb)
                        return
                    }
                }
                onStatus(if (reason.isNotBlank()) "Closed: ${reason.take(24)}" else "Offline")
            }
        })
    }

    private fun sendSetup(socket: WebSocket, model: String) {
        val name = Prefs.getName(ctx)
        val voice = Prefs.getVoice(ctx)
        val memBlock = MemoryStore.formatForSystemPrompt(ctx)
        val fullModel = if (model.startsWith("models/")) model else "models/$model"

        val sysText = listOf(
            "You are $name, a fast, smart, friendly Hindi/Hinglish/English personal AI voice assistant created by Developer Shubham Revatkar.",
            "Speak naturally and concisely in the user's language (mostly Hindi/Hinglish).",
            "IMPORTANT TOOL RULES:",
            "- Never guess current time, date, or battery status. Always call get_time or get_battery first!",
            "- Flashlight/torch ON or OFF -> call set_torch(on=true/false).",
            "- Open any installed app -> call open_app(name).",
            "- Volume control -> call set_volume(percent).",
            "- Play any song/video on YouTube -> call play_youtube(query).",
            "- Send WhatsApp message -> call whatsapp_message(name, message) directly using closest contact.",
            "- Send Instagram message -> call instagram_message(username, message).",
            "- Send SMS message -> call send_sms(name, message).",
            "- Remember a fact -> call remember(fact). Forget a fact -> call forget(fact). List memories -> call list_memories().",
            "- If user gives multiple commands in one sentence, call ALL needed tools right away, then confirm briefly!",
            "",
            "SAVED MEMORIES ABOUT THE USER:",
            memBlock
        ).joinToString("\n")

        val setup = JSONObject().put(
            "setup", JSONObject()
                .put("model", fullModel)
                .put(
                    "generationConfig", JSONObject()
                        .put("responseModalities", JSONArray().put("AUDIO"))
                        .put(
                            "speechConfig", JSONObject().put(
                                "voiceConfig", JSONObject().put(
                                    "prebuiltVoiceConfig", JSONObject().put("voiceName", voice)
                                )
                            )
                        )
                )
                .put(
                    "systemInstruction", JSONObject().put(
                        "parts", JSONArray().put(JSONObject().put("text", sysText))
                    )
                )
                .put(
                    "tools", JSONArray().put(
                        JSONObject().put("functionDeclarations", buildToolDeclarations())
                    )
                )
        )
        socket.send(setup.toString())
    }

    private fun buildToolDeclarations(): JSONArray {
        fun decl(name: String, desc: String, props: JSONObject, required: List<String> = emptyList()): JSONObject {
            val schema = JSONObject().put("type", "OBJECT").put("properties", props)
            if (required.isNotEmpty()) schema.put("required", JSONArray(required))
            return JSONObject().put("name", name).put("description", desc).put("parameters", schema)
        }

        return JSONArray()
            .put(decl("set_torch", "Turn phone flashlight/torch ON or OFF.", JSONObject().put("on", JSONObject().put("type", "BOOLEAN").put("description", "true for ON, false for OFF")), listOf("on")))
            .put(decl("get_time", "Get current exact phone date, day, and time.", JSONObject()))
            .put(decl("get_battery", "Get current battery percentage and charging status.", JSONObject()))
            .put(decl("open_app", "Open any installed app on the phone by fuzzy name matching.", JSONObject().put("name", JSONObject().put("type", "STRING").put("description", "App name e.g. WhatsApp, YouTube, Instagram, Camera")), listOf("name")))
            .put(decl("set_volume", "Set phone volume percentage (0 to 100).", JSONObject().put("percent", JSONObject().put("type", "INTEGER").put("description", "Target volume 0-100")), listOf("percent")))
            .put(decl("play_youtube", "Search and auto-play top song/video on YouTube.", JSONObject().put("query", JSONObject().put("type", "STRING").put("description", "Song or video query")), listOf("query")))
            .put(decl("whatsapp_message", "Find closest contact by name and send a WhatsApp message.", JSONObject().put("name", JSONObject().put("type", "STRING").put("description", "Contact name")).put("message", JSONObject().put("type", "STRING").put("description", "Message text")), listOf("name", "message")))
            .put(decl("instagram_message", "Open Instagram DM / profile to send a message.", JSONObject().put("username", JSONObject().put("type", "STRING").put("description", "Instagram username or person name")).put("message", JSONObject().put("type", "STRING").put("description", "Message text")), listOf("username", "message")))
            .put(decl("send_sms", "Send a normal SMS text message to a contact.", JSONObject().put("name", JSONObject().put("type", "STRING").put("description", "Contact name")).put("message", JSONObject().put("type", "STRING").put("description", "SMS text")), listOf("name", "message")))
            .put(decl("remember", "Save an important fact about the user permanently to memory.json.", JSONObject().put("fact", JSONObject().put("type", "STRING").put("description", "Fact to remember")), listOf("fact")))
            .put(decl("forget", "Remove a saved fact from memory.json.", JSONObject().put("fact", JSONObject().put("type", "STRING").put("description", "Keyword or fact to forget")), listOf("fact")))
            .put(decl("list_memories", "List all saved memories about the user.", JSONObject()))
    }

    private fun handleServerJson(socket: WebSocket, text: String) {
        try {
            val root = JSONObject(text)
            if (root.has("error")) {
                val errMsg = root.optJSONObject("error")?.optString("message") ?: "API error"
                onLog("SERVER ERROR: $errMsg")
                onStatus("Error: ${errMsg.take(28)}")
                return
            }

            if (root.has("setupComplete")) {
                setupReady = true
                onStatus("Listening...")
                onLog("READY! Connected & listening!")
                return
            }

            if (root.has("toolCall")) {
                val calls = root.getJSONObject("toolCall").optJSONArray("functionCalls") ?: JSONArray()
                val responses = JSONArray()
                for (i in 0 until calls.length()) {
                    val call = calls.getJSONObject(i)
                    val id = call.optString("id")
                    val fnName = call.optString("name")
                    val args = call.optJSONObject("args") ?: JSONObject()
                    onLog("TOOL -> $fnName($args)")
                    val result = onToolCall(fnName, args)
                    onLog("RESULT <- $result")
                    responses.put(
                        JSONObject()
                            .put("id", id)
                            .put("name", fnName)
                            .put("response", JSONObject().put("result", result))
                    )
                }
                val reply = JSONObject().put(
                    "toolResponse", JSONObject().put("functionResponses", responses)
                )
                socket.send(reply.toString())
                return
            }

            val sc = root.optJSONObject("serverContent") ?: return
            if (sc.optBoolean("interrupted", false)) {
                onInterrupt()
            }
            if (sc.optBoolean("turnComplete", false)) {
                onStatus("Listening...")
            }
            val modelTurn = sc.optJSONObject("modelTurn") ?: return
            val parts = modelTurn.optJSONArray("parts") ?: return
            for (i in 0 until parts.length()) {
                val part = parts.getJSONObject(i)
                val inline = part.optJSONObject("inlineData") ?: continue
                val mime = inline.optString("mimeType")
                if (mime.startsWith("audio/pcm")) {
                    val b64 = inline.optString("data")
                    if (b64.isNotEmpty()) {
                        onStatus("Speaking...")
                        onAudio24k(Base64.decode(b64, Base64.DEFAULT))
                    }
                }
            }
        } catch (e: Exception) {
            onLog("Parse error: ${e.message}")
        }
    }

    fun sendPcm16k(pcm: ByteArray) {
        val socket = ws ?: return
        if (!isConnected || !setupReady) return
        val b64 = Base64.encodeToString(pcm, Base64.NO_WRAP)
        val payload = JSONObject().put(
            "realtimeInput", JSONObject().put(
                "mediaChunks", JSONArray().put(
                    JSONObject()
                        .put("mimeType", "audio/pcm;rate=16000")
                        .put("data", b64)
                )
            )
        )
        socket.send(payload.toString())
    }

    fun close() {
        isConnected = false
        setupReady = false
        runCatching { ws?.close(1000, "User stopped") }
        ws = null
        onStatus("Offline")
    }
}
