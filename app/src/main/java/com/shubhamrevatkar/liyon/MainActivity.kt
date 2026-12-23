package com.shubhamrevatkar.liyon

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import org.json.JSONObject

/**
 * LIYON AI — Standalone Android App matching The Hunter AI Part 2!
 * Developer: Shubham Revatkar
 * - Home Screen: Soft light-lavender gradient + glossy 3D pearl-blue orb + MUTE / START / CLEAR
 * - Settings Screen: Deep navy cards (LIYON KA NAAM, AWAAZ, LIVE MODEL, API KEY, YAADEIN, ACCESSIBILITY, LOGS)
 */
class MainActivity : ComponentActivity() {

    private var audioIO: AudioIO? = null
    private var session: LiveSession? = null

    private val statusText = mutableStateOf("Offline")
    private val toastText = mutableStateOf("")
    private val isRunning = mutableStateOf(false)
    private val isMuted = mutableStateOf(false)
    private val amp = mutableFloatStateOf(0f)
    private val showSettings = mutableStateOf(false)
    private val logs = mutableStateListOf<String>()
    private val memories = mutableStateListOf<String>()
    private val accessibilityOn = mutableStateOf(false)

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refreshMemories()
        accessibilityOn.value = LiyonAccessibilityService.isRunning
        requestNeededPermissions()

        setContent {
            if (showSettings.value) {
                SettingsScreen()
            } else {
                HomeScreen()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        accessibilityOn.value = LiyonAccessibilityService.isRunning
        refreshMemories()
    }

    override fun onDestroy() {
        stopSession()
        super.onDestroy()
    }

    private fun refreshMemories() {
        memories.clear()
        memories.addAll(MemoryStore.list(this))
    }

    private fun addLog(line: String) {
        runOnUiThread {
            logs.add(0, line)
            if (logs.size > 40) logs.removeAt(logs.lastIndex)
        }
    }

    private fun requestNeededPermissions() {
        val list = listOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.CAMERA
        ).toMutableList().apply {
            if (android.os.Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (list.isNotEmpty()) permLauncher.launch(list.toTypedArray())
    }

    private fun startSession() {
        if (Prefs.getApiKey(this@MainActivity).isBlank()) {
            toastText.value = "Pehle Settings me API Key dalein"
            showSettings.value = true
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestNeededPermissions()
            toastText.value = "Mic permission allow karein"
            return
        }
        stopSession()
        isRunning.value = true
        isMuted.value = false
        toastText.value = ""

        audioIO = AudioIO(
            context = this,
            onPcmChunk = { chunk -> session?.sendPcm16k(chunk) },
            onAmplitude = { a -> runOnUiThread { amp.floatValue = a } }
        )
        session = LiveSession(
            ctx = this,
            onStatus = { st -> runOnUiThread { statusText.value = st } },
            onLog = { line -> addLog(line) },
            onAudio24k = { pcm -> audioIO?.playPcm24k(pcm) },
            onInterrupt = { audioIO?.clearOutput() },
            onToolCall = { name, args -> executeTool(name, args) }
        )
        if (Prefs.isBgMode(this)) {
            runCatching {
                val bgIntent = Intent(this, LiyonBackgroundService::class.java)
                if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(bgIntent) else startService(bgIntent)
            }
        }
        audioIO?.start()
        session?.connect()
    }

    private fun stopSession() {
        session?.close()
        session = null
        audioIO?.stop()
        audioIO = null
        isRunning.value = false
        isMuted.value = false
        amp.floatValue = 0f
        statusText.value = "Offline"
        runCatching { stopService(Intent(this, LiyonBackgroundService::class.java)) }
    }

    private fun executeTool(name: String, args: JSONObject): String {
        return when (name) {
            "set_torch" -> Tools.setTorch(this, args.optBoolean("on", false))
            "get_time" -> Tools.getTime()
            "get_battery" -> Tools.getBattery(this)
            "open_app" -> Tools.openApp(this, args.optString("name", ""))
            "set_volume" -> Tools.setVolume(this, args.optInt("percent", 50))
            "play_youtube" -> Tools.playYouTube(this, args.optString("query", ""))
            "whatsapp_message" -> Tools.sendWhatsAppMessage(
                this,
                args.optString("name", ""),
                args.optString("message", "")
            )
            "instagram_message" -> Tools.sendInstagramMessage(
                this,
                args.optString("username", ""),
                args.optString("message", "")
            )
            "send_sms" -> Tools.sendSms(
                this,
                args.optString("name", ""),
                args.optString("message", "")
            )
            "remember" -> {
                val r = MemoryStore.remember(this, args.optString("fact", ""))
                runOnUiThread { refreshMemories() }
                r
            }
            "forget" -> {
                val r = MemoryStore.forget(this, args.optString("fact", ""))
                runOnUiThread { refreshMemories() }
                r
            }
            "list_memories" -> {
                val list = MemoryStore.list(this)
                if (list.isEmpty()) "No memories saved yet." else list.joinToString("; ")
            }
            else -> "Unknown tool: $name"
        }
    }

    @Composable
    private fun HomeScreen() {
        val inf = rememberInfiniteTransition(label = "orb")
        val breathe by inf.animateFloat(
            0.96f, 1.04f,
            infiniteRepeatable(tween(2400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "b"
        )
        val scale = breathe + (amp.floatValue * 0.22f)
        val titleName = remember(showSettings.value) { Prefs.getName(this@MainActivity).uppercase() }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFFF3F5FF), Color(0xFFE7ECFF), Color(0xFFDCE4FF))
                    )
                )
                .padding(horizontal = 22.dp, vertical = 20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = titleName,
                        color = Color(0xFF1E293B),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 5.sp
                    )
                    Text(
                        text = statusText.value,
                        color = if (isRunning.value) Color(0xFF2563EB) else Color(0xFF64748B),
                        fontSize = 12.sp
                    )
                }
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .shadow(6.dp, CircleShape, ambientColor = Color(0x403B82F6), spotColor = Color(0x403B82F6))
                        .background(
                            Brush.radialGradient(listOf(Color.White, Color(0xFFE2E8F0))),
                            CircleShape
                        )
                        .clickable { showSettings.value = true },
                    contentAlignment = Alignment.Center
                ) {
                    Text("⚙", color = Color(0xFF334155), fontSize = 18.sp)
                }
            }

            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 86.dp)
                    .size(210.dp)
                    .clickable { if (!isRunning.value) startSession() else toastText.value = "Listening... bolna shuru karo" },
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val r = (size.minDimension * 0.40f) * scale
                    val c = Offset(size.width / 2f, size.height / 2f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            listOf(Color(0x55818CF8), Color.Transparent),
                            center = c,
                            radius = r * 1.45f
                        ),
                        radius = r * 1.45f,
                        center = c
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            listOf(Color(0xFFFFFFFF), Color(0xFFC7D2FE), Color(0xFF8DA2FB), Color(0xFF6366F1)),
                            center = Offset(c.x - r * 0.28f, c.y - r * 0.28f),
                            radius = r * 1.25f
                        ),
                        radius = r,
                        center = c
                    )
                }
            }

            Column(
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                if (toastText.value.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .background(Color(0xE60F172A), RoundedCornerShape(24.dp))
                            .padding(horizontal = 18.dp, vertical = 10.dp)
                    ) {
                        Text(toastText.value, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GlossyRoundButton(
                        label = if (isMuted.value) "UNMUTE" else "MUTE",
                        active = isMuted.value
                    ) {
                        if (!isRunning.value) {
                            toastText.value = "Pehle START dabayein"
                        } else {
                            val next = !isMuted.value
                            isMuted.value = next
                            audioIO?.isMuted = next
                            toastText.value = if (next) "Mic muted" else "Mic unmuted"
                        }
                    }
                    GlossyRoundButton(
                        label = if (isRunning.value) "STOP" else "START",
                        active = isRunning.value
                    ) {
                        if (isRunning.value) {
                            stopSession()
                            toastText.value = "Stopped"
                        } else {
                            startSession()
                        }
                    }
                    GlossyRoundButton(label = "CLEAR", active = false) {
                        logs.clear()
                        toastText.value = "Logs cleared"
                    }
                }
            }
        }
    }

    @Composable
    private fun GlossyRoundButton(label: String, active: Boolean, onClick: () -> Unit) {
        Box(
            modifier = Modifier
                .size(66.dp)
                .shadow(10.dp, CircleShape, ambientColor = Color(0x406366F1), spotColor = Color(0x406366F1))
                .background(
                    Brush.radialGradient(
                        if (active) listOf(Color(0xFFE0E7FF), Color(0xFFA5B4FC))
                        else listOf(Color.White, Color(0xFFE2E8F0))
                    ),
                    CircleShape
                )
                .clickable { onClick() },
            contentAlignment = Alignment.Center
        ) {
            Text(
                label,
                color = if (active) Color(0xFF1E3A8A) else Color(0xFF475569),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )
        }
    }

    @Composable
    private fun SettingsScreen() {
        var name by remember { mutableStateOf(Prefs.getName(this@MainActivity)) }
        var voice by remember { mutableStateOf(Prefs.getVoice(this@MainActivity)) }
        var model by remember { mutableStateOf(Prefs.getModel(this@MainActivity)) }
        var apiKey by remember { mutableStateOf(Prefs.getApiKey(this@MainActivity)) }
        var showKey by remember { mutableStateOf(false) }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF070D19))
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .background(Color(0xFF0F172A), CircleShape)
                        .border(1.dp, Color(0xFF334155), CircleShape)
                        .clickable {
                            Prefs.setName(this@MainActivity, name)
                            Prefs.setVoice(this@MainActivity, voice)
                            Prefs.setModel(this@MainActivity, model)
                            Prefs.setApiKey(this@MainActivity, apiKey)
                            showSettings.value = false
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text("←", color = Color(0xFF38BDF8), fontSize = 18.sp)
                }
                Text("SETTINGS", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            }

            SettingsCard(
                title = "LIYON KA NAAM",
                subtitle = "Jis naam se Liyon khud ko bulayega."
            ) {
                DarkInput(value = name, onValueChange = { name = it; Prefs.setName(this@MainActivity, it) })
            }

            SettingsCard(
                title = "AWAAZ",
                subtitle = "Liyon ki bolne ki awaaz chuno."
            ) {
                DarkInput(value = voice, onValueChange = { voice = it; Prefs.setVoice(this@MainActivity, it) })
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Prefs.AVAILABLE_VOICES.forEach { v ->
                        val sel = voice.equals(v, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .background(if (sel) Color(0xFF1D4ED8) else Color(0xFF0B1220), RoundedCornerShape(10.dp))
                                .border(1.dp, if (sel) Color(0xFF38BDF8) else Color(0xFF1E2E4A), RoundedCornerShape(10.dp))
                                .clickable { voice = v; Prefs.setVoice(this@MainActivity, v) }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(v, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            SettingsCard(
                title = "LIVE MODEL",
                subtitle = "Gemini Live model ka naam (auto-fallback included)."
            ) {
                DarkInput(value = model, onValueChange = { model = it; Prefs.setModel(this@MainActivity, it) })
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Prefs.AVAILABLE_MODELS.forEach { m ->
                        val sel = model == m
                        Box(
                            modifier = Modifier
                                .background(if (sel) Color(0xFF1D4ED8) else Color(0xFF0B1220), RoundedCornerShape(10.dp))
                                .border(1.dp, if (sel) Color(0xFF38BDF8) else Color(0xFF1E2E4A), RoundedCornerShape(10.dp))
                                .clickable { model = m; Prefs.setModel(this@MainActivity, m) }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(m, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            SettingsCard(
                title = "API KEY",
                subtitle = "Gemini key chhupi rehti hai, aankh dabane par poori dikhegi."
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it; Prefs.setApiKey(this@MainActivity, it) },
                            singleLine = true,
                            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedBorderColor = Color(0xFF38BDF8),
                                unfocusedBorderColor = Color(0xFF1E2E4A),
                                focusedContainerColor = Color(0xFF050A14),
                                unfocusedContainerColor = Color(0xFF050A14)
                            ),
                            shape = RoundedCornerShape(12.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .background(Color(0xFF050A14), CircleShape)
                            .border(1.dp, Color(0xFF1E2E4A), CircleShape)
                            .clickable { showKey = !showKey },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(if (showKey) "🙈" else "👁", fontSize = 16.sp)
                    }
                }
            }

            SettingsCard(
                title = "YAADEIN",
                subtitle = "Liyon ko jo baatein yaad rehti hai, hatane ke liye X dabao."
            ) {
                if (memories.isEmpty()) {
                    Text("Abhi koi yaad save nahi hai.", color = Color(0xFF64748B), fontSize = 12.sp)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        memories.forEach { fact ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color(0xFF050A14), RoundedCornerShape(12.dp))
                                    .border(1.dp, Color(0xFF1E2E4A), RoundedCornerShape(12.dp))
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(fact, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .background(Color(0xFF7F1D1D), CircleShape)
                                        .clickable {
                                            MemoryStore.removeExact(this@MainActivity, fact)
                                            refreshMemories()
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("✕", color = Color(0xFFFCA5A5), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            SettingsCard(
                title = "BACKGROUND LISTEN (WAKE-UP)",
                subtitle = "App band/minimize hone ke baad bhi background me sune."
            ) {
                var bgOn by remember { mutableStateOf(Prefs.isBgMode(this@MainActivity)) }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Status: ${if (bgOn) "ON" else "OFF"}",
                        color = if (bgOn) Color(0xFF4ADE80) else Color(0xFFFBBF24),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Button(
                        onClick = {
                            val next = !bgOn
                            bgOn = next
                            Prefs.setBgMode(this@MainActivity, next)
                            if (!next) runCatching { stopService(Intent(this@MainActivity, LiyonBackgroundService::class.java)) }
                        },
                        shape = RoundedCornerShape(20.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0E2A47))
                    ) {
                        Text(if (bgOn) "BAND KARO" else "ON KARO", color = Color(0xFF38BDF8), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            SettingsCard(
                title = "ACCESSIBILITY",
                subtitle = "YouTube aur WhatsApp automation ke liye on hona chahiye."
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Status: ${if (accessibilityOn.value) "On" else "Off"}",
                        color = if (accessibilityOn.value) Color(0xFF4ADE80) else Color(0xFFFBBF24),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Button(
                        onClick = {
                            runCatching {
                                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            }.onFailure {
                                Toast.makeText(this@MainActivity, "Open Phone Settings -> Accessibility -> LIYON", Toast.LENGTH_LONG).show()
                            }
                        },
                        shape = RoundedCornerShape(20.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0E2A47))
                    ) {
                        Text("ON KARO", color = Color(0xFF38BDF8), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            SettingsCard(
                title = "LOGS",
                subtitle = "Live connection aur tool call status."
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 60.dp, max = 180.dp)
                        .background(Color(0xFF050A14), RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (logs.isEmpty()) {
                        Text("No logs yet.", color = Color(0xFF475569), fontSize = 11.sp)
                    } else {
                        logs.take(12).forEach { ln ->
                            Text(ln, color = Color(0xFF93C5FD), fontSize = 10.sp)
                        }
                    }
                }
            }

            Text(
                "Developer: Shubham Revatkar · LIYON AI v1.0",
                color = Color(0xFF64748B),
                fontSize = 11.sp,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 8.dp)
            )
        }
    }

    @Composable
    private fun SettingsCard(
        title: String,
        subtitle: String,
        content: @Composable ColumnScope.() -> Unit
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0E1729), RoundedCornerShape(16.dp))
                .border(1.dp, Color(0xFF1E2E4A), RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(title, color = Color(0xFF38BDF8), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Text(subtitle, color = Color(0xFF94A3B8), fontSize = 11.sp)
            Spacer(Modifier.height(2.dp))
            content()
        }
    }

    @Composable
    private fun DarkInput(value: String, onValueChange: (String) -> Unit) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                focusedBorderColor = Color(0xFF38BDF8),
                unfocusedBorderColor = Color(0xFF1E2E4A),
                focusedContainerColor = Color(0xFF050A14),
                unfocusedContainerColor = Color(0xFF050A14)
            ),
            shape = RoundedCornerShape(12.dp)
        )
    }
}
