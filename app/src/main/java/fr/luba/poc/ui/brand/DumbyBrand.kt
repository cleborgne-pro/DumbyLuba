package fr.luba.poc.ui.brand

import android.os.Build
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import fr.luba.poc.R
import fr.luba.poc.i18n.tr
import kotlinx.coroutines.delay

object DumbyBrand {
    val Forest = Color(0xFF10291F)
    val Mint = Color(0xFFA7F3B9)
    val Cream = Color(0xFFF0FFF3)

    /** Mowed lawn stripes of the intro: the two tones a mower leaves, one per pass direction, just above [Forest]. */
    internal val StripeLight = Color(0xFF1B3F2E)
    internal val StripeDark = Color(0xFF153426)
}

/**
 * Timeline of the intro, in milliseconds from its first frame. The mascot leaves the system splash position while the
 * name comes in, a mower route stripes the lawn at the bottom, then everything fades out to the home screen.
 */
internal object IntroTimeline {
    const val RISE_MS = 480f
    const val NAME_START_MS = 160f
    const val TAGLINE_START_MS = 280f
    const val TEXT_FADE_MS = 320f
    const val MOW_START_MS = 160f
    const val MOW_MS = 820f
    const val END_MS = MOW_START_MS + MOW_MS
    const val HOLD_MS = 120L
    const val EXIT_MS = 200

    /** Progress 0..1 of a phase starting at [start] and lasting [length], at [t] ms. */
    fun phase(t: Float, start: Float, length: Float): Float = ((t - start) / length).coerceIn(0f, 1f)
}

/**
 * Size of the mascot box on the first frame: the Android 12+ system splash draws its 108-unit icon on 288 dp (192 dp
 * visible circle), the earlier launch background on 200 dp ([R.drawable.dumby_launch_background]). Starting from the
 * same box at the screen centre makes the hand-over invisible.
 */
private val SYSTEM_SPLASH_ICON = if (Build.VERSION.SDK_INT >= 31) 288.dp else 200.dp
private val MASCOT_FINAL = 224.dp
private const val MASCOT_FINAL_CENTRE = 0.36f
/** The drawn mascot ends 22.5 of its 108 units below the centre of its box; the name follows 20 dp under it. */
private const val MASCOT_BOTTOM_FROM_CENTRE = 22.5f / 108f
private val NAME_GAP = 20.dp
private const val LAWN_TOP = 0.66f
private const val LAWN_STRIPES = 5
private const val NAME_RISE_DP = 8f

/** Short intro, interruptible, with no network dependency and no robot command. */
@Composable
fun DumbyIntro(onFinished: () -> Unit) {
    val clock = remember { Animatable(0f) }
    val exit = remember { Animatable(1f) }
    val context = LocalContext.current
    val finish by rememberUpdatedState(onFinished)
    LaunchedEffect(Unit) {
        val motion = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        if (motion == 0f) {
            finish()
            return@LaunchedEffect
        }
        clock.animateTo(IntroTimeline.END_MS, tween(IntroTimeline.END_MS.toInt(), easing = LinearEasing))
        delay(IntroTimeline.HOLD_MS)
        exit.animateTo(0f, tween(IntroTimeline.EXIT_MS))
        finish()
    }
    val t = clock.value
    BoxWithConstraints(
        Modifier.fillMaxSize().background(DumbyBrand.Forest)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Button,
                onClickLabel = tr("Skip the startup animation", "Passer l'animation de démarrage")) { finish() },
    ) {
        val rise = FastOutSlowInEasing.transform(IntroTimeline.phase(t, 0f, IntroTimeline.RISE_MS))
        val mascot = introMascotSize(rise)
        val centre = lerp(maxHeight / 2, maxHeight * MASCOT_FINAL_CENTRE, rise)
        Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = exit.value }) {
            drawMowedLawn(IntroTimeline.phase(t, IntroTimeline.MOW_START_MS, IntroTimeline.MOW_MS))
        }
        Image(
            painterResource(R.drawable.dumby_mark), contentDescription = null,
            modifier = Modifier.align(Alignment.TopCenter).offset(y = centre - mascot / 2).size(mascot)
                .graphicsLayer { alpha = exit.value },
        )
        Column(
            Modifier.align(Alignment.TopCenter).offset(y = centre + mascot * MASCOT_BOTTOM_FROM_CENTRE + NAME_GAP)
                .padding(horizontal = 24.dp).graphicsLayer { alpha = exit.value },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val name = FastOutSlowInEasing.transform(IntroTimeline.phase(t, IntroTimeline.NAME_START_MS, IntroTimeline.TEXT_FADE_MS))
            Text("DumbyLuba", color = DumbyBrand.Cream, fontSize = 34.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp,
                modifier = Modifier.graphicsLayer { alpha = name; translationY = (1f - name) * NAME_RISE_DP.dp.toPx() })
            Spacer(Modifier.height(8.dp))
            val tagline = FastOutSlowInEasing.transform(IntroTimeline.phase(t, IntroTimeline.TAGLINE_START_MS, IntroTimeline.TEXT_FADE_MS))
            Text(tr("Your garden, simply.", "Votre jardin, simplement."), color = DumbyBrand.Mint.copy(alpha = 0.72f),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.graphicsLayer { alpha = tagline; translationY = (1f - tagline) * NAME_RISE_DP.dp.toPx() })
        }
    }
}

/**
 * Bottom of the intro: a lawn mowed in [LAWN_STRIPES] back-and-forth passes. Each pass leaves its stripe tone behind the
 * route head (a mint dot, the robot), the next one comes back the other way, as on a striped lawn; no route line, the
 * stripes alone show the passes.
 */
private fun DrawScope.drawMowedLawn(progress: Float) {
    val top = size.height * LAWN_TOP
    val stripe = (size.height - top) / LAWN_STRIPES
    val travelled = progress * LAWN_STRIPES
    for (i in 0 until LAWN_STRIPES) {
        val done = (travelled - i).coerceIn(0f, 1f)
        if (done <= 0f) break
        val y = top + i * stripe
        val towardsRight = i % 2 == 0
        val width = size.width * done
        val left = if (towardsRight) 0f else size.width - width
        drawRect(if (towardsRight) DumbyBrand.StripeLight else DumbyBrand.StripeDark, Offset(left, y), Size(width, stripe))
        val head = if (towardsRight) width else size.width - width
        if (done < 1f) drawCircle(DumbyBrand.Mint, 4.dp.toPx(), Offset(head, y + stripe / 2))
    }
    // Soft edge where the lawn meets the night: a tone shift within the forest green, no hard line.
    val fade = stripe * 0.6f
    drawRect(Brush.verticalGradient(listOf(DumbyBrand.Forest, DumbyBrand.Forest.copy(alpha = 0f)), startY = top, endY = top + fade),
        Offset(0f, top), Size(size.width, fade))
}

/** Box size of the mascot at [rise] (0 = system splash pose, 1 = final pose), exposed for the hand-over test. */
internal fun introMascotSize(rise: Float): Dp = lerp(SYSTEM_SPLASH_ICON, MASCOT_FINAL, rise)
