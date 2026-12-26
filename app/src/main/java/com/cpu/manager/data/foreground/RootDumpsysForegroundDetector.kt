package com.cpu.manager.data.foreground

import com.cpu.manager.data.shell.ShellExecutor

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
