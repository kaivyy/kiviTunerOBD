package com.kaivylabs.kivitunerobd.updater

/**
 * Semantic version parser and comparator handling `-debug` suffixes safely against release tags.
 */
data class SemanticVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: String? = null
) : Comparable<SemanticVersion> {

    override fun compareTo(other: SemanticVersion): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        if (patch != other.patch) return patch.compareTo(other.patch)

        val selfPre = preRelease
        val otherPre = other.preRelease
        return when {
            selfPre == null && otherPre == null -> 0
            selfPre == null -> 1
            otherPre == null -> -1
            else -> comparePreRelease(selfPre, otherPre)
        }
    }

    private fun comparePreRelease(a: String, b: String): Int {
        val partsA = a.split('.')
        val partsB = b.split('.')
        val count = minOf(partsA.size, partsB.size)
        for (i in 0 until count) {
            val left = partsA[i]
            val right = partsB[i]
            val leftNum = left.toLongOrNull()
            val rightNum = right.toLongOrNull()
            val cmp = when {
                leftNum != null && rightNum != null -> leftNum.compareTo(rightNum)
                leftNum != null -> -1
                rightNum != null -> 1
                else -> left.compareTo(right, ignoreCase = true)
            }
            if (cmp != 0) return cmp
        }
        return partsA.size.compareTo(partsB.size)
    }

    companion object {
        private val DIGITS_ONLY = Regex("^[0-9]+$")
        private val PRERELEASE_CHARS = Regex("^[A-Za-z0-9._-]+$")

        fun parseOrNull(raw: String): SemanticVersion? {
            val cleaned = raw.trim()
                .let { if (it.startsWith("v", ignoreCase = true)) it.substring(1) else it }
                .substringBefore('+')
                .trim()
            if (cleaned.isEmpty()) return null

            val dashIdx = cleaned.indexOf('-')
            val core = if (dashIdx >= 0) cleaned.substring(0, dashIdx) else cleaned
            val suffix = if (dashIdx >= 0) cleaned.substring(dashIdx + 1).trim() else null

            val segments = core.split('.')
            if (segments.isEmpty() || segments.size > 3) return null
            val numbers = IntArray(3)
            for (i in segments.indices) {
                val seg = segments[i]
                if (!DIGITS_ONLY.matches(seg)) return null
                val parsed = seg.toIntOrNull() ?: return null
                numbers[i] = parsed
            }

            if (suffix != null && suffix.isNotEmpty() && !PRERELEASE_CHARS.matches(suffix)) {
                return null
            }
            // Local Android debug builds use `<version>-debug`; compare them against their base version.
            val normalizedPre = suffix
                ?.takeIf { it.isNotEmpty() && !it.equals("debug", ignoreCase = true) }

            return SemanticVersion(
                major = numbers[0],
                minor = numbers[1],
                patch = numbers[2],
                preRelease = normalizedPre
            )
        }

        fun isNewerThan(currentRaw: String, candidateRaw: String): Boolean {
            val current = parseOrNull(currentRaw) ?: return false
            val candidate = parseOrNull(candidateRaw) ?: return false
            return candidate > current
        }
    }
}
