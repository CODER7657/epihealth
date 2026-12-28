package io.github.coder7657.epihealth

import android.animation.ValueAnimator
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.lerp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The glass glides to its new place when the words above it need more or less room. The words themselves never wait. */
class Glide(
    private val scope: CoroutineScope,
) {
    private var from = IntRect.Zero
    private var target = IntRect.Zero
    private var room: IntSize? = null
    private var job: Job? = null
    private var way by mutableFloatStateOf(1f)

    /** Where it stands now. It is asked at each layout, so the first frame with new words already has the old place. */
    fun to(
        top: Int,
        bottom: Int,
        /** In a new room it stands at its new place at once. */
        room: IntSize,
    ): IntRect {
        val next = IntRect(0, top, room.width, bottom)
        if (next != target) {
            from = lerp(from, target, way)
            target = next
            job?.cancel()
            if (room == this.room && ValueAnimator.areAnimatorsEnabled()) {
                way = 0f
                job = scope.launch { animate(0f, 1f, animationSpec = tween(FOG_LIFTS_MS)) { value, _ -> way = value } }
            } else {
                way = 1f
            }
            this.room = room
        }
        return lerp(from, target, way)
    }
}
