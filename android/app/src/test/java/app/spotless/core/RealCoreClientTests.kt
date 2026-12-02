// Not a Swift file: `RealCoreClient` against a recording `CoreBridge` (the JVM has no Rust core).
// Checks what Swift's `call(_:_:)` guarantees: api.ts command and argument names, nil arguments
// left out, models encoded with their wire keys, answers decoded leniently where Swift is (`Lossy`,
// `LooseString`, the flattened library snapshot), and events handed on in order.
package app.spotless.core

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private class FakeBridge : CoreBridge {
    val calls = ArrayList<Pair<String, JsonObject>>()
    val answers = HashMap<String, String>()
    var failWith: String? = null
    override val events = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 16)
    override suspend fun invoke(cmd: String, argsJson: String): String {
        calls.add(cmd to CoreJson.parseToJsonElement(argsJson).jsonObject)
        failWith?.let { throw CoreFailure(it) }
        return answers[cmd] ?: "null"
    }
    override fun uiMounted() {}
    override fun aoReload() {}
    override fun setAudioOutput(ao: String, pcmFile: String?) {}
    override fun setVolume(volume: Long) {}
    override fun position(): Double = 30.0
    override fun checkProxies(reason: String): Boolean = false
    override fun debugKillProxies() {}
    override fun debugKillProxyOnLoad() {}
    override fun audioCapabilities() = BridgeAudioCapabilities(pitch = true, reverb = false, speed = true, eqFlavor = "full")
    override fun discography(argsJson: String): String = """{"popular":[],"all":[],"album":[],"single":[],"compilation":[]}"""
}

class RealCoreClientTests {
    private val song = SongItem(videoId = "v1", title = "One", artists = "A", thumbnail = "t.jpg")

    @Test fun testArgumentsAreApiTsShaped() = runTest {
        val b = FakeBridge(); val core = RealCoreClient(b)
        core.playPlaylist(listOf(song), start = 0, context = PlayContext(PlayContext.Kind.dailyMix, id = "dailymix:x", title = "Mix"), shuffle = false)
        val (cmd, args) = b.calls.last()
        assertEquals("play_playlist", cmd)
        assertEquals("""{"kind":"daily_mix","id":"dailymix:x","title":"Mix","thumbnail":"t.jpg"}""", args["context"].toString())
        assertFalse("a mix has no source id", args.containsKey("sourceId"))
        assertFalse("nil arguments are left out", args.containsKey("startSecs"))
        assertEquals("""[{"video_id":"v1","title":"One","artists":"A","thumbnail":"t.jpg"}]""", args["items"].toString())

        core.playPlaylist(listOf(song), start = 1, context = PlayContext(PlayContext.Kind.search, id = "q", title = "q"), shuffle = true, startSecs = 4.5)
        val a2 = b.calls.last().second
        assertFalse("a search list has no core context", a2.containsKey("context"))
        assertEquals("\"q\"", a2["sourceId"].toString()); assertEquals("4.5", a2["startSecs"].toString())

        core.setRepeat(RepeatMode.one); assertEquals("""{"mode":"one"}""", b.calls.last().second.toString())
        core.setSpeed(1.5); assertEquals("episode", b.calls.last().second["target"]!!.toString().trim('"'))
        core.seekRelative(-45.0); assertEquals("seek" to """{"position":0.0}""", b.calls.last().let { it.first to it.second.toString() })
        core.importCreate(mapOf(2 to "Road"), local = true)
        assertEquals("""{"options":{"names":{"2":"Road"},"local":true}}""", b.calls.last().second.toString())
        core.removeManyFromPlaylist("VLPL1", listOf("v" to "s"))
        assertEquals("""[["v","s"]]""", b.calls.last().second["tracks"].toString())
        b.answers["podcast_set_settings"] = """{"sponsorblock":true,"sponsorblockCategories":["intro"]}"""
        b.answers["podcast_chapters"] = """{"chapters":[]}"""
        core.podcastSetSettings(sponsorblock = null, categories = listOf("intro"))
        assertEquals("""{"settings":{"sponsorblockCategories":["intro"]}}""", b.calls.last().second.toString())
        core.podcastChapters("e", durationSecs = 0.0); assertEquals("""{"id":"e"}""", b.calls.last().second.toString())
    }

    @Test fun testPlaylistCallsRouteByIdKind() = runTest {
        val b = FakeBridge(); val core = RealCoreClient(b)
        b.answers["add_to_playlist"] = "true"
        core.addToPlaylist("LOCALPLAYLIST:1", listOf(song)); assertEquals("lib_playlist_add", b.calls.last().first)
        core.addToPlaylist("VLPLabc", listOf(song)); assertEquals("add_to_playlist", b.calls.last().first)
        core.deletePlaylist("LOCALPLAYLIST:1"); assertEquals("lib_playlist_delete", b.calls.last().first)
        core.deletePlaylist("VLPLabc"); assertEquals("delete_playlist", b.calls.last().first)
        core.updatePlaylist("VLPLabc", name = "N", description = null); assertEquals("edit_playlist_details", b.calls.last().first)
    }

    @Test fun testLenientAnswers() = runTest {
        val b = FakeBridge(); val core = RealCoreClient(b)
        b.answers["lib_snapshot"] = """{"likedIds":["a"],"playlists":[{"id":"LOCALPLAYLIST:1","name":"P","description":"","count":0,"pinned":false,"updatedAt":1},{"broken":true}],
            "folders":null,"pins":[{"itemId":"LOCALPLAYLIST:1","kind":"playlist"}],"saved":[{"id":"x","kind":"hologram","title":"?","addedAt":1}],
            "lastPlayed":{"a":5},"privateSession":{"enabled":true},"hiddenSongIds":["h"]}"""
        val s = core.librarySnapshot()
        assertEquals(listOf("LOCALPLAYLIST:1"), s.playlists.map { it.id })
        assertEquals(listOf("LOCALPLAYLIST:1"), s.pinnedIds)
        assertTrue(s.saved.isEmpty()); assertNull(s.folders)
        assertEquals(true, s.privateSession); assertEquals(listOf("h"), s.hiddenIds)

        b.answers["get_settings"] = """{"a":"x","b":true,"c":3,"d":1.5,"e":null}"""
        assertEquals(mapOf("a" to "x", "b" to "true", "c" to "3", "d" to "1.5", "e" to ""), core.getSettings())
        b.answers["set_crossfade_secs"] = "5.0"; assertEquals(5, core.setCrossfade(5))
        b.answers["get_lyrics"] = "null"; assertNull(core.getLyrics("v", "t", "a", null))
        b.answers["smart_home"] = """[{"id":"s","title":"Made for you","layout":"cards","source":"local","items":[{"kind":"playlist","id":"MFY_daily_2","title":"Daily Mix 2","thumbnail":"/tmp/a.svg","explicit":false}]},{"id":"z","title":"?","layout":"spiral","source":"x","items":[]}]"""
        val home = core.smartHome()
        assertEquals(1, home.size)
        assertTrue(home[0].items[0].thumbnail!!.startsWith("mfy:Daily%20Mix%202#"))
        assertEquals(AudioCaps(pitch = true, reverb = false, speed = true, eqFlavor = "full"), core.capabilities)
    }

    @Test fun testFailuresCarryTheCoresMessage() = runTest {
        val b = FakeBridge(); val core = RealCoreClient(b)
        b.failWith = "wrong_code:2"
        try { core.syncJoin(code = "000000", qr = null, host = null, port = null); fail("no error") } catch (e: CoreFailure) {
            assertEquals("wrong_code:2", e.message)
        }
    }

    @Test fun testEventsReachTheListenerInOrder() = runTest {
        val b = FakeBridge(); val core = RealCoreClient(b)
        val got = ArrayList<String>()
        core.setListener { name, json -> got.add("$name $json") }
        b.events.emit("position" to """{"position":1}""")
        b.events.emit("playback-state" to "\"paused\"")
        assertEquals(listOf("position {\"position\":1}", "playback-state \"paused\""), got)
    }
}
