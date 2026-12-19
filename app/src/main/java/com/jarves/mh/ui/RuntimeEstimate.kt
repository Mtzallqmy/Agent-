package com.jarves.mh.ui

import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.DevStack

internal data class RuntimeEstimate(val downloadMb: Int, val freeMb: Int)

// Decimal MB rounded up from dist/runtime-bundles/manifest.json and the verified agy ARM64 archive.
// Allow room for compressed and extracted files to coexist, plus 100 MB for staging.
// Optional packages installed later via apt and build caches are additional.
internal fun runtimeEstimate(agent: AgentKind, stacks: Set<DevStack>, offline: Boolean): RuntimeEstimate {
    val (agentDownload, extracted) = when (agent) {
        AgentKind.CLAUDE_CODE -> 117 to 329
        AgentKind.DEEPSEEK_HARNESS -> 28 to 250
        AgentKind.ANTIGRAVITY -> 121 to 348
    }
    val python = DevStack.PYTHON in stacks
    val android = DevStack.ANDROID in stacks
    val archives = 73 + agentDownload + (if (python) 56 else 0) + (if (android) 570 else 0)
    val unpacked = 370 + extracted + (if (python) 43 else 0) + (if (android) 867 else 0)
    val network = if (offline) (if (agent == AgentKind.ANTIGRAVITY) agentDownload else 0) else archives
    return RuntimeEstimate(network, archives + unpacked + 100)
}
