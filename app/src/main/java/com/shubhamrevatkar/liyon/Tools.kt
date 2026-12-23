package com.shubhamrevatkar.liyon

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.ContactsContract
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Tools {

    fun setTorch(ctx: Context, on: Boolean): String {
        return try {
            val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull { cid ->
                cm.getCameraCharacteristics(cid).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return "Error: Flash unit not found."
            cm.setTorchMode(id, on)
            if (on) "Success: Torch turned ON." else "Success: Torch turned OFF."
        } catch (e: Exception) {
            "Error toggling torch: ${e.message}"
        }
    }

    fun getTime(): String {
        val sdf = SimpleDateFormat("EEEE, d MMMM yyyy, h:mm a", Locale.ENGLISH)
        return "Current date & time: ${sdf.format(Date())}"
    }

    fun getBattery(ctx: Context): String {
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val intent = ctx.registerReceiver(null, filter) ?: return "Error: Could not read battery."
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val pct = (level * 100) / scale
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL ||
            plugged != 0
        val plugText = when (plugged) {
            BatteryManager.BATTERY_PLUGGED_AC -> " (AC charger)"
            BatteryManager.BATTERY_PLUGGED_USB -> " (USB charger)"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> " (wireless charger)"
            else -> ""
        }
        return if (isCharging) {
            "Battery is $pct% and charging$plugText."
        } else {
            "Battery is $pct% and not charging."
        }
    }

    fun openApp(ctx: Context, rawName: String): String {
        val query = rawName.trim().lowercase()
        val alias = when (query) {
            "yt" -> "youtube"
            "wa" -> "whatsapp"
            "ig", "insta" -> "instagram"
            "fb" -> "facebook"
            "cam" -> "camera"
            else -> query
        }
        val pm = ctx.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(mainIntent, PackageManager.MATCH_ALL)

        var bestLabel = ""
        var bestPkg = ""
        var bestScore = 0
        for (ri in apps) {
            val label = ri.loadLabel(pm).toString()
            val l = label.lowercase()
            val pkg = ri.activityInfo.packageName
            val score = when {
                l == alias -> 100
                l.startsWith(alias) -> 85
                l.contains(alias) -> 70
                alias.contains(l) && l.length >= 3 -> 60
                pkg.lowercase().contains(alias) -> 50
                else -> 0
            }
            if (score > bestScore) {
                bestScore = score
                bestLabel = label
                bestPkg = pkg
            }
        }
        if (bestPkg.isEmpty()) return "App not found on this phone: $rawName"
        val launch = pm.getLaunchIntentForPackage(bestPkg) ?: return "Could not launch: $bestLabel"
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(launch)
        return "Opened $bestLabel"
    }

    fun setVolume(ctx: Context, percent: Int): String {
        val p = percent.coerceIn(0, 100)
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maxMusic = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val targetMusic = ((p / 100f) * maxMusic).toInt().coerceIn(0, maxMusic)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, targetMusic, 0)

        val maxCall = am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL).coerceAtLeast(1)
        val targetCall = ((p / 100f) * maxCall).toInt().coerceIn(1, maxCall)
        runCatching { am.setStreamVolume(AudioManager.STREAM_VOICE_CALL, targetCall, 0) }

        return "Volume set to $p%."
    }

    fun playYouTube(ctx: Context, query: String): String {
        val q = query.trim()
        if (q.isEmpty()) return "Error: Empty YouTube query."
        return try {
            LiyonAccessibilityService.requestYouTubeAutoPlay()
            val uri = Uri.parse("https://www.youtube.com/results?search_query=${URLEncoder.encode(q, "UTF-8")}")
            val i = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage("com.google.android.youtube")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(i)
            val note = if (LiyonAccessibilityService.isRunning) {
                "auto-playing top song result."
            } else {
                "opened search results (enable Accessibility in Settings for auto-play)."
            }
            "YouTube search opened for '$q' — $note"
        } catch (_: Exception) {
            "Error: YouTube app not available."
        }
    }

    fun sendWhatsAppMessage(ctx: Context, nameQuery: String, message: String): String {
        val contact = findClosestContact(ctx, nameQuery)
            ?: return "Contact not found matching: $nameQuery"
        val (displayName, phone) = contact
        val digits = phone.replace(Regex("[^0-9+]"), "").let {
            when {
                it.startsWith("+") -> it.drop(1)
                it.length == 10 -> "91$it"
                else -> it
            }
        }
        return try {
            LiyonAccessibilityService.requestWhatsAppSend()
            val encodedMsg = URLEncoder.encode(message, "UTF-8")
            val uri = Uri.parse("https://api.whatsapp.com/send?phone=$digits&text=$encodedMsg")
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage("com.whatsapp")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
            if (LiyonAccessibilityService.isRunning) {
                "WhatsApp message to $displayName queued and auto-sending: '$message'"
            } else {
                "Opened WhatsApp chat for $displayName with message '$message'. Enable Accessibility in Settings for auto-send."
            }
        } catch (_: Exception) {
            "Error: Could not open WhatsApp."
        }
    }

    fun sendInstagramMessage(ctx: Context, username: String, message: String): String {
        val cleanUser = username.trim().removePrefix("@").replace(" ", "")
        return try {
            // Copy message to clipboard so user can paste immediately if DM needs manual tap
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("LIYON Instagram Msg", message))
            val uri = Uri.parse("https://instagram.com/_u/$cleanUser")
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage("com.instagram.android")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
            "Opened Instagram profile @$cleanUser and copied message '$message' to clipboard. Tap Message & paste to send!"
        } catch (_: Exception) {
            runCatching {
                val launch = ctx.packageManager.getLaunchIntentForPackage("com.instagram.android")
                launch?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (launch != null) ctx.startActivity(launch)
            }
            "Opened Instagram app and copied message '$message' for '$username'."
        }
    }

    fun sendSms(ctx: Context, nameQuery: String, message: String): String {
        val contact = findClosestContact(ctx, nameQuery)
            ?: return "Contact not found matching: $nameQuery"
        val (displayName, phone) = contact
        return try {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(phone)}")).apply {
                putExtra("sms_body", message)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
            "Opened SMS to $displayName ($phone) with message '$message'."
        } catch (_: Exception) {
            "Error: Could not open SMS app."
        }
    }

    private fun findClosestContact(ctx: Context, raw: String): Pair<String, String>? {
        val q = raw.trim().lowercase()
        if (q.isEmpty()) return null
        val qTokens = q.split(Regex("\\s+")).filter { it.isNotBlank() }

        var bestName = ""
        var bestPhone = ""
        var bestScore = 0
        try {
            val cr = ctx.contentResolver
            val proj = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            cr.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, proj, null, null, null)?.use { c ->
                val nameIdx = c.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = c.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (c.moveToNext()) {
                    val nm = c.getString(nameIdx)?.trim() ?: continue
                    val ph = c.getString(numIdx)?.trim() ?: continue
                    val nl = nm.lowercase()
                    val score = when {
                        nl == q -> 100
                        nl.startsWith(q) -> 90
                        nl.contains(q) -> 80
                        qTokens.all { nl.contains(it) } -> 75
                        qTokens.any { it.length >= 3 && nl.contains(it) } -> 55
                        else -> similarity(nl, q)
                    }
                    if (score > bestScore && score >= 45) {
                        bestScore = score
                        bestName = nm
                        bestPhone = ph
                    }
                }
            }
        } catch (_: Exception) {
            return null
        }
        return if (bestPhone.isNotEmpty()) bestName to bestPhone else null
    }

    private fun similarity(a: String, b: String): Int {
        val longer = if (a.length >= b.length) a else b
        val shorter = if (a.length < b.length) a else b
        if (longer.isEmpty()) return 0
        val dist = levenshtein(longer, shorter)
        return (((longer.length - dist).toFloat() / longer.length.toFloat()) * 100).toInt()
    }

    private fun levenshtein(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val temp = dp[j]
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + cost)
                prev = temp
            }
        }
        return dp[b.length]
    }
}
