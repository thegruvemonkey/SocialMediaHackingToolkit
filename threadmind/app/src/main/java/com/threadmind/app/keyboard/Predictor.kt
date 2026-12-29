package com.threadmind.app.keyboard

/** Suggests words from texts the person has sent. Suggestions are only ever inserted by a tap. */
class Predictor(sent: List<String>) {
    private val counts = HashMap<String, Int>()
    private val next = HashMap<String, HashMap<String, Int>>()
    private val shown = HashMap<String, String>()

    init {
        val forms = HashMap<String, HashMap<String, Int>>()
        for (body in sent) {
            var previous = ""
            for (w in word.findAll(body).map { it.value }) {
                if (w.length > 20) { previous = ""; continue }
                val key = w.lowercase()
                counts.merge(key, 1, Int::plus)
                forms.getOrPut(key) { HashMap() }.merge(w, 1, Int::plus)
                next.getOrPut(previous) { HashMap() }.merge(key, 1, Int::plus)
                previous = key
            }
        }
        // Remember how each word is usually written, so names keep their capitals.
        forms.forEach { (k, f) -> shown[k] = f.maxBy { it.value }.key }
    }

    fun suggest(before: String): List<String> {
        val current = before.takeLastWhile { it.isLetter() || it == '\'' }
        val head = before.dropLast(current.length)
        val previous = if (head.trimEnd().lastOrNull()?.let { it in ".!?\n" } != false) "" else word.findAll(head).lastOrNull()?.value?.lowercase().orEmpty()
        val follows = next[previous].orEmpty()
        val typed = current.lowercase()
        val picks = if (typed.isEmpty()) {
            follows.entries.sortedByDescending { it.value }.map { it.key }
        } else {
            fun score(w: String) = counts.getValue(w) + 20 * (follows[w] ?: 0)
            val completions = counts.keys.filter { it.startsWith(typed) && it != typed && counts.getValue(it) > 1 }.sortedByDescending(::score)
            val fixes = if (typed.length < 3 || (counts[typed] ?: 0) > 1) emptyList()
            else edits(typed).filter { (counts[it] ?: 0) > 2 }.sortedByDescending(::score)
            (fixes.take(1) + completions + fixes.drop(1)).distinct()
        }
        return picks.take(3).map { w ->
            val form = shown[w] ?: w
            if (current.firstOrNull()?.isUpperCase() == true) form.replaceFirstChar { it.uppercase() } else form
        }
    }

    private fun edits(w: String): Set<String> = buildSet {
        for (i in 0..w.length) {
            val a = w.substring(0, i)
            val b = w.substring(i)
            if (b.isNotEmpty()) add(a + b.drop(1))
            if (b.length > 1) add(a + b[1] + b[0] + b.drop(2))
            for (c in LETTERS) { add(a + c + b); if (b.isNotEmpty()) add(a + c + b.drop(1)) }
        }
        remove(w)
    }

    private companion object {
        val word = Regex("""\p{L}[\p{L}']*""")
        const val LETTERS = "abcdefghijklmnopqrstuvwxyz'"
    }
}
