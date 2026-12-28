package fr.luba.poc.gateway

import fr.luba.poc.Clock
import java.io.File
import org.json.JSONObject

/**
 * Persistent journal of the gateway phone itself (`gateway-log.jsonl` in its files directory, one JSON object per
 * line). Events previously went only to logcat and the in-memory screen list, leaving no trace once logcat wrapped.
 * Capped: past [maxBytes], it rotates to `gateway-log.1.jsonl` (replacing the previous part).
 */
class GatewayLog(private val dir: File, private val maxBytes: Long = MAX_BYTES, private val now: () -> Long = Clock::now) {
    val file: File get() = File(dir, NAME)
    val previous: File get() = File(dir, PREVIOUS)

    @Synchronized
    fun write(event: String, detail: String, fields: Map<String, Any?> = emptyMap()) {
        runCatching {
            val fieldObject = JSONObject().apply { fields.forEach { (key, value) -> put(key, value ?: JSONObject.NULL) } }
            val line = JSONObject()
                .put("timestamp", now())
                .put("event", event)
                .put("detail", detail)
                .put("fields", fieldObject)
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
