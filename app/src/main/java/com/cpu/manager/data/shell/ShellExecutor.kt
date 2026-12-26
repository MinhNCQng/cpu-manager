package com.cpu.manager.data.shell

import android.util.Log
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

fun shellQuote(value: String): String = "'" + value.replace("'", "'\"'\"'") + "'"

data class ShellResult(
    val stdout: List<String>,
    val stderr: List<String> = emptyList(),
    val exitCode: Int = 0,
) {
    val isSuccess: Boolean get() = exitCode == 0
}

interface ShellExecutor {
    suspend fun isRootGranted(): Boolean
    suspend fun refreshRootStatus(): Boolean
    suspend fun exec(command: String, asRoot: Boolean = true): ShellResult
}

class LibsuShellExecutor : ShellExecutor {

    private val shellMutex = Mutex()

    override suspend fun isRootGranted(): Boolean = withContext(Dispatchers.IO) {
        shellMutex.withLock {
            runCatching { Shell.getShell().isRoot }.getOrDefault(false)
        }
    }

    override suspend fun refreshRootStatus(): Boolean = withContext(Dispatchers.IO) {
        shellMutex.withLock {
            runCatching {
                Shell.getCachedShell()?.close()
                Shell.getShell().isRoot
            }.getOrDefault(false)
        }
    }

    override suspend fun exec(command: String, asRoot: Boolean): ShellResult =
        withContext(Dispatchers.IO) {
            shellMutex.withLock {
                runCatching {
                    val shell = Shell.getShell()
                    if (asRoot && !shell.isRoot) {
                        return@withLock ShellResult(
                            stdout = emptyList(),
                            stderr = listOf("Root shell is not granted"),
                            exitCode = -1,
                        )
                    }
                    val out = mutableListOf<String>()
                    val err = mutableListOf<String>()
                    val result = Shell.cmd(command).to(out, err).exec()
                    ShellResult(stdout = out, stderr = err, exitCode = result.code)
                }.getOrElse { ex ->
                    Log.w(TAG, "Shell command failed", ex)
                    ShellResult(
                        stdout = emptyList(),
                        stderr = listOf(ex.message ?: "Shell execution error"),
                        exitCode = -1,
                    )
                }
            }
        }

    private companion object {
        const val TAG = "LibsuShellExecutor"
    }
}
