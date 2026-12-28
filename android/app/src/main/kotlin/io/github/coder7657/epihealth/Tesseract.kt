package io.github.coder7657.epihealth

import android.content.Context
import com.googlecode.tesseract.android.TessBaseAPI
import io.github.coder7657.epihealth.core.GreyPicture
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException

private const val ENGLISH = "eng.traineddata"

/** The version of the data. A new one gets a new folder. */
private const val FOLDER = "reader-4.1.0"

/** Reads English and numbers with Tesseract, without the internet. */
class Tesseract(
    private val context: Context,
) : TextReader {
    /** It needs a lot of memory, so there is only one at a time, and none afterwards. */
    private val one = Mutex()

    override suspend fun read(picture: GreyPicture): String =
        one.withLock {
            val api =
                try {
                    TessBaseAPI()
                } catch (missing: LinkageError) {
                    throw IOException("not made for this kind of phone", missing)
                }
            try {
                if (!api.init(folder().path, "eng", TessBaseAPI.OEM_LSTM_ONLY)) throw IOException("can't start")
                // Each row of a table stays one line, also with a wide gap between its name and its number.
                api.pageSegMode = TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK
                api.setVariable("preserve_interword_spaces", "1")
                api.setImage(picture.pixels, picture.width, picture.height, 1, picture.width)
                recognise(api)
            } finally {
                api.recycle()
            }
        }

    private suspend fun recognise(api: TessBaseAPI): String =
        coroutineScope {
            val stopper =
                launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        api.stop()
                    }
                }
            // Only this call can be stopped. The plain text is ready after it.
            api.getHOCRText(0)
            val text = api.utF8Text.orEmpty()
            stopper.cancel()
            text
        }

    /** Tesseract reads its data only from a file. */
    private fun folder(): File {
        val folder = File(context.noBackupFilesDir, FOLDER)
        val data = File(folder, "tessdata/$ENGLISH")
        if (data.exists()) return folder
        val part = File(folder, "tessdata/$ENGLISH.part")
        part.parentFile?.mkdirs()
        context.assets.open(ENGLISH).use { from -> part.outputStream().use(from::copyTo) }
        // Only a whole file gets the name.
        if (!part.renameTo(data)) throw IOException("can't save the reader's data")
        return folder
    }
}
