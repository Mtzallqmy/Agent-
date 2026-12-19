package com.jarves.mh

import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.DevStack
import com.jarves.mh.ui.runtimeEstimate
import org.junit.Assert.*
import org.junit.Test

class StudioReliabilityTest {
    @Test fun diagnosticsHideHeaderFieldsUrlsAndTokens() {
        val message = """Authorization: Bearer confidential
            |Cookie: session=confidential
            |https://name:confidential@host/log?code=confidential&state=confidential
            |{"api_key":"confidential","password":"confidential phrase"}
            |Failed: Main.kt:14""".trimMargin()
        val safe = redactDiagnostic(message)
        assertFalse(safe.contains("confidential"))
        assertTrue(safe.contains("Main.kt:14"))
    }

    @Test fun externalAgyRemainsADownloadWithOfflineBundles() {
        val offline = runtimeEstimate(AgentKind.ANTIGRAVITY, emptySet(), true)
        assertEquals(121, offline.downloadMb)
        assertEquals(0, runtimeEstimate(AgentKind.CLAUDE_CODE, emptySet(), true).downloadMb)
        val full = runtimeEstimate(AgentKind.ANTIGRAVITY, setOf(DevStack.PYTHON, DevStack.ANDROID), false)
        assertEquals(820, full.downloadMb)
        assertTrue(full.freeMb > 2400)
    }
}
