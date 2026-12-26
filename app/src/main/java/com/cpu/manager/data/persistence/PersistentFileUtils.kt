package com.cpu.manager.data.persistence

import android.util.Log
import java.io.File

internal fun backupCorruptFile(storageDir: File, file: File, tag: String) {
    runCatching {
        val backup = File(storageDir, "${file.name}.corrupt")
        if (backup.exists()) backup.delete()
        if (!file.renameTo(backup)) {
            file.copyTo(backup, overwrite = true)
        }
    }.onFailure { Log.w(tag, "Failed to back up corrupt file ${file.name}", it) }
}
