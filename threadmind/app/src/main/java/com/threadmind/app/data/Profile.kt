package com.threadmind.app.data

data class Profile(
    val summary: String = "",
    val style: String = "",
    val facts: List<String> = emptyList(),
    val preferences: List<String> = emptyList(),
    val dates: List<String> = emptyList(),
    val openLoops: List<String> = emptyList(),
) {
    val isEmpty get() = summary.isBlank() && style.isBlank() && (facts + preferences + dates + openLoops).all { it.isBlank() }
}

private fun List<String>.pack() = map { it.replace('\n', ' ').trim() }.filter { it.isNotEmpty() }.joinToString("\n")
private fun String.unpack() = lines().filter { it.isNotBlank() }

fun Profile.toEntity(threadId: Long, now: Long, savedAt: Long = 0) = ProfileEntity(
    threadId, summary.trim(), style.trim(), facts.pack(), preferences.pack(), dates.pack(), openLoops.pack(), now, savedAt,
)

fun ProfileEntity.toProfile() = Profile(summary, style, facts.unpack(), preferences.unpack(), dates.unpack(), openLoops.unpack())

/** Writes the profile into a contact note without touching anything the person wrote there. */
object ContactNote {
    const val START = "--- ThreadMind Profile ---"
    const val END = "--- End ThreadMind Profile ---"

    fun block(p: Profile, date: String): String = buildString {
        appendLine(START)
        if (p.summary.isNotBlank()) appendLine(p.summary.trim())
        if (p.style.isNotBlank()) appendLine("Style: ${p.style.trim()}")
        fun section(title: String, items: List<String>) {
            val kept = items.map { it.trim() }.filter { it.isNotEmpty() }
            if (kept.isEmpty()) return
            appendLine().appendLine("$title:")
            kept.forEach { appendLine("• $it") }
        }
        section("Key facts", p.facts)
        section("Preferences", p.preferences)
        section("Important dates", p.dates)
        section("Open loops", p.openLoops)
        appendLine().appendLine("Updated $date")
        append(END)
    }

    /** Replaces a complete earlier block. If its end marker was removed, the old text is kept and a new block added. */
    fun merge(existing: String, block: String): String {
        val end = existing.indexOf(END)
        val start = if (end >= 0) existing.lastIndexOf(START, end) else -1
        if (start >= 0) return existing.substring(0, start) + block + existing.substring(end + END.length)
        return if (existing.isBlank()) block else existing.trimEnd() + "\n\n" + block
    }
}
