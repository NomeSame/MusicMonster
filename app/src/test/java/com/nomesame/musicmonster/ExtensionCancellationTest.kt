package com.nomesame.musicmonster

import android.content.*
import android.content.pm.*
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract as Docs
import androidx.test.core.app.ApplicationProvider
import com.nomesame.musicmonster.data.ExtensionJournal
import com.nomesame.musicmonster.extension.api.ExtensionContract as Contract
import com.nomesame.musicmonster.extensions.ExtensionRegistry
import com.nomesame.musicmonster.state.ExtensionController
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 34], manifest = Config.NONE)
class ExtensionCancellationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun resultCleanupMustFinishBeforeAnotherFolderRequestCanStart() = runTest {
        installProducer()
        val controller = ExtensionController(context, this) { fail("No output expected") }
        controller.result(android.app.Activity.RESULT_CANCELED, null)
        controller.start(ExtensionRegistry(context).actions().single(), null, "en")
        assertFalse(controller.needsFolder())
        runCurrent()
        assertFalse(controller.busy.value)
    }

    @Suppress("DEPRECATION")
    private fun installProducer() {
        val app = ApplicationInfo().apply { packageName = context.packageName; enabled = true }
        val pm = shadowOf(context.packageManager)
        pm.installPackage(PackageInfo().apply {
            packageName = app.packageName; applicationInfo = app; signatures = arrayOf(Signature("aabb"))
        })
        val info = ActivityInfo().apply {
            packageName = app.packageName; name = "fixture.Producer"; applicationInfo = app
            enabled = true; exported = true; permission = Contract.PERMISSION; nonLocalizedLabel = "Create audio"
            metaData = Bundle().apply { putInt(Contract.META_VERSION, Contract.VERSION); putString(Contract.META_OUTPUT, Contract.AUDIO) }
        }
        pm.addResolveInfoForIntent(Intent(Contract.ACTION), ResolveInfo().apply { activityInfo = info })
    }

    @Test fun cancellingDuringStageCreationCannotAdmitANewRequestBeforeCleanup() = runTest {
        installProducer()
        val provider = BlockingStageProvider()
        provider.attachInfo(context, ProviderInfo().apply { authority = "owned.stage" })
        ShadowContentResolver.registerProviderInternal("owned.stage", provider)
        val controller = ExtensionController(context, this) { fail("Cancelled stage was published") }
        val launches = mutableListOf<Intent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { controller.requests.collect { launches.add(it) } }
        val action = ExtensionRegistry(context).actions().single()
        val tree = Docs.buildTreeDocumentUri("owned.stage", "root")
        try {
            controller.start(action, tree, "en")
            runCurrent()
            withContext(Dispatchers.Default) {
                assertTrue("Stage creation was not reached", provider.entered.await(5, TimeUnit.SECONDS))
            }
            controller.cancel()
            runCurrent()
            assertTrue("A cancelled create must retain ownership until its stage has been cleaned", controller.busy.value)
            controller.start(action, tree, "en")
        } finally {
            provider.release.countDown()
            coroutineContext.job.children.toList().joinAll()
        }
        assertEquals(1, provider.creates)
        assertEquals(1, provider.deletes)
        assertTrue(launches.isEmpty())
        assertFalse(controller.busy.value)
        assertNull(ExtensionJournal(context).read())
    }
}

class BlockingStageProvider : ContentProvider() {
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    var creates = 0
    var deletes = 0
    private var exists = false
    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?) =
        MatrixCursor(requireNotNull(projection)).apply {
            val root = Docs.getDocumentId(uri) == "root"
            if (root || exists) addRow(projection.map { column -> when (column) {
                Docs.Document.COLUMN_MIME_TYPE -> if (root) Docs.Document.MIME_TYPE_DIR else "application/octet-stream"
                Docs.Document.COLUMN_DISPLAY_NAME -> if (root) "Root" else ".extension-owned.partial"
                Docs.Document.COLUMN_FLAGS -> if (root) Docs.Document.FLAG_DIR_SUPPORTS_CREATE else Docs.Document.FLAG_SUPPORTS_RENAME
                Docs.Document.COLUMN_SIZE -> 1L
                else -> null
            } }.toTypedArray())
        }
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        if (method.contains("create", true)) {
            creates++
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            exists = true
            return Bundle().apply { putParcelable("uri", Docs.buildDocumentUri("owned.stage", "stage")) }
        }
        check(method.contains("delete", true))
        deletes++; exists = false
        return Bundle()
    }
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = error("Unexpected insert")
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = error("Unexpected delete")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = error("Unexpected update")
}
