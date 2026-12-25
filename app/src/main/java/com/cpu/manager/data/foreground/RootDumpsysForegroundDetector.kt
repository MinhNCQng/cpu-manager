package com.cpu.manager.data.foreground

import com.cpu.manager.data.shell.ShellExecutor

/**
 * Root fallback for foreground detection when Usage Access has not been granted.
 * Uses `grep -m` so dumpsys exits early once the focused activity line is found.
 */
class RootDumpsysForegroundDetector(
    private val shell: ShellExecutor,
) : ForegroundAppDetector {

    override suspend fun detectForegroundPackage(): String? {
        val activity = shell.exec(
            "dumpsys activity activities 2>/dev/null | grep -m 3 -E 'ResumedActivity|mResumedActivity|topResumedActivity'",
            asRoot = true,
        ).stdout
        ForegroundAppParser.parsePackage(activity)?.let { return it }

        val window = shell.exec(
            "dumpsys window 2>/dev/null | grep -m 3 -E 'mCurrentFocus|mFocusedApp'",
            asRoot = true,
        ).stdout
        return ForegroundAppParser.parsePackage(window)
    }
}
