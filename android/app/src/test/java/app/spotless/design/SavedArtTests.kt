// The covers saved with downloads (port of NowPlayingInfoTests' issue #8 checks).
package app.spotless.design

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SavedArtTests {
    private val dir: File = Files.createTempDirectory("covers").toFile()

    @After fun clean() { SavedArt.set(emptyMap()); dir.deleteRecursively() }

    @Test fun testASavedCoverIsFoundInAnySize() {
        SavedArt.set(mapOf("https://lh3.googleusercontent.com/a=w120-h120-l90-rj" to "/x/art/a.jpg"))
        assertEquals("/x/art/a.jpg", SavedArt.path("https://lh3.googleusercontent.com/a=w720-h720-l90-rj"))
        assertNull(SavedArt.path("https://lh3.googleusercontent.com/b=w720-h720-l90-rj"))
        assertEquals(SavedArt.key("https://i.ytimg.com/vi/abc_-1/hq720.jpg?sqp=x"), SavedArt.key("https://i.ytimg.com/vi_webp/abc_-1/maxresdefault.webp"))
        assertNotEquals(SavedArt.key("https://lh3.googleusercontent.com/a=w60-h60"), SavedArt.key("https://lh3.googleusercontent.com/b=w60-h60"))
    }

    /// It plays under another picture than the one saved: found by its song.
    @Test fun testASavedCoverIsFoundByItsSong() {
        val file = File(dir, "art/song-1.jpg").apply { parentFile!!.mkdirs(); writeText("jpg") }
        SavedArt.set(emptyMap(), dir = dir.path, done = setOf("song-1", "song-4"))
        val other = "https://i.ytimg.com/vi/frame/hq720.jpg"
        assertNull(SavedArt.path(other))
        SavedArt.know(other, "song-1")
        SavedArt.know(other, "song-2") // the same cover on a song that isn't downloaded
        assertEquals(file.path, SavedArt.path(other))
        SavedArt.know("https://x/none=w60", "song-3")
        assertNull("not downloaded", SavedArt.path("https://x/none=w60"))
        SavedArt.know("https://x/gone=w60", "song-4")
        assertNull("downloaded without its cover", SavedArt.path("https://x/gone=w60"))
    }
}
