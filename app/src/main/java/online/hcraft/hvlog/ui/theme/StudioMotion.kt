package online.hcraft.hvlog.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring

/**
 * Shared spring tokens for Studio spatial motion and non-spatial effects.
 */
internal object StudioMotion {
    fun <T> spatialFast(): SpringSpec<T> =
        spring(dampingRatio = 0.78f, stiffness = 700f)

    fun <T> spatialDefault(): SpringSpec<T> =
        spring(dampingRatio = 0.80f, stiffness = 380f)

    fun <T> spatialSlow(): SpringSpec<T> =
        spring(dampingRatio = 0.82f, stiffness = 200f)

    fun <T> effectsFast(): SpringSpec<T> =
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 900f)

    fun <T> effectsDefault(): SpringSpec<T> =
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 480f)
}
