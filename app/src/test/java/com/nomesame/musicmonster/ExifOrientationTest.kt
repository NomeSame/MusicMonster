package com.nomesame.musicmonster

import android.graphics.Matrix
import com.nomesame.musicmonster.ui.theme.exifOrientationMatrix
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 34])
class ExifOrientationTest {
    @Test fun allEightExifOrientationsTransformTheImageAxesCorrectly() {
        val expected = listOf(1f to 2f, -1f to 2f, -1f to -2f, 1f to -2f,
            2f to 1f, -2f to 1f, -2f to -1f, 2f to -1f)
        expected.forEachIndexed { index, (x, y) ->
            val point = floatArrayOf(1f, 2f)
            (exifOrientationMatrix(index + 1) ?: Matrix()).mapPoints(point)
            assertEquals("EXIF ${index + 1} x", x, point[0], 0.0001f)
            assertEquals("EXIF ${index + 1} y", y, point[1], 0.0001f)
        }
    }
    @Test fun undefinedAndUnknownTagsLeaveTheImageUnchanged() {
        for (orientation in listOf(0, 1, -1, Int.MAX_VALUE)) assertNull(exifOrientationMatrix(orientation))
    }
}
