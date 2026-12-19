package com.jarves.mh

private val header = Regex("""(?im)\b(authorization|cookie|set-cookie|x-api-key)\s*:\s*[^\r\n]+""")
private val field = Regex("""(?i)(\b(?:access[_-]?token|refresh[_-]?token|id[_-]?token|token|api[_-]?key|password|secret|code|signature|sig|client_secret|state)\b["']?\s*[:=]\s*)(?:"[^"\r\n]*"|'[^'\r\n]*'|[^\s&,}]+)""")
private val credentials = Regex("""(?i)(https?://)[^\s/@]+@""")
private val key = Regex("""(?i)\b(?:bearer\s+\S+|gh[pousr]_[\w-]{10,}|github_pat_[\w-]+|sk-[\w-]{12,}|AIza[\w-]{20,})""")

internal fun redactDiagnostic(text: String): String = text
    .replace(header, "$1: [redacted]")
    .replace(credentials, "$1[redacted]@")
    .replace(field, "$1[redacted]")
    .replace(key, "[redacted]")
