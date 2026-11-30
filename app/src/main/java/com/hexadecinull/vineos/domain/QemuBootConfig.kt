package com.hexadecinull.vineos.domain

internal object QemuBootConfig {
    fun cores(requested: Int, available: Int): Int {
        val host = available.coerceIn(1, 8)
        return if (requested > 0) requested.coerceIn(1, host) else (host / 2).coerceIn(1, 4)
    }

    private val failure = Regex(
        """FATAL EXCEPTION|Fatal signal|system_server.*(died|crash|killed|fatal|exited)|Service 'zygote'.*(exited|received)|avc:.*denied|out of memory|oom-kill|watchdog|SIGSEGV|SIGABRT|SIGILL|linker.*(error|cannot)|CANNOT LINK EXECUTABLE|panic|lmkd.*kill|lowmemorykiller""",
        RegexOption.IGNORE_CASE,
    )

    fun failureClues(serial: String): String = serial.lineSequence()
        .filter { failure.containsMatchIn(it) }
        .toList()
        .takeLast(40)
        .joinToString("\n")
        .ifBlank { "(No matching failure in recent serial output; Android logcat may be required.)" }
}
