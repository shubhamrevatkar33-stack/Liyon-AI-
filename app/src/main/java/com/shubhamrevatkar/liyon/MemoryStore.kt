package com.shubhamrevatkar.liyon

import android.content.Context
import org.json.JSONArray
import java.io.File

/**
 * Layer-1 Persistent Memory (memory.json) — exact match to the video!
 * Tools: remember(fact), forget(fact), list_memories()
 */
object MemoryStore {
    private fun file(ctx: Context): File = File(ctx.filesDir, "memory.json")

    @Synchronized
    fun list(ctx: Context): List<String> {
        return try {
            val f = file(ctx)
            if (!f.exists()) return emptyList()
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.optString(i).trim()
                    if (item.isNotEmpty()) add(item)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    private fun save(ctx: Context, items: List<String>) {
        val arr = JSONArray()
        items.forEach { arr.put(it) }
        file(ctx).writeText(arr.toString(2), Charsets.UTF_8)
    }

    @Synchronized
    fun remember(ctx: Context, fact: String): String {
        val clean = fact.trim()
        if (clean.isEmpty()) return "Empty fact cannot be saved."
        val current = list(ctx).toMutableList()
        if (current.none { it.equals(clean, ignoreCase = true) }) {
            current.add(clean)
            save(ctx, current)
        }
        return "Saved in memory: $clean"
    }

    @Synchronized
    fun forget(ctx: Context, fact: String): String {
        val query = fact.trim().lowercase()
        if (query.isEmpty()) return "Specify what to forget."
        val current = list(ctx).toMutableList()
        val removed = current.filter { it.lowercase().contains(query) }
        if (removed.isEmpty()) return "No matching memory found for: $fact"
        current.removeAll(removed.toSet())
        save(ctx, current)
        return "Forgot: ${removed.joinToString("; ")}"
    }

    @Synchronized
    fun removeExact(ctx: Context, fact: String) {
        val current = list(ctx).toMutableList()
        if (current.remove(fact)) save(ctx, current)
    }

    fun formatForSystemPrompt(ctx: Context): String {
        val items = list(ctx)
        if (items.isEmpty()) return "No saved memories yet."
        return items.joinToString("\n") { "- $it" }
    }
}
