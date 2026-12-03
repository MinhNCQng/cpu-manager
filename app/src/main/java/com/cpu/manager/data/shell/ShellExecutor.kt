package com.cpu.manager.data.shell

import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class ShellResult(
    val exitCode: Int,
    val stdout: List<String>,
    val stderr: List<String> = emptyList(),
) {
    val isSuccess: Boolean get() = exitCode == 0
    val outputText: String get() = stdout.joinToString("\n")
    val errorText: String get() = stderr.joinToString("\n")
}

interface ShellExecutor {
    suspend fun isRootGranted(): Boolean
    suspend fun refreshRootStatus(): Boolean
    suspend fun exec(command: String, asRoot: Boolean = true): ShellResult
}

/**
 * Persistent root shell backed by topjohnwu's libsu 6.x.
 * Reuses a single cached shell process for the app's lifecycle and synchronizes
 * shell re-initialization against in-flight commands via a [Mutex].
 */
class LibsuShellExecutor : ShellExecutor {

    private val shellMutex = Mutex()

    override suspend fun isRootGranted(): Boolean = withContext(Dispatchers.IO) {
        shellMutex.withLock {
            runCatching {
                val cached = Shell.isAppGrantedRoot()
                cached ?: Shell.getShell().isRoot
            }.getOrDefault(false)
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
                            exitCode = 126,
                            stdout = emptyList(),
                            stderr = listOf("Root access not granted"),
                        )
                    }
                    val out = mutableListOf<String>()
                    val err = mutableListOf<String>()
                    val result = Shell.cmd(command).to(out, err).exec()
                    ShellResult(
                        exitCode = result.code,
                        stdout = out,
                        stderr = err,
                    )
                }.getOrElse { ex ->
                    ShellResult(
                        exitCode = -1,
                        stdout = emptyList(),
                        stderr = listOf(ex.message ?: "Shell execution error"),
                    )
                }
            }
        }
}
