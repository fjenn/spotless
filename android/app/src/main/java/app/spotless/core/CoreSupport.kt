// Not a Swift file: the small pieces of Foundation the translated layer leans on (JSON coding the
// way `JSONEncoder` / `JSONDecoder` do it, `UserDefaults`, `Date()`, `.rounded()`, the unified log).
package app.spotless.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.serializer
import java.util.Locale
import kotlin.math.floor

/// `JSONDecoder()` / `JSONEncoder()`: unknown keys are ignored, a missing optional is null, nil is
/// left out when encoding and every other field is written (defaults included).
val CoreJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}

/// `JSONDecoder` reads a whole number written as a float (`0.0`, `12.0`, `3e2`: how the Rust core
/// writes an `f64` setting) into an `Int` field; kotlinx.serialization refuses it. Such numbers
/// become plain integers before decoding (a `Double` field reads either form).
fun foundationNumbers(e: JsonElement): JsonElement = when (e) {
    is JsonObject -> JsonObject(e.mapValues { foundationNumbers(it.value) })
    is JsonArray -> JsonArray(e.map { foundationNumbers(it) })
    is JsonPrimitive -> {
        val c = e.content
        if (!e.isString && e !is JsonNull && (c.contains('.') || c.contains('e') || c.contains('E'))) {
            val d = c.toDoubleOrNull()
            if (d != null && d == floor(d) && kotlin.math.abs(d) < 9.0e15) JsonPrimitive(d.toLong()) else e
        } else e
    }
}

/// Decode a core answer or event the way Swift's `JSONDecoder` does (see `foundationNumbers`).
fun <T> decodeCore(serializer: KSerializer<T>, json: String): T =
    CoreJson.decodeFromJsonElement(serializer, foundationNumbers(CoreJson.parseToJsonElement(json)))

inline fun <reified T> decodeJson(json: String): T = CoreJson.decodeFromString(json)
inline fun <reified T> decodeJsonOrNull(json: String): T? = try { CoreJson.decodeFromString<T>(json) } catch (_: Exception) { null }
inline fun <reified T> encodeJson(value: T): String = CoreJson.encodeToString(serializer<T>(), value)
inline fun <reified T> encodeJsonElement(value: T): JsonElement = CoreJson.encodeToJsonElement(serializer<T>(), value)

/// Swift's `Lossy<T>`: decodes an array, dropping elements the app's models can't represent (a
/// kind added on the desktop later) instead of failing the whole screen.
fun <T> lossyList(element: JsonElement, serializer: KSerializer<T>): List<T> {
    val out = ArrayList<T>()
    for (e in element as JsonArray) {
        try { out.add(CoreJson.decodeFromJsonElement(serializer, e)) } catch (x: Exception) {
            coreLog.debug("dropped an undecodable ${serializer.descriptor.serialName}: ${x.message?.take(200)}")
        }
    }
    return out
}
inline fun <reified T> lossyList(json: String): List<T> = lossyList(CoreJson.parseToJsonElement(json), serializer<T>())

/// `Date().timeIntervalSince1970`.
fun nowSecs(): Double = System.currentTimeMillis() / 1000.0

/// Swift's `.rounded()`: to nearest, halves away from zero (Kotlin's `round` goes to even).
fun Double.rounded(): Double = if (this < 0) -floor(-this + 0.5) else floor(this + 0.5)

/// `n.formatted()` in en_US: 12,345.
fun Int.formatted(): String = String.format(Locale.US, "%,d", this)

/// `Logger(subsystem:category:)`. Logcat on a device, stderr in JVM unit tests.
class CoreLogger(private val tag: String) {
    private fun log(level: Int, msg: String) {
        try { android.util.Log.println(level, tag, msg) } catch (_: Throwable) { System.err.println("[$tag] $msg") }
    }
    fun debug(msg: String) = log(3, msg)
    fun info(msg: String) = log(4, msg)
    fun notice(msg: String) = log(4, msg)
    fun warning(msg: String) = log(5, msg)
    fun error(msg: String) = log(6, msg)
}

val coreLog = CoreLogger("spotless.core")

/// `UserDefaults`: `standard` is SharedPreferences on a device (AppContainer installs it), memory in tests.
interface UserDefaults {
    fun objectForKey(key: String): Any?
    fun set(value: Any?, forKey: String)
    fun removeObject(forKey: String)

    fun string(forKey: String): String? = objectForKey(forKey) as? String
    fun bool(forKey: String): Boolean = when (val v = objectForKey(forKey)) { is Boolean -> v; is String -> v == "true" || v == "1"; is Number -> v.toInt() != 0; else -> false }
    fun integer(forKey: String): Int = when (val v = objectForKey(forKey)) { is Number -> v.toInt(); is String -> v.toIntOrNull() ?: 0; else -> 0 }
    fun double(forKey: String): Double = when (val v = objectForKey(forKey)) { is Number -> v.toDouble(); is String -> v.toDoubleOrNull() ?: 0.0; else -> 0.0 }
    @Suppress("UNCHECKED_CAST")
    fun stringArray(forKey: String): List<String>? = (objectForKey(forKey) as? List<*>)?.filterIsInstance<String>()

    companion object {
        @Volatile var standard: UserDefaults = MemoryUserDefaults()
    }
}

/// `UserDefaults(suiteName:)` for tests, and `standard` until the app installs the real one.
class MemoryUserDefaults : UserDefaults {
    private val map = java.util.concurrent.ConcurrentHashMap<String, Any>()
    override fun objectForKey(key: String): Any? = map[key]
    override fun set(value: Any?, forKey: String) { if (value == null) map.remove(forKey) else map[forKey] = value }
    override fun removeObject(forKey: String) { map.remove(forKey) }
}
