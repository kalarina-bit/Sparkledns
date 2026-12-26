package cc.skysparkle.sparkledns

import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// The two renders of the stone: lit from inside while protection is on, dull while it is off.
// Decoded off the main thread and shared, like the logo.
object StoneArt {
    class Pair(val lit: ImageBitmap, val dull: ImageBitmap)

    @Volatile
    private var loaded: Pair? = null
    val cached: Pair? get() = loaded

    fun preload(context: Context) {
        if (loaded != null) return
        val app = context.applicationContext
        Thread({ runCatching { get(app) } }, "stone-load").start()
    }

    @Synchronized
    fun get(context: Context): Pair = loaded ?: Pair(
        ImageBitmap.imageResource(context.resources, R.drawable.stone_lit),
        ImageBitmap.imageResource(context.resources, R.drawable.stone_dull),
    ).also { loaded = it }

    fun clear() {
        loaded = null
    }
}

// Width to height of the renders
private const val STONE_RATIO = 790f / 883f

// Longest name that is still readable inside the stone
internal const val MAX_CAUGHT_LENGTH = 24

// Where a caught name sits: center, height and the widest it may get as fractions of the stone,
// tilt in degrees. The places keep clear of the rough edge and of the two gnats in the picture.
private class Slot(val x: Float, val y: Float, val size: Float, val width: Float, val tilt: Float)

private val Slots = listOf(
    Slot(0.52f, 0.285f, 0.088f, 0.64f, -11f),
    Slot(0.555f, 0.425f, 0.062f, 0.60f, -2f),
    Slot(0.475f, 0.565f, 0.076f, 0.66f, -8f),
    Slot(0.46f, 0.695f, 0.058f, 0.58f, 0f),
)

internal val CAUGHT_SLOTS = Slots.size

private val Ink = Color(0xFF260D02)

// The name as it is shown in the stone: without "www.", and of a long name only its last parts
internal fun caughtLabel(domain: String): String {
    var name = domain.trimEnd('.').lowercase().removePrefix("www.")
    while (name.length > MAX_CAUGHT_LENGTH) {
        val rest = name.substringAfter('.', "")
        if ('.' !in rest) return name.takeLast(MAX_CAUGHT_LENGTH - 1).let { "…$it" }
        name = rest
    }
    return name
}

// Puts the latest names into the stone. Names that are already inside keep their place, so a new
// one takes the place of the oldest instead of moving all the others.
internal fun trap(current: List<String?>, latest: List<String>, slots: Int = CAUGHT_SLOTS): List<String?> {
    val wanted = latest.distinct().take(slots)
    val result = MutableList(slots) { i -> current.getOrNull(i)?.takeIf { it in wanted } }
    val fresh = ArrayDeque(wanted.filter { it !in result })
    for (i in result.indices) if (result[i] == null) result[i] = fresh.removeFirstOrNull()
    return result
}

// The switch of the whole app: a piece of Baltic amber. Lit while protection is on, with the
// trackers blocked last stuck inside it, like insects in resin. Resting is the break in blocking: the
// stone only glimmers.
@Composable
fun AmberStone(
    on: Boolean,
    resting: Boolean,
    caught: List<String?>,
    enabled: Boolean,
    description: String,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val art by produceState(StoneArt.cached) {
        if (value == null) value = withContext(Dispatchers.IO) { runCatching { StoneArt.get(context) }.getOrNull() }
    }
    val light by animateFloatAsState(if (!on) 0f else if (resting) 0.3f else 1f, tween(if (on) 900 else 450, easing = Motion.Emphasized), label = "light")
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) 0.965f else 1f, tween(160), label = "press")
    val glow = Palette.Amber

    BoxWithConstraints(
        modifier = modifier
            .aspectRatio(STONE_RATIO)
            .drawWithCache {
                val radius = size.maxDimension * 0.78f
                val brush = Brush.radialGradient(
                    listOf(glow.copy(alpha = 0.34f), glow.copy(alpha = 0.10f), Color.Transparent),
                    center = Offset(size.width / 2, size.height / 2),
                    radius = radius,
                )
                onDrawBehind {
                    if (light > 0f) drawCircle(brush, radius, alpha = light)
                }
            }
            .graphicsLayer {
                scaleX = press
                scaleY = press
            }
            .toggleable(
                value = on,
                interactionSource = touch,
                indication = null,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = { onToggle() },
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        art?.let {
            Image(it.dull, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            Image(
                it.lit,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = light },
            )
        }

        // Sized by the stone, not by the system font size: the names are part of the picture, and
        // the list below shows them as normal text
        val width = maxWidth
        val density = LocalDensity.current
        Slots.forEachIndexed { index, slot ->
            AnimatedContent(
                targetState = caught.getOrNull(index)?.takeIf { on },
                transitionSpec = {
                    (fadeIn(tween(700, delayMillis = 120)) + scaleIn(tween(900, easing = Motion.Emphasized), initialScale = 1.35f)) togetherWith
                        fadeOut(tween(300))
                },
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(BiasAlignment(slot.x * 2 - 1, slot.y * 2 - 1))
                    .graphicsLayer {
                        rotationZ = slot.tilt
                        alpha = 0.88f * light
                    }
                    .clearAndSetSemantics { },
                label = "caught",
            ) { name ->
                if (name != null) {
                    val fit = minOf(slot.size, slot.width / (name.length * 0.56f))
                    Text(
                        name,
                        color = Ink,
                        fontFamily = DisplayFont,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = with(density) { (width * fit).toSp() },
                        letterSpacing = (-0.02).em,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}
