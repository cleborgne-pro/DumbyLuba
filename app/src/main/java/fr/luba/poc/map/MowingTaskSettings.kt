package fr.luba.poc.map

import android.content.Context
import androidx.core.content.edit
import fr.luba.poc.protocol.CutHeightRange
import fr.luba.poc.simulation.ReturnReserve
import kotlin.math.roundToInt
import org.json.JSONObject

/**
 * Last settings of the mowing task (Map → Mow → Task settings), restored on the next opening and after an app restart:
 * cutting height, passes of decreasing height ([CutPasses]), task speed, route mode, pass spacing, perimeter and
 * no-go zone loops, border order, U-turns, direction of the passes, direction of the spiral, Zamboni blocks, recharge thresholds. The outer loop offset has its own saved setting
 * ([OuterOffsetSetting]), and so does the travel speed (`RobotBle`).
 * Values read back are clamped to the slider ranges: an old or corrupted file cannot impose anything else.
 */
data class MowingTaskSettings(
    val heightMm: Float = 60f,
    val speedMps: Float = 0.3f,
    val mode: CoverageMode = CoverageMode.LINES,
    val spacingM: Float = 0.25f,
    val borderPasses: Int = 1,
    val noGoPasses: Int = 1,
    val bordersFirst: Boolean = true,
    val nearbyNoGo: Boolean = true,
    val chargeLow: Float = 20f,
    val chargeHigh: Float = 90f,
    /** Successive passes down to [heightMm] (1 = a single pass), the first one at [firstPassHeightMm]. */
    val heightPasses: Int = 1,
    val firstPassHeightMm: Float = 70f,
    /** Battery left on arrival that the dynamic return aims for ([fr.luba.poc.simulation.ReturnReserve]). */
    val returnReserve: Float = ReturnReserve.DEFAULT_PERCENT.toFloat(),
    /** U-turns between the passes: fast pivots or lawn friendly rolling U-turns ([TurnOptimizer]). */
    val turnStyle: TurnStyle = TurnStyle.FAST,
    /** Direction of the passes ([OrientationMode]); kept while a mode that does not use it is chosen. */
    val orientation: OrientationMode = OrientationMode.AUTOMATIC,
    /** Angle of [OrientationMode.MANUAL], planner convention (counter-clockwise from the map's x axis), 0..179. */
    val manualAngleDeg: Int = 0,
    /** Spiral mode: from the edge inwards or from the centre outwards ([SpiralDirection]); kept while another mode is chosen. */
    val spiralDirection: SpiralDirection = SpiralDirection.FROM_EDGE,
    /** Zamboni mode: blocks ordered in Zamboni ([ZamboniBlocks]); kept while another mode is chosen. */
    val zamboniBlocks: ZamboniBlocks = ZamboniBlocks.LARGE,
) {
    /** Pass heights, from the first to the last ([heightMm]), within the cutting heights of the robot. */
    fun passHeights(range: CutHeightRange = CutHeightRange.STANDARD): List<Int> =
        CutPasses.heights(heightMm.roundToInt(), firstPassHeightMm.roundToInt(), heightPasses, range)

    fun sanitized(): MowingTaskSettings {
        val default = MowingTaskSettings()
        fun Float.within(range: ClosedFloatingPointRange<Float>, fallback: Float) = if (isFinite()) coerceIn(range) else fallback
        val low = chargeLow.within(CHARGE_RANGE.start..MAX_RETURN_PERCENT, default.chargeLow).roundToInt().toFloat()
        val high = chargeHigh.within(CHARGE_RANGE, default.chargeHigh).roundToInt().toFloat()
        val chargeValid = high - low >= MIN_CHARGE_GAP
        val height = heightMm.within(HEIGHT_RANGE, default.heightMm).roundToInt()
        val passes = heightPasses.coerceIn(1, CutPasses.maxPasses(height, CutHeightRange.ANY))
        return copy(
            heightMm = height.toFloat(),
            heightPasses = passes,
            firstPassHeightMm = firstPassHeightMm.within(HEIGHT_RANGE, default.firstPassHeightMm).roundToInt()
                .coerceIn(CutPasses.firstRange(height, passes, CutHeightRange.ANY)).toFloat(),
            speedMps = (speedMps.within(SPEED_RANGE, default.speedMps) * 100).roundToInt() / 100f,
            mode = if (mode in MOWING_MODES) mode else default.mode,
            spacingM = (spacingM.within(SPACING_RANGE, default.spacingM) * 100).roundToInt() / 100f,
            borderPasses = borderPasses.coerceIn(0, MAX_PASSES),
            noGoPasses = noGoPasses.coerceIn(0, MAX_NO_GO_PASSES),
            chargeLow = if (chargeValid) low else default.chargeLow,
            chargeHigh = if (chargeValid) high else default.chargeHigh,
            returnReserve = ReturnReserve.sanitize(
                returnReserve.within(0f..100f, default.returnReserve).roundToInt(), (if (chargeValid) low else default.chargeLow).roundToInt()).toFloat(),
            manualAngleDeg = foldAngle(manualAngleDeg),
        )
    }

    companion object {
        /** Every model (H versions included): the screen then brings the heights back into the connected robot's range. */
        val HEIGHT_RANGE = CutHeightRange.ANY.floatRange()
        val SPEED_RANGE = 0.2f..0.6f
        val SPACING_RANGE = 0.05f..0.35f
        /** Recharge thresholds: same bounds as the slider (return ≤ 80 %, at least 5 points apart). */
        val CHARGE_RANGE = 10f..100f
        const val MAX_RETURN_PERCENT = 80f
        const val MIN_CHARGE_GAP = 5f
        /** 4 before Sweep: the sweep pattern wants 7-9 outer loops (the band its turns use). */
        const val MAX_PASSES = 10
        const val MAX_NO_GO_PASSES = 4
        /** Offered mowing modes; survey routes are not remembered as a mowing mode. */
        val MOWING_MODES = setOf(
            CoverageMode.LINES,
            CoverageMode.OPTIMIZED,
            CoverageMode.CHECKERBOARD,
            CoverageMode.ZAMBONI,
            CoverageMode.SPIRAL,
            CoverageMode.SWEEP,
        )
    }
}

/**
 * Storage of the last mowing settings ("mowing_task" preferences), and of the settings last used on each area
 * ("mowing_task_areas": one entry per set of zones mowed together, [areaKey]). The recharge thresholds and return
 * reserve concern the robot's battery, not the area: they stay shared ([readArea]).
 */
class MowingTaskStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("mowing_task", Context.MODE_PRIVATE)
    private val areas = context.applicationContext.getSharedPreferences("mowing_task_areas", Context.MODE_PRIVATE)

    /** Settings last used on the area [key], null when it was never mowed or prepared. */
    fun readArea(key: String): MowingTaskSettings? = areas.getString(key, null)?.let { json ->
        runCatching {
            val o = JSONObject(json)
            val d = read()
            fun <E : Enum<E>> enum(name: String, values: Array<E>, fallback: E) = values.firstOrNull { it.name == o.optString(name) } ?: fallback
            d.copy(
                heightMm = o.optDouble("height_mm", d.heightMm.toDouble()).toFloat(),
                speedMps = o.optDouble("speed_mps", d.speedMps.toDouble()).toFloat(),
                mode = enum("mode", CoverageMode.entries.toTypedArray(), d.mode),
                spacingM = o.optDouble("spacing_m", d.spacingM.toDouble()).toFloat(),
                borderPasses = o.optInt("border_passes", d.borderPasses),
                noGoPasses = o.optInt("no_go_passes", d.noGoPasses),
                bordersFirst = o.optBoolean("borders_first", d.bordersFirst),
                nearbyNoGo = o.optBoolean("nearby_no_go", d.nearbyNoGo),
                heightPasses = o.optInt("height_passes", d.heightPasses),
                firstPassHeightMm = o.optDouble("first_pass_height_mm", d.firstPassHeightMm.toDouble()).toFloat(),
                turnStyle = enum("turn_style", TurnStyle.entries.toTypedArray(), d.turnStyle),
                orientation = enum("orientation_mode", OrientationMode.entries.toTypedArray(), d.orientation),
                manualAngleDeg = o.optInt("manual_angle_deg", d.manualAngleDeg),
                spiralDirection = enum("spiral_direction", SpiralDirection.entries.toTypedArray(), d.spiralDirection),
                zamboniBlocks = enum("zamboni_blocks", ZamboniBlocks.entries.toTypedArray(), d.zamboniBlocks),
            ).sanitized()
        }.getOrNull()
    }

    fun writeArea(key: String, settings: MowingTaskSettings) {
        val s = settings.sanitized()
        val json = JSONObject()
            .put("height_mm", s.heightMm.toDouble()).put("speed_mps", s.speedMps.toDouble()).put("mode", s.mode.name)
            .put("spacing_m", s.spacingM.toDouble()).put("border_passes", s.borderPasses).put("no_go_passes", s.noGoPasses)
            .put("borders_first", s.bordersFirst).put("nearby_no_go", s.nearbyNoGo).put("height_passes", s.heightPasses)
            .put("first_pass_height_mm", s.firstPassHeightMm.toDouble()).put("turn_style", s.turnStyle.name)
            .put("orientation_mode", s.orientation.name).put("manual_angle_deg", s.manualAngleDeg)
            .put("spiral_direction", s.spiralDirection.name).put("zamboni_blocks", s.zamboniBlocks.name)
        areas.edit { putString(key, json.toString()) }
    }

    companion object {
        /** Key of the area made of the zones [zones] (order of selection ignored), null without a zone. */
        fun areaKey(zones: Collection<Long>): String? = zones.takeIf { it.isNotEmpty() }?.sorted()?.joinToString(",", prefix = "zones:")
    }

    fun read(): MowingTaskSettings {
        val d = MowingTaskSettings()
        return MowingTaskSettings(
            heightMm = prefs.getFloat("height_mm", d.heightMm),
            speedMps = prefs.getFloat("speed_mps", d.speedMps),
            mode = runCatching { CoverageMode.valueOf(prefs.getString("mode", d.mode.name) ?: d.mode.name) }.getOrDefault(d.mode),
            spacingM = prefs.getFloat("spacing_m", d.spacingM),
            borderPasses = prefs.getInt("border_passes", d.borderPasses),
            noGoPasses = prefs.getInt("no_go_passes", d.noGoPasses),
            bordersFirst = prefs.getBoolean("borders_first", d.bordersFirst),
            nearbyNoGo = prefs.getBoolean("nearby_no_go", d.nearbyNoGo),
            chargeLow = prefs.getFloat("charge_low", d.chargeLow),
            chargeHigh = prefs.getFloat("charge_high", d.chargeHigh),
            heightPasses = prefs.getInt("height_passes", d.heightPasses),
            firstPassHeightMm = prefs.getFloat("first_pass_height_mm", d.firstPassHeightMm),
            returnReserve = prefs.getFloat("return_reserve", d.returnReserve),
            turnStyle = runCatching { TurnStyle.valueOf(prefs.getString("turn_style", d.turnStyle.name) ?: d.turnStyle.name) }.getOrDefault(d.turnStyle),
            orientation = runCatching { OrientationMode.valueOf(prefs.getString("orientation_mode", d.orientation.name) ?: d.orientation.name) }.getOrDefault(d.orientation),
            manualAngleDeg = prefs.getInt("manual_angle_deg", d.manualAngleDeg),
            spiralDirection = runCatching {
                SpiralDirection.valueOf(prefs.getString("spiral_direction", d.spiralDirection.name) ?: d.spiralDirection.name)
            }.getOrDefault(d.spiralDirection),
            zamboniBlocks = runCatching { ZamboniBlocks.valueOf(prefs.getString("zamboni_blocks", d.zamboniBlocks.name) ?: d.zamboniBlocks.name) }.getOrDefault(d.zamboniBlocks),
        ).sanitized()
    }

    fun write(settings: MowingTaskSettings) {
        val s = settings.sanitized()
        prefs.edit {
            putFloat("height_mm", s.heightMm)
            putFloat("speed_mps", s.speedMps)
            putString("mode", s.mode.name)
            putFloat("spacing_m", s.spacingM)
            putInt("border_passes", s.borderPasses)
            putInt("no_go_passes", s.noGoPasses)
            putBoolean("borders_first", s.bordersFirst)
            putBoolean("nearby_no_go", s.nearbyNoGo)
            putFloat("charge_low", s.chargeLow)
            putFloat("charge_high", s.chargeHigh)
            putInt("height_passes", s.heightPasses)
            putFloat("first_pass_height_mm", s.firstPassHeightMm)
            putFloat("return_reserve", s.returnReserve)
            putString("turn_style", s.turnStyle.name)
            putString("orientation_mode", s.orientation.name)
            putInt("manual_angle_deg", s.manualAngleDeg)
            putString("spiral_direction", s.spiralDirection.name)
            putString("zamboni_blocks", s.zamboniBlocks.name)
        }
    }
}
