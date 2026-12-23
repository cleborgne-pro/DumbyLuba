package fr.luba.poc.auth

/**
 * Monotonic clock of a cloud map reading ([fr.luba.poc.map.MapTransfer], same time source) that stands still while a
 * command is being sent ([excluding]): waiting for a command's turn (one every 2 s on the Aliyun cloud,
 * [AliyunRateLimit]) or for the HTTP reply is not time the robot took to answer. Without it, an element whose frames
 * were still arriving was asked again, and the robot started it over from its first frame (DumbyLuba#3, LUBA 1 stuck
 * at "0/8 elements read").
 */
internal class ReadingClock(private val elapsed: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private var excludedMs = 0L

    fun now(): Long = elapsed() - excludedMs

    /** Runs [block] without counting its duration, even when it fails. */
    suspend fun <T> excluding(block: suspend () -> T): T {
        val start = elapsed()
        try { return block() } finally { excludedMs += elapsed() - start }
    }
}
