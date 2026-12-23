package fr.luba.poc.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Budget of the Aliyun commands (DumbyLuba#3), PyMammotion rules: spacing reserved per caller, rolling budget, ban
 * after a 429, both kept across processes.
 */
class AliyunRateLimitTest {
    private val hour = 3_600_000L

    private fun blockedBy(limit: AliyunRateLimit, now: Long): AliyunRateLimitedException? =
        try { limit.requireAllowed(now); null } catch (e: AliyunRateLimitedException) { e }

    /** In-memory [AliyunRateLimit.Store], as the preferences of a process that restarts. */
    private class MemoryStore : AliyunRateLimit.Store {
        var saved: AliyunRateLimit.Saved? = null
        override fun read() = saved
        override fun write(saved: AliyunRateLimit.Saved) { this.saved = saved }
    }

    @Test fun `commands sent together are spaced one after the other`() {
        val limit = AliyunRateLimit(spacingMs = 2_000)
        assertEquals(listOf(0L, 2_000L, 4_000L), List(3) { limit.reserve(10_000) })
        assertEquals("a late command waits for nobody", 0L, limit.reserve(20_000))
    }

    @Test fun `the budget of the window refuses the next command until the oldest one leaves it`() {
        val limit = AliyunRateLimit(sendLimit = 3, windowMs = 12 * hour)
        listOf(0L, hour, 2 * hour).forEach { limit.requireAllowed(it); limit.sent(it) }
        val refused = blockedBy(limit, 3 * hour)
        assertFalse("own budget, not a ban of the cloud", refused!!.byCloud)
        assertEquals(9 * hour, refused.retryInMs)
        assertEquals(9 * hour, limit.blockedMs(3 * hour))
        assertEquals("the first command left the window", null, blockedBy(limit, 12 * hour))
    }

    @Test fun `a 429 bans every command for 12 hours, never retried sooner`() {
        val limit = AliyunRateLimit()
        assertEquals(12 * hour, limit.limited(0))
        val refused = blockedBy(limit, hour)
        assertTrue(refused!!.byCloud)
        assertEquals(11 * hour, refused.retryInMs)
        assertTrue(refused.message, refused.message.orEmpty().startsWith("Cloud Aliyun : trop de requêtes, commandes cloud suspendues pendant 11 h 00 min"))
        assertEquals(0L, limit.blockedMs(12 * hour))
    }

    @Test fun `ban and budget kept by a new process, a time saved in the future brought back`() {
        val banned = MemoryStore()
        AliyunRateLimit(store = banned).apply { sent(0); limited(2_000) }
        assertTrue(blockedBy(AliyunRateLimit(store = banned), 5_000)!!.byCloud)
        assertEquals(12 * hour - 3_000, AliyunRateLimit(store = banned).blockedMs(5_000))
        // Clock set back by a day: the ban lasts 12 h at most from now.
        assertEquals(12 * hour, AliyunRateLimit(store = banned).blockedMs(-24 * hour))

        val used = MemoryStore()
        AliyunRateLimit(sendLimit = 2, store = used).apply { sent(0); sent(1_000) }
        val refused = blockedBy(AliyunRateLimit(sendLimit = 2, store = used), 5_000)
        assertFalse("budget of the previous process", refused!!.byCloud)
        assertEquals(12 * hour - 5_000, refused.retryInMs)
    }

    @Test fun `remaining time readable in the status`() {
        assertEquals("40 s", AliyunRateLimit.duration(39_001))
        assertEquals("5 min", AliyunRateLimit.duration(4 * 60_000 + 1))
        assertEquals("11 h 05 min", AliyunRateLimit.duration(11 * hour + 5 * 60_000))
    }
}
