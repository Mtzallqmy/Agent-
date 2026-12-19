package com.jarves.mh.runtime

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Publish the version only after verifying the staged executable in the guest. */
internal fun activateAntigravity(
    staged: File,
    destination: File,
    marker: File,
    version: String,
    reported: String,
    failure: String,
) {
    check(reported.lineSequence().any { it.trim() == version }) { failure }
    val pending = File.createTempFile(".agy-version", ".pending", marker.parentFile)
    val backup = File(staged.parentFile, ".agy.previous")
    try {
        pending.writeText(version)
        // Preserve the old executable without doubling the required disk space.
        Files.deleteIfExists(backup.toPath())
        val replacing = destination.isFile
        if (replacing) Files.createLink(backup.toPath(), destination.toPath())
        Files.move(staged.toPath(), destination.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        try {
            Files.move(pending.toPath(), marker.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (error: Exception) {
            if (replacing) Files.move(backup.toPath(), destination.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            else Files.delete(destination.toPath())
            throw error
        }
        backup.delete()
    } finally {
        pending.delete()
    }
}
