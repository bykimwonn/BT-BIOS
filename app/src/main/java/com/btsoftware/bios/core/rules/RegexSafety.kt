package com.btsoftware.bios.core.rules

/** Conservative regex checks for user-editable rules. Matching is still bounded by event size. */
object RegexSafety {
    private data class Group(var unboundedQuantifier: Boolean = false, var alternation: Boolean = false)

    fun validate(pattern: String) {
        require(pattern.length <= 2_048) { "Regex is too large" }
        require(!listOf("(?=", "(?!", "(?<=", "(?<!").any { pattern.contains(it) }) {
            "Lookaround is not allowed"
        }
        require(!hasBackreference(pattern)) { "Backreferences are not allowed" }
        require(!hasPathologicalQuantifier(pattern)) {
            "Nested unbounded or ambiguous repeated groups are not allowed"
        }
    }

    private fun hasBackreference(pattern: String): Boolean {
        var index = 0
        while (index < pattern.length - 1) {
            if (pattern[index] == '\\') {
                val next = pattern[index + 1]
                if (next in '1'..'9') return true
                index += 2 // Skip an escaped character, including a literal backslash.
            } else {
                index++
            }
        }
        return false
    }

    private fun hasPathologicalQuantifier(pattern: String): Boolean {
        val groups = mutableListOf<Group>()
        var escaped = false
        var inCharacterClass = false
        var index = 0
        while (index < pattern.length) {
            val char = pattern[index]
            if (escaped) {
                escaped = false
                index++
                continue
            }
            if (char == '\\') {
                escaped = true
                index++
                continue
            }
            if (inCharacterClass) {
                if (char == ']') inCharacterClass = false
                index++
                continue
            }
            when (char) {
                '[' -> inCharacterClass = true
                '(' -> groups += Group()
                ')' -> {
                    val group = groups.removeLastOrNull() ?: return false
                    val next = pattern.getOrNull(index + 1)
                    val outerQuantifier = when (next) {
                        '+', '*', '?' -> next.toString()
                        '{' -> if (isQuantifier(pattern, index + 1)) "{" else null
                        else -> null
                    }
                    val outerUnbounded = outerQuantifier == "+" || outerQuantifier == "*" ||
                        (outerQuantifier == "{" && isUnboundedQuantifier(pattern, index + 1))
                    // A top-level `?` is a bounded optional group, not an
                    // unbounded repeat. Keep rejecting nested optional
                    // alternation (its parent may be quantified later), nested
                    // unbounded repeats, and ambiguous alternation under +, *,
                    // or an open-ended {m,} repeat.
                    if ((group.unboundedQuantifier && outerQuantifier != null) ||
                        (group.alternation &&
                            (outerUnbounded || (outerQuantifier == "?" && groups.isNotEmpty())))
                    ) return true
                }
                '+', '*' -> groups.lastOrNull()?.unboundedQuantifier = true
                '{' -> if (isUnboundedQuantifier(pattern, index)) {
                    groups.lastOrNull()?.unboundedQuantifier = true
                }
                '|' -> groups.lastOrNull()?.alternation = true
            }
            index++
        }
        return false
    }

    private fun isQuantifier(pattern: String, start: Int): Boolean {
        val end = pattern.indexOf('}', start + 1)
        if (end < 0) return false
        val body = pattern.substring(start + 1, end)
        return body.matches(Regex("[0-9]+(?:,[0-9]*)?"))
    }

    private fun isUnboundedQuantifier(pattern: String, start: Int): Boolean {
        val end = pattern.indexOf('}', start + 1)
        if (end < 0) return false
        val body = pattern.substring(start + 1, end)
        val parts = body.split(',')
        return parts.size == 2 && parts[0].isNotEmpty() && parts[0].all { it.isDigit() } && parts[1].isEmpty()
    }
}
