package com.nomesame.musicmonster

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.mutableStateListOf
import androidx.test.core.app.ApplicationProvider
import com.nomesame.musicmonster.data.PlaylistCodec
import com.nomesame.musicmonster.data.PlaylistRepository
import com.nomesame.musicmonster.model.Playlist
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 34], shadows = [PlaylistTransferResolver::class])
class PlaylistTransferRepositoryTest {
    private lateinit var repo: PlaylistRepository
    private val uri get() = Uri.parse("content://playlist-transfer.test/document")
    @Before fun setup() {
        PlaylistTransferResolver.reset()
        val context = ApplicationProvider.getApplicationContext<Context>()
        repo = PlaylistRepository(context.getSharedPreferences("owned-transfer", 0), context.contentResolver)
    }

    @Test fun exportReportsSuccessOnlyAfterUtf8WriteAndOneClose() {
        var closes = 0
        val stream = object : ByteArrayOutputStream() {
            override fun close() { closes++; super.close() }
        }
        PlaylistTransferResolver.output = { stream }
        assertTrue(repo.export(uri, listOf(Playlist("p", "音楽 🎵", mutableStateListOf("a", "a")))))
        assertEquals("wt", PlaylistTransferResolver.lastMode)
        assertEquals(1, closes)
        val exported = JSONArray(stream.toString("UTF-8")).getJSONObject(0)
        assertEquals("音楽 🎵", exported.getString("name"))
        assertEquals(2, exported.getJSONArray("songs").length())
    }

    @Test fun exportReportsNullPermissionWriteAndCloseFailuresInsteadOfSuccess() {
        var failedStreamClosed = false
        val failedStream = object : OutputStream() {
            override fun write(value: Int) { throw IOException("Owned full storage") }
            override fun close() { failedStreamClosed = true }
        }
        val streams: List<() -> OutputStream?> = listOf(
            { null },
            { throw SecurityException("Owned denied provider") },
            { failedStream },
            { object : ByteArrayOutputStream() { override fun close() { throw IOException("Owned close failure") } } },
        )
        streams.forEach { stream ->
            PlaylistTransferResolver.output = stream
            assertFalse(repo.export(uri, emptyList()))
        }
        assertTrue("A failed write must still close the owned provider stream", failedStreamClosed)
    }

    @Test fun readDistinguishesTheExactSizeBoundaryAndClosesRejectedStreams() {
        var closes = 0
        fun input(size: Int) = object : ByteArrayInputStream(ByteArray(size) { 32 }) {
            override fun close() { closes++; super.close() }
        }
        PlaylistTransferResolver.input = { input(PlaylistCodec.MAX_IMPORT_CHARS) }
        assertEquals(PlaylistCodec.MAX_IMPORT_CHARS,
            (repo.readForImport(uri) as PlaylistRepository.ImportRead.Text).value.length)
        PlaylistTransferResolver.input = { input(PlaylistCodec.MAX_IMPORT_CHARS + 1) }
        assertSame(PlaylistRepository.ImportRead.TooLarge, repo.readForImport(uri))
        assertEquals(2, closes)
    }

    @Test fun readNullPermissionAndCloseFailuresAreUnreadable() {
        val streams: List<() -> InputStream?> = listOf(
            { null },
            { throw SecurityException("Owned denied provider") },
            { object : ByteArrayInputStream("[]".toByteArray()) {
                override fun close() { throw IOException("Owned read close failure") }
            } },
        )
        streams.forEach { stream ->
            PlaylistTransferResolver.input = stream
            assertSame(PlaylistRepository.ImportRead.Unreadable, repo.readForImport(uri))
        }
    }

    @Test fun mergeResultDistinguishesAddedOccurrencesIdempotenceAndEmptyDocuments() {
        val target = mutableStateListOf(Playlist("p", "Mix", mutableStateListOf("a")))
        val json = """[{"id":"p","name":"Mix","songs":["a","a","b"]}]"""
        assertTrue(requireNotNull(repo.importWithResult(json, target, 0)).changed)
        assertEquals(listOf("a", "a", "b"), target.single().songIds.toList())
        val repeated = requireNotNull(repo.importWithResult(json, target, 0))
        assertTrue(repeated.hasRecords)
        assertFalse(repeated.changed)
        for (empty in listOf("[]", "[null,{},1]")) {
            val result = requireNotNull(repo.importWithResult(empty, target, 0))
            assertFalse(result.hasRecords)
            assertFalse(result.changed)
        }
        assertEquals(listOf("a", "a", "b"), target.single().songIds.toList())
    }

    @Test fun invalidImportStillLeavesAllExistingOccurrencesUntouched() {
        val original = Playlist("keep", "Keep", mutableStateListOf("a", "a"))
        val target = mutableStateListOf(original)
        for (raw in listOf("{bad", "[".repeat(10000) + "]".repeat(10000))) {
            assertNull(repo.importWithResult(raw, target, 0))
            assertSame(original, target.single())
            assertEquals(listOf("a", "a"), original.songIds.toList())
        }
    }
}

/** Owned streams only; unrelated Android provider behavior remains Robolectric's implementation. */
@Implements(ContentResolver::class)
class PlaylistTransferResolver : ShadowContentResolver() {
    @Implementation override fun openInputStream(uri: Uri): InputStream? =
        if (uri.authority == "playlist-transfer.test") input() else super.openInputStream(uri)
    @Implementation override fun openOutputStream(uri: Uri, mode: String): OutputStream? {
        if (uri.authority != "playlist-transfer.test") return super.openOutputStream(uri, mode)
        lastMode = mode
        return output()
    }
    companion object {
        var input: () -> InputStream? = { null }
        var output: () -> OutputStream? = { null }
        var lastMode: String? = null
        fun reset() { input = { null }; output = { null }; lastMode = null }
    }
}
