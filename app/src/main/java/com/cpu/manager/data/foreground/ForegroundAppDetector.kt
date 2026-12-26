package com.cpu.manager.data.foreground

object ForegroundAppParser {
    private val keywords = listOf(
        "ResumedActivity",
        "mResumedActivity",
        "topResumedActivity",
        "mCurrentFocus",
        "mFocusedApp",
    )
    private val componentRegex = Regex("""\b([A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+)/[A-Za-z0-9_.$]+""")

    fun parsePackage(lines: List<String>): String? {
        for (line in lines) {
            if (keywords.none { line.contains(it) }) continue
            val match = componentRegex.find(line) ?: continue
            return match.groupValues[1]
        }
        return null
    }
}

interface ForegroundAppDetector {
    suspend fun detectForegroundPackage(): String?
}
