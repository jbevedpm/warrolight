package org.joya.control

import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

// The two kinds of Joya the app talks to, with no Android classes in here so
// the protocol can be tested on a computer.
//
// - Board: a badge, bike or strip. Its own WiFi, HTTP on port 80:
//   GET /api/state and /api/set?key=value (arduino/joya-badge, arduino/joya-tira).
// - Show: a computer running warrolight. WebSocket on port 8080, messages are
//   [event, data] (server/src/server.js).

/** What a widget button or the page can ask of any Joya. */
enum class Action { POWER, NEXT, PREV, BRIGHTER, DIMMER, EXTRA }

val BOARD_EFFECTS = listOf(
    "Chase", "Ripples", "Plasma", "Noise", "Sinelon", "Serendipity",
    "Sweep", "Bars", "Fire", "Blur", "Juggle", "Confetti",
)

fun client(sockets: SocketFactory? = null, dns: Dns? = null, timeoutMs: Long = 2500): OkHttpClient =
    OkHttpClient.Builder().apply {
        sockets?.let { socketFactory(it) }
        dns?.let { dns(it) }
        proxy(java.net.Proxy.NO_PROXY)
        connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        retryOnConnectionFailure(true)
        // A phone's connectivity check gets a redirect from the boards; a real
        // answer to /api/state never does.
        followRedirects(false)
    }.build()

interface Joya {
    val name: String
    /** badge, bike, joya2d, tira or show. */
    val kind: String
    /** The latest state known, in the shape the page expects. */
    fun state(): JSONObject
    @Throws(IOException::class) fun refresh(): JSONObject
    @Throws(IOException::class) fun act(action: Action): JSONObject
    /** A raw command from the page. */
    @Throws(IOException::class) fun set(key: String, value: String): JSONObject
    fun close() {}
}

class Board(private val http: OkHttpClient, private val host: String, private var raw: JSONObject) : Joya {
    override val name: String get() = raw.optString("name")
    override val kind: String get() = kindOf(raw)

    override fun state(): JSONObject = JSONObject(raw.toString())
        .put("type", "board").put("kind", kind).put("host", host)
        .put("effectName", BOARD_EFFECTS.getOrElse(raw.optInt("effect")) { "Efecto ${raw.optInt("effect") + 1}" })

    override fun refresh(): JSONObject {
        raw = call(http, host, "state", emptyMap()) ?: throw IOException("$host no contesta como una Joya")
        return state()
    }

    override fun set(key: String, value: String): JSONObject {
        val args = mapOf(key to value)
        // Values are absolute, so asking again after a lost answer is safe.
        val answer = try { call(http, host, "set", args) } catch (_: IOException) { call(http, host, "set", args) }
        raw = answer ?: throw IOException("$host no contesta como una Joya")
        return state()
    }

    override fun act(action: Action): JSONObject {
        refresh()
        val effect = raw.optInt("effect")
        val count = BOARD_EFFECTS.size
        return when (action) {
            Action.POWER -> set("power", if (raw.optInt("power") != 0) "0" else "1")
            Action.NEXT -> set("effect", ((effect + 1) % count).toString())
            Action.PREV -> set("effect", ((effect + count - 1) % count).toString())
            Action.BRIGHTER -> set("bri", step(LEVELS, raw.optInt("bri").toDouble(), true).toInt().toString())
            Action.DIMMER -> set("bri", step(LEVELS, raw.optInt("bri").toDouble(), false).toInt().toString())
            Action.EXTRA -> set("auto", if (raw.optInt("auto") != 0) "0" else "1")
        }
    }

    companion object {
        private val LEVELS = listOf(4.0, 8.0, 16.0, 32.0, 64.0, 128.0, 255.0)

        /** The board at `host`, or null when something else (or nothing) answers. */
        fun probe(http: OkHttpClient, host: String): Board? = try {
            call(http, host, "state", emptyMap())?.let { Board(http, host, it) }
        } catch (_: IOException) {
            null
        }

        private fun call(http: OkHttpClient, host: String, path: String, args: Map<String, String>): JSONObject? {
            val (name, port) = splitPort(host, 80)
            val url = HttpUrl.Builder().scheme("http").host(name).port(port).addPathSegments("api/$path")
                .apply { args.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
            http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) return null
                val json = try {
                    JSONObject(r.body?.string().orEmpty())
                } catch (_: org.json.JSONException) {
                    return null
                }
                val isJoya = listOf("name", "effect", "pal", "bri", "speed", "auto", "power").all(json::has)
                return if (isJoya) json else null
            }
        }

        // Only the strip firmware reports a shape. Its name tells a bike from a
        // 2D Joya: both leave the factory with the same settings.
        fun kindOf(s: JSONObject): String {
            val name = s.optString("name").lowercase()
            return when {
                !s.has("shape") -> "badge"
                "bike" in name -> "bike"
                s.optInt("shape") == 1 -> "joya2d"
                else -> "tira"
            }
        }
    }
}

class Show private constructor(private val http: OkHttpClient, private val host: String) : Joya {
    private val ready = CountDownLatch(1)
    private lateinit var socket: WebSocket
    private val lock = Any()
    private var full = JSONObject()
    private var changed = CountDownLatch(1)
    private var lastOn = 0.5
    @Volatile private var closed = false
    @Volatile var onChange: (() -> Unit)? = null

    // Only the branches made for the big Joya have favorites; master runs others.
    override val name: String get() = synchronized(lock) { if (full.has("favorites")) "Joya grande" else "Joya warrolight" }
    override val kind = "show"
    val alive: Boolean get() = !closed

    private fun open() {
        val (name, port) = splitPort(host, 8080)
        val request = Request.Builder().url("http://$name:$port/").build()
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) = receive(text)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = gone()
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                gone()
            }
            private fun gone() {
                closed = true
                ready.countDown()
                synchronized(lock) { changed.countDown() }
                onChange?.invoke()
            }
        })
    }

    private fun receive(text: String) {
        val message = try { JSONArray(text) } catch (_: org.json.JSONException) { return }
        synchronized(lock) {
            when (message.optString(0)) {
                "completeState" -> full = message.optJSONObject(1) ?: return
                "stateChange" -> message.optJSONObject(1)?.let { new -> new.keys().forEach { full.put(it, new.get(it)) } }
                "favorites" -> full.put("favorites", message.optJSONArray(1) ?: JSONArray())
                "evenBrightness" -> full.put("evenBrightness", message.optBoolean(1))
                else -> return
            }
            val bri = full.optDouble("globalBrightness", 0.0)
            if (bri > 0) lastOn = bri
            changed.countDown()
        }
        if (full.has("programs")) ready.countDown()
        onChange?.invoke()
    }

    override fun state(): JSONObject = synchronized(lock) {
        val current = full.optString("currentProgramName")
        JSONObject().put("type", "show").put("kind", kind).put("name", name).put("host", host)
            .put("programs", JSONArray(programs())).put("program", current).put("effectName", pretty(current))
            .put("favorites", full.optJSONArray("favorites") ?: JSONArray())
            // Older warrolight branches (master) have neither favorites nor drop.
            .put("remote", full.has("favorites"))
            .put("bri", full.optDouble("globalBrightness", 1.0))
            .put("power", if (full.optDouble("globalBrightness", 1.0) > 0) 1 else 0)
            .apply { if (full.has("evenBrightness")) put("even", full.optBoolean("evenBrightness")) }
    }

    override fun refresh(): JSONObject {
        if (closed) throw IOException("Se cortó la conexión con la Joya grande")
        return state()
    }

    override fun act(action: Action): JSONObject {
        val s = refresh()
        return when (action) {
            Action.POWER -> if (s.getBoolean("remote")) send("toggleBlackout", null) else
                send("setGlobalBrightness", if (s.getInt("power") != 0) 0 else lastOn)
            Action.NEXT, Action.PREV -> {
                val favorites = strings(s.getJSONArray("favorites"))
                val list = if (favorites.size > 1) favorites else strings(s.getJSONArray("programs"))
                if (list.isEmpty()) return s
                val at = list.indexOf(s.optString("program"))
                val to = if (action == Action.NEXT) at + 1 else if (at < 0) list.size - 1 else at + list.size - 1
                send("setCurrentProgram", list[to % list.size])
            }
            Action.BRIGHTER -> send("setGlobalBrightness", step(LEVELS, s.getDouble("bri"), true))
            Action.DIMMER -> send("setGlobalBrightness", step(LEVELS, s.getDouble("bri"), false))
            Action.EXTRA -> send("shockwave", null, answers = false)
        }
    }

    override fun set(key: String, value: String): JSONObject = when (key) {
        "bri" -> send("setGlobalBrightness", value.toDouble().coerceIn(0.0, 1.0))
        "program" -> send("setCurrentProgram", value)
        "favorite" -> send("toggleFavorite", value)
        "even" -> send("setEvenBrightness", value == "1")
        "drop" -> send("shockwave", value.ifEmpty { null }, answers = false)
        "power" -> act(Action.POWER)
        else -> throw IOException("Comando desconocido: $key")
    }

    private fun send(event: String, data: Any?, answers: Boolean = true): JSONObject {
        if (closed) throw IOException("Se cortó la conexión con la Joya grande")
        val wait = synchronized(lock) { CountDownLatch(1).also { changed = it } }
        val message = JSONArray().put(event).apply { if (data != null) put(data) }
        if (!socket.send(message.toString())) throw IOException("La Joya grande no recibió el comando")
        if (answers && (!wait.await(1500, TimeUnit.MILLISECONDS) || closed)) {
            throw IOException("La Joya grande no confirmó el comando")
        }
        return state()
    }

    // stripe-patterns crashes on every setup; the web remote leaves it out too.
    private fun programs(): List<String> = full.optJSONArray("programs")
        ?.let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("name") } }.orEmpty()
        .filter { it != "stripe-patterns" }

    // Closing waits for what was sent to go out.
    override fun close() {
        onChange = null
        socket.close(1000, null)
    }

    companion object {
        private val LEVELS = listOf(0.0, 0.05, 0.1, 0.25, 0.5, 0.75, 1.0)

        fun probe(http: OkHttpClient, host: String, waitMs: Long = 3000): Show? {
            val show = Show(http, host)
            show.open()
            val ok = show.ready.await(waitMs, TimeUnit.MILLISECONDS) && !show.closed
            if (!ok) show.socket.cancel()
            return if (ok) show else null
        }

        fun pretty(program: String): String = program
            .replace(Regex("([a-z])([A-Z])"), "$1 $2").split(Regex("[\\s_-]+")).filter { it.isNotEmpty() }
            .joinToString(" ") { if (it == it.uppercase()) it else it.lowercase() }
            .replaceFirstChar { it.uppercase() }
    }
}

private fun strings(a: JSONArray) = (0 until a.length()).map(a::getString)

/** The next stop above or below `now`. */
fun step(levels: List<Double>, now: Double, up: Boolean): Double =
    if (up) levels.firstOrNull { it > now * 1.02 + 1e-6 } ?: levels.last()
    else levels.lastOrNull { it < now * 0.98 - 1e-6 } ?: levels.first()

fun splitPort(host: String, default: Int): Pair<String, Int> {
    val port = host.substringAfterLast(':', "").toIntOrNull()
    return if (port != null) host.substringBeforeLast(':') to port else host to default
}
