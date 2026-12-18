package fr.luba.poc.gateway

import fr.luba.poc.Clock
import java.io.File
import org.json.JSONObject

/**
 * Journal of the gateway phone itself (`gateway-log.jsonl` in its files, one JSON object per line), kept across restarts.
 * Until 2026-11-30 the gateway events only went to logcat and the in-memory list of the gateway screen: the gateway phone
 * unreachable for 7 minutes on 2026-11-29 left no trace once logcat had wrapped. The file is capped: past [maxBytes] it
 * becomes `gateway-log.1.jsonl` (the previous one deleted), so at most twice [maxBytes] are kept.
 */
class GatewayLog(private val dir: File, private val maxBytes: Long = MAX_BYTES, private val now: () -> Long = Clock::now) {
    val file: File get() = File(dir, NAME)
    val previous: File get() = File(dir, PREVIOUS)

    @Synchronized fun write(event: String, detail: String, fields: Map<String, Any?> = emptyMap()) {
        runCatching {
            val line = JSONObject().put("timestamp", now()).put("event", event).put("detail", detail)
                .put("fields", JSONObject().apply { fields.forEach { (key, value) -> put(key, value ?: JSONObject.NULL) } })
                .toString()
            val target = file
            if (target.length() + line.length + 1 > maxBytes && target.length() > 0) {
                previous.delete()
                target.renameTo(previous)
            }
            target.appendText(line + "\n")
        }
    }

    companion object {
        const val NAME = "gateway-log.jsonl"
        const val PREVIOUS = "gateway-log.1.jsonl"
        const val MAX_BYTES = 2L * 1024 * 1024
    }
}
