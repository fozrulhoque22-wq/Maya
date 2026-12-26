package com.maya.ai

class DeepResearch(private val brain: Brain) {
    fun buildPrompt(topic: String, contextNote: String = ""): String {
        val cleanTopic = topic.trim()
        val cleanCtx = contextNote.trim()
        return buildString {
            append("Topic par structured, concise research do: $cleanTopic\n")
            append("Format: 1) Core summary, 2) Key facts/trade-offs, 3) Actionable next steps.\n")
            if (cleanCtx.isNotEmpty()) {
                append("Context:\n$cleanCtx")
            }
        }
    }

    fun run(topic: String, contextNote: String = ""): String {
        val prompt = buildPrompt(topic, contextNote)
        return brain.thinkText(prompt)?.trim().orEmpty().ifEmpty { "Research result nahi aaya." }
    }
}
