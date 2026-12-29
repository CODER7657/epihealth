package io.github.coder7657.epihealth

import io.github.coder7657.epihealth.core.FilledLabel
import io.github.coder7657.epihealth.core.GreyPicture
import io.github.coder7657.epihealth.core.LabelReader
import io.github.coder7657.epihealth.core.PhotoProblem
import io.github.coder7657.epihealth.core.ReadLabel
import io.github.coder7657.epihealth.core.evenLight
import io.github.coder7657.epihealth.core.fill
import io.github.coder7657.epihealth.core.problem
import io.github.coder7657.epihealth.core.tilt
import io.github.coder7657.epihealth.core.turned
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException

private const val LONGEST_MS = 25_000L

/** Fewer than these, or only the sizes, on an upright photo can also mean that the photo is lying on its side. */
private const val ENOUGH = 2

/** Finds the letters in a picture. It must stop soon when it is cancelled. */
fun interface TextReader {
    suspend fun read(picture: GreyPicture): String
}

enum class PhotoFailure { NOT_OPENED, TOO_SMALL, TOO_DARK, TOO_BRIGHT, BLURRED, NOTHING_FOUND, NO_READER }

sealed interface PhotoResult {
    data class Found(
        val filled: FilledLabel,
        /** Everything that was read, also what the drink's page has no field for. */
        val read: ReadLabel = ReadLabel(),
    ) : PhotoResult

    data class Failed(
        val why: PhotoFailure,
    ) : PhotoResult
}

/** From a photo to the numbers of its label, all of it on this phone. */
class PhotoReader(
    private val texts: TextReader,
    private val background: CoroutineDispatcher = Dispatchers.Default,
) {
    /** [open] gives the upright photo, or null when it can't be opened. */
    suspend fun read(open: suspend () -> GreyPicture?): PhotoResult =
        withContext(background) {
            val picture = open() ?: return@withContext PhotoResult.Failed(PhotoFailure.NOT_OPENED)
            picture.problem()?.let { return@withContext PhotoResult.Failed(it.failure()) }
            try {
                withTimeout(LONGEST_MS) { find(picture.evenLight()) }
            } catch (_: TimeoutCancellationException) {
                PhotoResult.Failed(PhotoFailure.NOTHING_FOUND)
            } catch (_: IOException) {
                PhotoResult.Failed(PhotoFailure.NO_READER)
            }
        }

    private suspend fun find(picture: GreyPicture): PhotoResult {
        var best = FilledLabel()
        var numbers = ReadLabel()
        for (quarters in listOf(0, 1, 3, 2)) {
            val upright = picture.quarterTurns(quarters)
            val straight = upright.tilt().let { if (it == 0.0) upright else upright.turned(it) }
            val read = LabelReader.read(texts.read(straight))
            val filled = read.fill()
            currentCoroutineContext().ensureActive()
            // The numbers are kept also when none of them is sugar or size.
            val isMore = filled.found.size == best.found.size && read.values.size > numbers.values.size
            if (filled.found.size > best.found.size || isMore) {
                best = filled
                numbers = read
            }
            if (best.found.size >= ENOUGH && numbers.values.isNotEmpty()) break
        }
        return if (best.found.isEmpty() && numbers.values.isEmpty()) {
            PhotoResult.Failed(
                PhotoFailure.NOTHING_FOUND,
            )
        } else {
            PhotoResult.Found(best, numbers)
        }
    }
}

private fun PhotoProblem.failure() =
    when (this) {
        PhotoProblem.TOO_SMALL -> PhotoFailure.TOO_SMALL
        PhotoProblem.TOO_DARK -> PhotoFailure.TOO_DARK
        PhotoProblem.TOO_BRIGHT -> PhotoFailure.TOO_BRIGHT
        PhotoProblem.BLURRED -> PhotoFailure.BLURRED
    }

/** Clockwise, for a photo that lies on its side. */
fun GreyPicture.quarterTurns(times: Int): GreyPicture {
    if (times == 0) return this
    val turned = ByteArray(pixels.size)
    val (wide, high) = if (times == 2) width to height else height to width
    for (y in 0 until height) {
        for (x in 0 until width) {
            val to =
                when (times) {
                    1 -> x * wide + (height - 1 - y)
                    2 -> (height - 1 - y) * wide + (width - 1 - x)
                    else -> (width - 1 - x) * wide + y
                }
            turned[to] = pixels[y * width + x]
        }
    }
    return GreyPicture(wide, high, turned)
}
