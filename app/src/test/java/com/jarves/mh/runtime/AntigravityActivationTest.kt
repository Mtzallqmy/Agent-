package com.jarves.mh.runtime

import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AntigravityActivationTest {
    @get:Rule val temp = TemporaryFolder()
    private val binary get() = File(temp.root, "agy")
    private val marker get() = File(temp.root, ".version")

    private fun install(version: String, reported: String = version, target: File = marker) {
        val staged = temp.newFile().apply { writeText("binary $version") }
        activateAntigravity(staged, binary, target, version, reported, "Version mismatch")
    }

    @Test fun freshAndUpgrade() {
        install("1.1.27")
        assertEquals("binary 1.1.27", binary.readText())
        install(RuntimeInstaller.AGY_MINIMUM_VERSION)
        assertEquals(RuntimeInstaller.AGY_MINIMUM_VERSION, marker.readText())
        assertEquals("binary ${marker.readText()}", binary.readText())
    }

    @Test fun mismatchOrFailedMarkerPreservesPreviousExecutable() {
        install("1.1.27")
        assertThrows(IllegalStateException::class.java) { install("1.5.20", "1.5.2") }
        assertEquals("binary 1.1.27", binary.readText())
        assertThrows(IOException::class.java) { install("1.5.20", target = temp.newFolder()) }
        assertEquals("binary 1.1.27", binary.readText())
        assertEquals("1.1.27", marker.readText())
    }
}
