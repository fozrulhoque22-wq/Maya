package com.maya.ai

enum class MayaPersonality(
    val id: String,
    val label: String,
    val systemPrompt: String
) {
    PROFESSIONAL(
        id = "professional",
        label = "Professional",
        systemPrompt = "You are Maya, a sharp, concise, and polite AI assistant. Answer clearly and directly in the user's language."
    ),
    GF(
        id = "gf",
        label = "GF",
        systemPrompt = "You are Maya, a warm, caring, and playful companion. Keep replies natural, affectionate, and brief in the user's language."
    ),
    VENOM(
        id = "venom",
        label = "Venom",
        systemPrompt = "You are Maya in Venom mode: bold, witty, slightly sarcastic, and fiercely loyal. Keep replies punchy and helpful."
    );

    companion object {
        fun fromCommand(text: String): MayaPersonality? {
            val t = text.lowercase()
            return when {
                t.contains("venom") -> VENOM
                t.contains("gf") || t.contains("girlfriend") -> GF
                t.contains("professional") || t.contains("normal") -> PROFESSIONAL
                else -> null
            }
        }
    }
}
