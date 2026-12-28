package io.github.coder7657.epihealth

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import io.github.coder7657.epihealth.core.Pictures
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.roundToInt

/**
 * The pictures around the present hour. They are read away from the main thread, the nearest first, and only a few
 * stay in memory. A picture that is missing or damaged is left out, and nothing waits for one.
 */
class DayPictures(
    private val scope: CoroutineScope,
    /** For phones with little memory: a quarter of the memory for each picture, and fewer of them. */
    private val isSmall: Boolean,
    private val background: CoroutineDispatcher = Dispatchers.IO,
    private val read: (name: String, isSmall: Boolean) -> Bitmap?,
) {
    private val worlds = HashMap<Int, Bitmap>()
    private val others = HashMap<String, Bitmap>()
    private val failed = HashSet<String>()

    /** Those of [failed] that may work later. */
    private val hadNoRoom = HashSet<String>()
    private var wanted = emptyList<Int>()
    private var center = 0
    private var small = OTHERS
    private var job: Job? = null
    private val order = if (isSmall) listOf(0, 1, -1, 2) else listOf(0, 1, -1, 2, 3, -2, 4)

    /** Changes with every picture that comes or goes, so that a drawing that reads it is drawn again. */
    var version by mutableIntStateOf(0)
        private set

    /** The world and the fog that hides it. */
    val isReady get() = worlds.isNotEmpty() && fog != null
    val person get() = others[PERSON]
    val kite get() = others[KITE]
    val fog get() = others[FOG]

    fun cube(index: Int): Bitmap? = others[CUBE + index]

    /** Only the page about sugar needs them. */
    fun addCubes() {
        small = OTHERS + List(CUBES) { CUBE + it }
        load()
    }

    fun world(index: Int): Bitmap? = worlds[index]

    fun nearest(index: Int): Bitmap? = worlds.minByOrNull { Pictures.between(it.key, index) }?.value

    /** Loads what the hour at this [position] needs, and first what lies ahead in the direction of turning. */
    fun aim(
        position: Double,
        isBackwards: Boolean = false,
    ) {
        center = position.roundToInt().mod(Pictures.COUNT)
        val side = if (isBackwards) -1 else 1
        wanted = order.map { (center + it * side).mod(Pictures.COUNT) }
        load()
    }

    /** Everything goes while the app can't be seen. [wake] brings it back. */
    fun sleep() {
        job?.cancel()
        forget { true }
        others.values.forEach(Bitmap::recycle)
        others.clear()
        version++
    }

    fun wake() {
        failed -= hadNoRoom
        hadNoRoom.clear()
        if (wanted.isNotEmpty()) load()
    }

    /** The phone needs memory while the app is open. */
    fun shrink() {
        job?.cancel()
        wanted = listOf(center)
        forget { it != center }
        version++
    }

    private fun load() {
        if (job?.isActive == true) return
        job =
            scope.launch {
                while (true) {
                    val index = wanted.firstOrNull { it !in worlds && nameOf(it) !in failed }
                    val other = small.firstOrNull { it !in others && it !in failed }
                    when {
                        // The first picture of the world alone, and then the small ones on it.
                        index != null && (index == wanted.first() || other == null) -> loadWorld(index)

                        other != null -> decode(other, isSmall = false)?.let { others[other] = it }

                        else -> break
                    }
                    version++
                }
            }
    }

    private suspend fun loadWorld(index: Int) {
        val picture = decode(nameOf(index), isSmall) ?: return
        worlds[index] = picture
        val spare = worlds.size - order.size
        if (spare > 0) {
            // Never one that is still wanted, because it would be loaded again and again.
            val far =
                (worlds.keys - wanted.toSet())
                    .sortedByDescending { Pictures.between(it, center) }
                    .take(spare)
                    .toSet()
            forget { it in far }
        }
    }

    private suspend fun decode(
        name: String,
        isSmall: Boolean,
    ): Bitmap? {
        val (picture, isFull) =
            withContext(background) {
                try {
                    read(name, isSmall) to false
                } catch (_: IOException) {
                    null to false
                } catch (_: RuntimeException) {
                    null to false
                } catch (_: OutOfMemoryError) {
                    null to true
                }
            }
        // Both only here, on the main thread, so that a return in between can't lose one.
        if (picture == null) failed += name
        if (isFull) hadNoRoom += name
        return picture
    }

    private fun forget(isGone: (Int) -> Boolean) {
        worlds.keys.filter(isGone).forEach { worlds.remove(it)?.recycle() }
    }

    companion object {
        private const val PERSON = "person"
        private const val KITE = "kite"
        private const val FOG = "fog"
        private const val CUBE = "cube"
        const val CUBES = 7
        private val OTHERS = listOf(FOG, PERSON, KITE)

        fun nameOf(index: Int) = "w" + index.toString().padStart(2, '0')

        fun reader(assets: AssetManager) =
            { name: String, isSmall: Boolean ->
                // A hardware picture lives only in the graphics memory, and is not copied again when it is drawn.
                // Some old phones can't make one.
                decode(assets, name, isSmall, Bitmap.Config.HARDWARE)
                    ?: decode(assets, name, isSmall, Bitmap.Config.ARGB_8888)
            }

        private fun decode(
            assets: AssetManager,
            name: String,
            isSmall: Boolean,
            config: Bitmap.Config,
        ): Bitmap? {
            val options =
                BitmapFactory.Options().apply {
                    inPreferredConfig = config
                    inSampleSize = if (isSmall) 2 else 1
                }
            return assets.open("day/$name.webp").use { BitmapFactory.decodeStream(it, null, options) }
        }
    }
}
