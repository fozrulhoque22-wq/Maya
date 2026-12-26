package com.maya.ai

import android.content.Context
import android.net.Uri
import java.io.BufferedReader
import java.io.InputStreamReader

class DocsReader(private val ctx: Context) {
    fun readText(uri: Uri, maxChars: Int = 4000): String {
        val stream = ctx.contentResolver.openInputStream(uri) ?: return ""
        return stream.use { input ->
            BufferedReader(InputStreamReader(input)).use { reader ->
                val sb = StringBuilder()
                val buf = CharArray(1024)
                while (sb.length < maxChars) {
                    val n = reader.read(buf)
                    if (n <= 0) break
                    sb.append(buf, 0, n)
                }
                sb.toString().take(maxChars).trim()
            }
        }
    }

    fun summarizeLocal(text: String, maxLines: Int = 5): String {
        val lines = text.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(maxLines)
        return if (lines.isEmpty()) "Document khali hai." else lines.joinToString("\n• ", prefix = "• ")
    }
}
