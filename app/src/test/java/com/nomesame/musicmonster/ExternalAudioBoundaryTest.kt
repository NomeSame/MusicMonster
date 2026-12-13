package com.nomesame.musicmonster

import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ProviderInfo
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import com.nomesame.musicmonster.data.ExternalAudioRepository
import com.nomesame.musicmonster.state.ExternalAudioController
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 34])
class ExternalAudioBoundaryTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val uri = Uri.parse("content://review.external/track")
    private lateinit var provider: AudioBoundaryProvider

    @Before fun registerProvider() {
        provider = AudioBoundaryProvider()
        provider.attachInfo(app, ProviderInfo().apply { authority = uri.authority })
        ShadowContentResolver.registerProviderInternal(requireNotNull(uri.authority), provider)
    }

    @Test fun displayNamesAreBoundedAndOpenedDescriptorIsClosed() {
        provider.name = "ü🎵".repeat(300)
        assertEquals(provider.name!!.take(512), ExternalAudioRepository(app.contentResolver).title(uri))
        assertFalse("Readability probe leaked its file descriptor", provider.opened!!.fileDescriptor.valid())
    }

    @Test fun missingBlankAndBrokenMetadataStillAllowReadableAudio() {
        val repo = ExternalAudioRepository(app.contentResolver)
        listOf(null, "", "  ").forEach {
            provider.name = it
            assertEquals("Audio", repo.title(uri))
        }
        provider.metadataFailure = true
        assertEquals("Audio", repo.title(uri))
    }

    @Test fun unreadableAudioReportsFailureWithoutStartingAService() = runTest {
        provider.readFailure = true
        val context = RecordingAudioContext(app)
        val controller = ExternalAudioController(context, this)
        controller.open(view())
        withContext(Dispatchers.Default) { withTimeout(5_000) { controller.errors.first() } }
        assertTrue(context.starts.isEmpty())
    }

    @Test fun rejectedForegroundStartReportsFailure() = runTest {
        val context = RecordingAudioContext(app).apply { refuseStart = true }
        val controller = ExternalAudioController(context, this)
        controller.open(view())
        withContext(Dispatchers.Default) { withTimeout(5_000) { controller.errors.first() } }
        assertEquals(1, context.starts.size)
    }

    @Test fun readableAudioStartsOnlyTheExplicitServiceWithOneReadGrant() = runTest {
        val context = RecordingAudioContext(app)
        val controller = ExternalAudioController(context, this)
        controller.open(view().apply {
            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            putExtra("untrusted_extra", "must not cross the boundary")
        })
        coroutineContext.job.children.toList().joinAll()
        val command = context.starts.single()
        assertEquals(MusicService::class.java.name, command.component!!.className)
        assertEquals(uri, command.data)
        assertEquals(1, command.clipData!!.itemCount)
        assertEquals(uri, command.clipData!!.getItemAt(0).uri)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, command.flags)
        assertFalse(command.hasExtra("untrusted_extra"))
    }

    @Test fun cancelledScopeCannotStartPlaybackAfterAProviderReturns() = runTest {
        val owner = Job()
        val scope = CoroutineScope(owner + StandardTestDispatcher(testScheduler))
        val context = RecordingAudioContext(app)
        provider.entered = CountDownLatch(1)
        provider.release = CountDownLatch(1)
        val controller = ExternalAudioController(context, scope)
        try {
            controller.open(view())
            runCurrent()
            assertTrue("Provider was never opened", provider.entered!!.await(5, TimeUnit.SECONDS))
            owner.cancel()
            provider.release!!.countDown()
            owner.join()
            assertTrue(context.starts.isEmpty())
        } finally {
            provider.release!!.countDown()
            scope.cancel()
        }
    }

    @Test fun newerViewRequestSupersedesAProviderAlreadyReadingTheOldFile() = runTest {
        val context = RecordingAudioContext(app)
        val controller = ExternalAudioController(context, this)
        provider.entered = CountDownLatch(1)
        provider.release = CountDownLatch(1)
        try {
            controller.open(view())
            runCurrent()
            assertTrue("Provider was never opened", provider.entered!!.await(5, TimeUnit.SECONDS))
            // An invalid newer VIEW must cancel the old request too.
            controller.open(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("https://example.com/track"), "audio/wav"))
            withContext(Dispatchers.Default) { withTimeout(5_000) { controller.errors.first() } }
            provider.release!!.countDown()
            coroutineContext.job.children.toList().joinAll()
            assertTrue(context.starts.isEmpty())
        } finally { provider.release!!.countDown() }
    }

    private fun view() = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "audio/wav")
}

private class RecordingAudioContext(base: Context) : ContextWrapper(base) {
    val starts = mutableListOf<Intent>()
    var refuseStart = false
    override fun startService(service: Intent): ComponentName {
        starts.add(service)
        if (refuseStart) throw IllegalStateException("Fixture refuses service start")
        return requireNotNull(service.component)
    }
    override fun startForegroundService(service: Intent): ComponentName = startService(service)
}

class AudioBoundaryProvider : ContentProvider() {
    var name: String? = "Fixture.wav"
    var metadataFailure = false
    var readFailure = false
    var opened: ParcelFileDescriptor? = null
    var entered: CountDownLatch? = null
    var release: CountDownLatch? = null
    override fun onCreate() = true
    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
        check(mode == "r")
        entered?.countDown()
        check(release?.await(5, TimeUnit.SECONDS) != false) { "Provider fixture timed out" }
        if (readFailure) throw FileNotFoundException("Fixture is not readable")
        val file = File(requireNotNull(context).cacheDir, "review-external-audio-owned.wav")
        file.writeBytes(byteArrayOf(0, 0)) // Readability only; decoding belongs to the device test.
        val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        opened = fd
        return AssetFileDescriptor(fd, 0, file.length())
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor {
        if (metadataFailure) throw IllegalStateException("Fixture metadata unavailable")
        return MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf(name)) }
    }
    override fun getType(uri: Uri) = "audio/wav"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = error("Unexpected write")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = error("Unexpected write")
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = error("Unexpected write")
}
