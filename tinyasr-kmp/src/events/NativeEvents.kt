package tinyasr.internal.events

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal class EventProtocolException(message: String) : IllegalArgumentException(message)

internal data class TimedUnit(
    val text: String,
    val start: Duration,
    val end: Duration,
    val joinPrevious: Boolean,
)

internal data class Eou(val at: Duration, val probability: Float)

internal sealed interface NativeEvent {
    data class Commit(val units: List<TimedUnit>) : NativeEvent
    data class Partial(val open: List<TimedUnit>, val tail: List<TimedUnit>) : NativeEvent
    data class Replace(val units: List<TimedUnit>) : NativeEvent
    data class End(val notification: Eou) : NativeEvent
}

/** Bounds for one native return, not recording length or a transport queue. */
internal data class EventLimits(
    val jsonChars: Int = 4 * 1024 * 1024,
    val events: Int = 1024,
    val units: Int = 65536,
    val textChars: Int = 1024 * 1024,
    val depth: Int = 64,
) {
    init { require(jsonChars > 0 && events > 0 && units > 0 && textChars > 0 && depth > 0) }
}

/** Strict wire types. Unknown fields are ignored, unknown event kinds fail closed. */
internal class NativeEventParser(private val limits: EventLimits = EventLimits()) {
    fun parse(raw: String): List<NativeEvent> {
        if (raw.length > limits.jsonChars) fail("event JSON exceeds size limit")
        checkNesting(raw)
        val root = try { Json.parseToJsonElement(raw) }
        catch (_: SerializationException) { fail("invalid event JSON") }
        val events = root as? JsonArray ?: fail("expected event array")
        if (events.size > limits.events) fail("too many events")
        var units = 0
        var textChars = 0
        fun parseUnits(value: JsonElement?): List<TimedUnit> {
            val arr = value as? JsonArray ?: fail("expected timed unit array")
            if (arr.size > limits.units - units) fail("too many timed units")
            units += arr.size
            return arr.map { item ->
                val obj = item as? JsonObject ?: fail("expected timed unit object")
                val text = obj.string("text")
                if (text.length > limits.textChars - textChars) fail("timed text exceeds limit")
                textChars += text.length
                val startSeconds = obj.number("start")
                val endSeconds = obj.number("end")
                if (endSeconds < startSeconds) fail("negative timed unit interval")
                val start = obj.time("start")
                val end = obj.time("end")
                val join = obj["join"]?.let { v ->
                    val p = v as? JsonPrimitive ?: fail("invalid join flag")
                    if (p.isString) fail("invalid join flag")
                    p.booleanOrNull ?: fail("invalid join flag")
                } ?: false
                TimedUnit(text, start, end, join)
            }
        }
        // Validate the entire batch before the reducer sees any event.
        return events.map { value ->
            val obj = value as? JsonObject ?: fail("expected event object")
            when (obj.string("type")) {
                "commit" -> NativeEvent.Commit(parseUnits(obj["words"]))
                "replace" -> NativeEvent.Replace(parseUnits(obj["words"]))
                "partial" -> NativeEvent.Partial(parseUnits(obj["open"]), parseUnits(obj["tail"]))
                "eou" -> {
                    val p = obj.number("p")
                    if (p !in 0.0..1.0) fail("invalid EOU probability")
                    NativeEvent.End(Eou(obj.time("at"), p.toFloat()))
                }
                else -> fail("unknown native event kind")
            }
        }
    }
    // Bound nesting before recursive parsing and reject duplicate object keys,
    // including escaped spellings of the same key. JSON library otherwise
    // preserves only the last value. The library still validates full syntax.
    private fun checkNesting(raw: String) {
        val scopes = ArrayList<MutableSet<String>?>()
        var quoted = false
        var escaped = false
        var start = 0
        for (i in raw.indices) {
            val ch = raw[i]
            if (quoted) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') {
                    quoted = false
                    val keys = scopes.lastOrNull()
                    if (keys != null) {
                        var next = i + 1
                        while (next < raw.length && raw[next].isWhitespace()) next++
                        if (next < raw.length && raw[next] == ':') {
                            val key = try {
                                (Json.parseToJsonElement(raw.substring(start, i + 1)) as JsonPrimitive).content
                            } catch (_: SerializationException) { fail("invalid object key") }
                            if (!keys.add(key)) fail("duplicate object key")
                        }
                    }
                }
            } else when (ch) {
                '"' -> { quoted = true; start = i }
                '[', '{' -> {
                    if (scopes.size >= limits.depth) fail("event nesting exceeds limit")
                    scopes.add(if (ch == '{') mutableSetOf() else null)
                }
                ']', '}' -> {
                    if (scopes.isEmpty()) fail("invalid event nesting")
                    scopes.removeAt(scopes.lastIndex)
                }
            }
        }
    }
    private fun JsonObject.string(name: String): String {
        val v = this[name] as? JsonPrimitive ?: fail("missing string: $name")
        if (!v.isString) fail("expected string: $name")
        return v.content
    }
    private fun JsonObject.number(name: String): Double {
        val v = this[name] as? JsonPrimitive ?: fail("missing number: $name")
        if (v.isString) fail("expected number: $name")
        return v.doubleOrNull?.takeIf { it.isFinite() } ?: fail("invalid number: $name")
    }
    private fun JsonObject.time(name: String): Duration {
        val value = number(name)
        if (value < 0) fail("negative time: $name")
        return value.seconds.takeIf { it.isFinite() } ?: fail("time out of range")
    }
    private fun fail(message: String): Nothing = throw EventProtocolException(message)
}
