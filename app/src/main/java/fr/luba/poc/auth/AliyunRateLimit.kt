package fr.luba.poc.auth

import fr.luba.poc.i18n.tr

/**
 * Budget of the commands sent to the Aliyun cloud (`/thing/service/invoke`). Robots on that older cloud (firmware
 * before 1.30.25.1) have a send quota: past it, the API gateway answers 429 and refuses every command for hours
 * (DumbyLuba#3, 2026-11-03: LUBA 1 refused on every attempt, even a short account reading, after one retry per minute).
 * Same rules as PyMammotion (`transport/cloud.py`, `CloudTransport`: `_SEND_LIMIT`, `_SEND_WINDOW`,
 * `_RATE_LIMIT_DURATION`):
 * - at most [sendLimit] commands within a rolling [windowMs] (600 in 12 h), counted when they leave ([sent]);
 * - a 429 bans every command for [banMs] (12 h) ([limited]): retrying sooner is refused again, it is never done;
 * - one command every [spacingMs] at most, each caller reserving its turn ([reserve]).
 * The ban and the sends of the window are kept by [store], so that a new process does not send through them.
 * Times in ms, wall clock, given by the caller; a time saved in the future (clock set back) is brought back within
 * the window or the ban.
 */
class AliyunRateLimit(
    private val spacingMs: Long = SPACING_MS,
    private val sendLimit: Int = SEND_LIMIT,
    private val windowMs: Long = WINDOW_MS,
    private val banMs: Long = BAN_MS,
    private val store: Store = Store.NONE,
) {
    /** Ban end and send times of the window, as saved. */
    data class Saved(val bannedUntil: Long, val sends: List<Long>)

    /** Persistence of [Saved] across processes. */
    interface Store {
        fun read(): Saved?
        fun write(saved: Saved)
        companion object {
            val NONE = object : Store { override fun read(): Saved? = null; override fun write(saved: Saved) = Unit }
        }
    }

    private var nextSlotAt = 0L
    private var bannedUntil = 0L
    private val sends = ArrayDeque<Long>()
    private var restored = false

    /** Wait before sending a command at [now], its turn reserved: the next caller waits one more spacing. */
    @Synchronized fun reserve(now: Long): Long {
        val at = maxOf(now, nextSlotAt)
        nextSlotAt = at + spacingMs
        return at - now
    }

    /** Throws [AliyunRateLimitedException] when no command may leave at [now] (ban or budget used up). */
    @Synchronized fun requireAllowed(now: Long) {
        restore(now)
        val ban = bannedUntil - now
        if (ban > 0) throw AliyunRateLimitedException(ban, byCloud = true)
        val quota = quotaMs(now)
        if (quota > 0) throw AliyunRateLimitedException(quota, byCloud = false)
    }

    /** Time before a command may leave, 0 when allowed now. */
    @Synchronized fun blockedMs(now: Long): Long {
        restore(now)
        return maxOf(bannedUntil - now, quotaMs(now), 0)
    }

    /** A command left at [now]: counted in the window. */
    @Synchronized fun sent(now: Long) {
        restore(now)
        sends.addLast(now)
        while (sends.size > sendLimit) sends.removeFirst()
        save()
    }

    /** A 429 received at [now]: every command banned for [banMs], returned. */
    @Synchronized fun limited(now: Long): Long {
        restore(now)
        bannedUntil = now + banMs
        save()
        return banMs
    }

    /** Release of the budget: when the oldest send of a full window leaves it. */
    private fun quotaMs(now: Long): Long {
        while (sends.isNotEmpty() && sends.first() <= now - windowMs) sends.removeFirst()
        return if (sends.size < sendLimit) 0 else sends.first() + windowMs - now
    }

    private fun restore(now: Long) {
        if (restored) return
        restored = true
        val saved = store.read() ?: return
        bannedUntil = saved.bannedUntil.coerceAtMost(now + banMs)
        saved.sends.map { it.coerceAtMost(now) }.sorted().takeLast(sendLimit).forEach(sends::addLast)
    }

    private fun save() = store.write(Saved(bannedUntil, sends.toList()))

    companion object {
        /** One command every 2 s: a map reading stays quick within the budget. */
        const val SPACING_MS = 2_000L
        /** PyMammotion `_SEND_LIMIT`: commands allowed within [WINDOW_MS]. */
        const val SEND_LIMIT = 600
        /** PyMammotion `_SEND_WINDOW`: 12 h. */
        const val WINDOW_MS = 12 * 3_600_000L
        /** PyMammotion `_RATE_LIMIT_DURATION`: ban after a 429, 12 h. */
        const val BAN_MS = 12 * 3_600_000L
        /** HTTP status (or API code) of the gateway when the quota is exceeded. */
        const val TOO_MANY_REQUESTS = 429

        /** Remaining time for the status: "11 h 05 min", "5 min" or "40 s". */
        fun duration(ms: Long): String {
            val seconds = (ms + 999) / 1000
            val minutes = (seconds + 59) / 60
            return when {
                minutes >= 60 -> "${minutes / 60} h ${(minutes % 60).toString().padStart(2, '0')} min"
                seconds >= 60 -> "$minutes min"
                else -> "$seconds s"
            }
        }
    }
}

/**
 * Command not sent: banned by the Aliyun gateway after a 429 ([byCloud]) or DumbyLuba's budget used up; nothing is sent
 * before [retryInMs].
 */
class AliyunRateLimitedException(val retryInMs: Long, val byCloud: Boolean) : IllegalStateException(
    if (byCloud) tr("Aliyun cloud: too many requests, cloud commands paused for ${AliyunRateLimit.duration(retryInMs)} (quota of the older Mammotion cloud)",
        "Cloud Aliyun : trop de requêtes, commandes cloud suspendues pendant ${AliyunRateLimit.duration(retryInMs)} (quota de l’ancien cloud Mammotion)")
    else tr("Aliyun cloud: command budget used up (${AliyunRateLimit.SEND_LIMIT} in 12 h), next command in ${AliyunRateLimit.duration(retryInMs)}",
        "Cloud Aliyun : budget de commandes épuisé (${AliyunRateLimit.SEND_LIMIT} en 12 h), prochaine commande dans ${AliyunRateLimit.duration(retryInMs)}"))
