package org.joya.control

import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class JoyasTest {
    private val server = MockWebServer()
    private val host get() = "127.0.0.1:${server.port}"
    private val asked = mutableListOf<String>()

    @After fun stop() = server.shutdown()

    private fun board(state: JSONObject) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                asked += request.path!!
                if (url.encodedPath == "/api/set") url.queryParameterNames.forEach { k ->
                    val v = url.queryParameter(k)!!
                    state.put(k, v.toIntOrNull() ?: v)
                    if (k == "effect") state.put("auto", 0)
                }
                return MockResponse().setBody(state.toString())
            }
        }
        server.start()
    }

    private fun badge() = JSONObject("""{"name":"Joya Badge 12AB","effect":11,"pal":2,"bri":64,"speed":100,"auto":1,"power":1,"map":1}""")
    private fun tira(name: String, shape: Int = 1) = JSONObject(badge().toString()).put("name", name).put("shape", shape).put("leds", 300).put("join", 1)

    @Test fun `tells the boards apart`() {
        assertEquals("badge", Board.kindOf(badge()))
        assertEquals("badge", Board.kindOf(badge().put("name", "Bike de Beve")))
        assertEquals("bike", Board.kindOf(tira("Joya Bike 03")))
        assertEquals("joya2d", Board.kindOf(tira("Mini Joya")))
        assertEquals("tira", Board.kindOf(tira("Living", shape = 0)))
    }

    @Test fun `a widget's buttons change the board`() {
        board(badge())
        val b = Board.probe(client(), host)!!
        assertEquals(0, b.act(Action.POWER).getInt("power"))
        assertEquals(1, b.act(Action.POWER).getInt("power"))
        assertEquals("wraps around", 0, b.act(Action.NEXT).getInt("effect"))
        assertEquals(11, b.act(Action.PREV).getInt("effect"))
        assertEquals(128, b.act(Action.BRIGHTER).getInt("bri"))
        assertEquals(64, b.act(Action.DIMMER).getInt("bri"))
        assertEquals(1, b.act(Action.EXTRA).getInt("auto"))
        b.set("name", "Joya de Ñoño & co")
        assertEquals("Joya de Ñoño & co", b.name)
    }

    @Test fun `anything else on port 80 is not a Joya`() {
        server.enqueue(MockResponse().setBody("<html>router</html>"))
        server.enqueue(MockResponse().setBody("""{"name":"tele"}"""))
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/login"))
        server.start()
        repeat(3) { assertNull(Board.probe(client(), host)) }
        assertNull("nobody there", Board.probe(client(), "127.0.0.1:1"))
        assertNull("nobody there", Show.probe(client(), "127.0.0.1:1"))
    }

    private fun show(modern: Boolean) {
        val s = JSONObject("""{"programs":[{"name":"PROGRAM_a"},{"name":"aliveDots"},{"name":"stripe-patterns"},{"name":"fire"}],"currentProgramName":"fire","globalBrightness":0.5}""")
        if (modern) s.put("favorites", JSONArray(listOf("fire", "aliveDots"))).put("evenBrightness", true)
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(JSONArray().put("completeState").put(s).toString())
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val m = JSONArray(text)
                asked += text
                when (m.getString(0)) {
                    "setCurrentProgram" -> s.put("currentProgramName", m.getString(1))
                    "setGlobalBrightness" -> s.put("globalBrightness", m.getDouble(1))
                    "toggleBlackout" -> s.put("globalBrightness", if (s.getDouble("globalBrightness") > 0) 0 else 0.5)
                    else -> return
                }
                webSocket.send(JSONArray().put("stateChange").put(JSONObject()
                    .put("currentProgramName", s.get("currentProgramName")).put("globalBrightness", s.get("globalBrightness"))).toString())
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
        }))
        server.start()
    }

    @Test fun `drives the big Joya`() {
        show(modern = true)
        val j = Show.probe(client(), host)!!
        assertEquals("Joya grande", j.name)
        assertEquals("steps through the favorites", "aliveDots", j.act(Action.NEXT).getString("program"))
        assertEquals("fire", j.act(Action.NEXT).getString("program"))
        assertEquals("aliveDots", j.act(Action.PREV).getString("program"))
        assertEquals(0, j.act(Action.POWER).getInt("power"))
        assertEquals(0.5, j.act(Action.POWER).getDouble("bri"), 0.001)
        assertEquals(0.75, j.act(Action.BRIGHTER).getDouble("bri"), 0.001)
        assertFalse(j.state().getJSONArray("programs").toString().contains("stripe-patterns"))
        j.act(Action.EXTRA)
        j.close()
        Thread.sleep(300)
        assertEquals("""["shockwave"]""", asked.last())
    }

    @Test fun `an older warrolight has no blackout, so off is brightness zero`() {
        show(modern = false)
        val j = Show.probe(client(), host)!!
        assertEquals(0, j.act(Action.POWER).getInt("power"))
        assertEquals(0.5, j.act(Action.POWER).getDouble("bri"), 0.001)
        assertEquals("with no favorites, goes through them all", "PROGRAM_a", j.act(Action.NEXT).getString("program"))
        assertEquals("aliveDots", j.act(Action.NEXT).getString("program"))
        assertEquals("fire", j.act(Action.NEXT).getString("program"))
        assertTrue(asked.none { "toggleBlackout" in it })
        j.close()
    }
}
