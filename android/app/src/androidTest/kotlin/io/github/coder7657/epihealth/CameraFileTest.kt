package io.github.coder7657.epihealth

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** On a phone, because the file's address can't be made on a Windows PC. */
@RunWith(AndroidJUnit4::class)
class CameraFileTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun thePhotoIsOnlyInOurOwnFolderAndGoes() {
        val camera = CameraFile(app)
        val address = camera.address()
        assertEquals("content", address.scheme)
        assertEquals("${app.packageName}.photos", address.authority)
        val photo = byteArrayOf(1, 2, 3)
        app.contentResolver.openOutputStream(address)!!.use { it.write(photo) }
        assertArrayEquals(photo, app.contentResolver.openInputStream(address)!!.use { it.readBytes() })
        camera.delete()
        assertFalse(File(app.cacheDir, "label").walk().any { it.isFile })
        camera.delete() // twice is no trouble
    }
}
