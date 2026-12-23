package fr.luba.poc.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.BluetoothSearching
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.luba.poc.auth.AccountMode
import fr.luba.poc.auth.CloudUi
import fr.luba.poc.ble.ConnectionState
import fr.luba.poc.ble.RobotUi
import fr.luba.poc.gateway.GatewayConfig
import fr.luba.poc.gateway.GatewayRole
import fr.luba.poc.gateway.GatewayService
import fr.luba.poc.gateway.rememberPilotGatewayHealth
import fr.luba.poc.gateway.rememberPilotGatewayReach
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.CoveragePlanner
import fr.luba.poc.map.MapThumbnail
import fr.luba.poc.map.RobotMap
import fr.luba.poc.map.ShapeKind
import fr.luba.poc.map.kind
import fr.luba.poc.map.mapFetchAllowed
import fr.luba.poc.map.mapReadAction
import fr.luba.poc.map.mapReadFailureShown
import fr.luba.poc.protocol.Telemetry
import fr.luba.poc.ui.components.LubaProgress
import fr.luba.poc.ui.components.NoteTone
import fr.luba.poc.ui.components.PrimaryPillButton
import fr.luba.poc.ui.components.StatusNote
import fr.luba.poc.ui.components.TextAction
import fr.luba.poc.ui.components.batteryThreshold
import fr.luba.poc.ui.components.drawChargingRings
import fr.luba.poc.ui.components.positionQuality
import fr.luba.poc.ui.components.rememberChargeStatus
import fr.luba.poc.ui.components.rememberTaskChargeThresholds
import fr.luba.poc.ui.theme.Dimens
import fr.luba.poc.ui.theme.EyebrowStyle
import fr.luba.poc.ui.theme.MammotionColors

/**
 * Width from which the robot and its controls sit side by side (Material medium window), on a page wider than tall:
 * Fold unfolded in landscape, tablet or phone in landscape. A page taller than wide (Fold unfolded in portrait, tablet
 * in portrait) keeps the single column, whose photo then has the height to show.
 */
private val WIDE_LAYOUT_MIN_WIDTH = 600.dp
private val COMPACT_MAX_WIDTH = 560.dp
private val WIDE_MAX_WIDTH = 1040.dp
private val WIDE_COLUMN_GAP = 24.dp

/** Robot photo: natural width / height ratio, and the smallest height that still shows the robot. */
private const val HERO_ASPECT = 1.55f
internal val HERO_MIN_HEIGHT = 120.dp

/** Header (44 dp buttons and their top margin) and robot identity (overline, name, status badge). */
private val HEADER_HEIGHT = 52.dp
private val IDENTITY_HEIGHT = 104.dp

/** Vitals card, map card with its buttons and the gaps around them. */
private val VITALS_AND_MAP_HEIGHT = 300.dp

/** Under the photo on a single column: what must stay in view without scrolling. */
internal val COMPACT_BELOW_HERO = HEADER_HEIGHT + IDENTITY_HEIGHT + VITALS_AND_MAP_HEIGHT

/**
 * Robot photo height: what the screen leaves once [below] (the content that must stay in view) fits, never under
 * [HERO_MIN_HEIGHT] nor above the photo's natural height on [columnWidth]. A tall phone keeps the full showcase, a
 * short screen (Fold cover screen, landscape) shrinks the photo rather than pushing the map and its buttons down.
 */
internal fun heroHeight(viewport: Dp, columnWidth: Dp, below: Dp): Dp {
    val natural = columnWidth / HERO_ASPECT
    return (viewport - below).coerceIn(HERO_MIN_HEIGHT, maxOf(HERO_MIN_HEIGHT, natural))
}

/**
 * "Robot" tab home: photo of the detected model on a halo, name and status; one compact card with the battery and the
 * positioning; then the map with quick mowing and manual control. The photo shrinks so that the map card stays in
 * view on a short screen, a tall screen keeps the controls at the bottom with the robot centred above them, and on a
 * wide screen the robot and its controls sit side by side. Tapping the robot opens
 * the map, as in the Mammotion app.
 */
@Composable
fun HomeScreen(
    state: RobotUi,
    cloudState: CloudUi,
    map: RobotMap,
    modifier: Modifier = Modifier,
    onOpenMap: () -> Unit = {},
    onStartMowing: () -> Unit = {},
    onFetch: () -> Unit = {},
    onAccount: () -> Unit = {},
    onOpenRobot: () -> Unit = {},
    onOpenManual: () -> Unit = {},
    onAlerts: () -> Unit = {},
    alertsBadge: Boolean = false,
    /** Mammotion account telemetry for this robot (null if the account follows another robot). */
    apiTelemetry: Telemetry? = cloudState.telemetry,
    /** "Before the first mowing" card, below the map (empty once done or hidden). */
    checklist: @Composable () -> Unit = {},
) {
    val colors = MammotionColors
    val t = state.telemetry
    val connected = state.connection != ConnectionState.Disconnected
    val working = state.robotRoute.running
    // Robot link: "via the gateway" on the pilot side, "over Bluetooth" on the gateway placed on the robot.
    val context = LocalContext.current
    val role = remember { GatewayConfig.read(context).role }
    val gateway by GatewayService.status.collectAsStateWithLifecycle()
    // Control via the gateway: its reachability is tracked separately, a robot that is off does not make it look cut off.
    val pilot = role == GatewayRole.CLIENT
    val link = linkStatus(state, role, gateway, rememberPilotGatewayReach(pilot))
    // Charge and battery: Mammotion account (API), or active BLE if more recent.
    val charge = rememberChargeStatus(apiTelemetry, t.takeIf { state.ready })
    val battery = charge?.percent ?: t.battery ?: apiTelemetry?.battery ?: state.lastKnown?.battery
    // Gateway health: shown on the home screen only when there is a problem (details in Service → Wi-Fi gateway).
    val gatewayWarnings = rememberPilotGatewayHealth(pilot)?.warnings().orEmpty()
    // Threshold shown with the battery: return to base when not charging, mowing resume when charging.
    val (taskLow, taskHigh) = rememberTaskChargeThresholds()
    val threshold = batteryThreshold(charge != null, state.robotRoute, taskLow, taskHigh)
    // Displayed model (photo and label): Bluetooth or account name, account product key if it is the same robot.
    val robotName = state.selected?.name?.takeIf { it.isNotBlank() } ?: link.robotName?.takeIf { it.isNotBlank() }
        ?: state.lastKnown?.robotName?.takeIf { it.isNotBlank() } ?: cloudState.selected?.name
    // Local mode: no account entry ([fr.luba.poc.auth.AccountMode]).
    val localOnly = AccountMode.observe()
    val model = RobotModel.detect(robotName, cloudState.selected?.takeIf { robotName == null || it.name.equals(robotName, ignoreCase = true) }?.productKey)
    val status = robotStatus(state, link, gateway.robot.pilot, connected, charge?.label)

    val showcase: @Composable (Dp) -> Unit = { hero ->
        RobotHero(model, onOpenMap, hero, charging = charge != null && !charge.full)
        RobotIdentity(model, robotName ?: model.label, status, pulsing = charge != null && !charge.full && !working, onOpenRobot)
    }
    val controls: @Composable () -> Unit = {
        RobotVitalsCard(battery, charge, threshold, positionQuality(t.rtkStatus))
        // Gateway attention point: one line, only when needed.
        if (gatewayWarnings.isNotEmpty()) GatewayWarningRow(gatewayWarnings, onOpenRobot)
        MapQuickCard(state, map, working, localOnly, onOpenMap, onOpenManual,
            primary = { modifier -> MapPrimaryAction(state, map, working, onStartMowing, onFetch, onOpenRobot, modifier) }) {
            MapReadActions(state, cloudState, map, localOnly, onAccount)
        }
        checklist()
    }

    BoxWithConstraints(modifier.fillMaxSize().background(colors.Background), contentAlignment = Alignment.TopCenter) {
      CompositionLocalProvider(LocalContentColor provides colors.TextPrimary) {
        // Showcase background: gradient at the top of the page, under the status bar.
        Box(Modifier.fillMaxWidth().height(520.dp).background(Brush.verticalGradient(listOf(colors.HomeTop, colors.Background))))
        val viewport = maxHeight - WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val wide = maxWidth >= WIDE_LAYOUT_MIN_WIDTH && maxWidth > viewport
        val content = minOf(maxWidth, if (wide) WIDE_MAX_WIDTH else COMPACT_MAX_WIDTH) - Dimens.Lg * 2
        Column(
            Modifier.fillMaxHeight().widthIn(max = if (wide) WIDE_MAX_WIDTH else COMPACT_MAX_WIDTH).fillMaxWidth()
                .verticalScroll(rememberScrollState()).statusBarsPadding().padding(horizontal = Dimens.Lg),
        ) {
            HomeHeader(state, link, cloudState.connected, connected, alertsBadge, gatewayWarnings.isNotEmpty(), onAlerts, onOpenRobot)
            if (wide) {
                val column = (content - WIDE_COLUMN_GAP) / 2
                // Centred in the page below the header: no empty half under a robot and controls stuck to the top.
                Row(Modifier.fillMaxWidth().heightIn(min = viewport - HEADER_HEIGHT - Dimens.Lg),
                    horizontalArrangement = Arrangement.spacedBy(WIDE_COLUMN_GAP), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { showcase(heroHeight(viewport, column, HEADER_HEIGHT + IDENTITY_HEIGHT)) }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Dimens.Md)) { controls() }
                }
            } else {
                // A tall phone has room to spare: the controls sit at the bottom, within thumb reach, and the robot is
                // centred in the space left above them instead of leaving an empty band under the map card.
                Column(Modifier.fillMaxWidth().heightIn(min = viewport - HEADER_HEIGHT - Dimens.Lg),
                    verticalArrangement = Arrangement.SpaceBetween) {
                    Spacer(Modifier)
                    Column { showcase(heroHeight(viewport, content, COMPACT_BELOW_HERO)) }
                    Column(verticalArrangement = Arrangement.spacedBy(Dimens.Md)) { controls() }
                }
            }
            Spacer(Modifier.height(Dimens.Lg))
        }
      }
    }
}

/** Status badge text and colour: running activity first, then charge, link and offline. */
@Composable
private fun robotStatus(state: RobotUi, link: LinkStatus, piloted: Boolean, connected: Boolean, chargeLabel: String?): Pair<String, Color> {
    val colors = MammotionColors
    return when {
        state.robotRoute.running -> state.robotRoute.status to colors.Green
        chargeLabel != null -> chargeLabel to colors.Green
        state.ready -> tr("Ready", "Prêt") to colors.Green
        // Gateway phone: the link is shown in the header, the badge gives the control state.
        link.connected -> (
            if (piloted) tr("Controlled from the other phone", "Piloté depuis l'autre téléphone")
            else tr("Waiting for the pilot", "En attente du pilote")
            ) to colors.Green
        connected || link.connecting -> tr("Connecting…", "Connexion en cours…") to colors.Warning
        link.gatewayReachable == false -> link.short to colors.Warning
        link.gatewayReachable == true -> link.short to colors.TextSecondary
        else -> tr("Offline", "Hors ligne") to colors.TextSecondary
    }
}

/** Robot identity under the photo: brand and model overline, name (opens the robot settings), status badge. */
@Composable
private fun RobotIdentity(model: RobotModel, name: String, status: Pair<String, Color>, pulsing: Boolean, onOpenRobot: () -> Unit) {
    val colors = MammotionColors
    Column(Modifier.fillMaxWidth().heightIn(min = IDENTITY_HEIGHT).padding(top = Dimens.Xs, bottom = Dimens.Md),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(if (!model.named || name.equals(model.label, ignoreCase = true)) "Mammotion" else "Mammotion · ${model.label}",
            style = EyebrowStyle, color = colors.TextTertiary)
        Row(Modifier.clip(MaterialTheme.shapes.small).clickable(role = Role.Button, onClickLabel = tr("Robot settings", "Réglages du robot"), onClick = onOpenRobot)
            .padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false))
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = colors.TextTertiary)
        }
        StatusChip(status.first, status.second, pulsing)
    }
}

/**
 * Main action of the map card. With a map, or during a mowing: start or follow the mowing. Without a map, the step that
 * leads to one instead of a mowing that cannot start: read the robot map over Bluetooth or the gateway when the robot
 * is linked, otherwise connect the robot.
 */
@Composable
private fun MapPrimaryAction(state: RobotUi, map: RobotMap, working: Boolean, onStartMowing: () -> Unit, onFetch: () -> Unit,
                             onConnect: () -> Unit, modifier: Modifier) {
    when {
        map.complete || working -> PrimaryPillButton(if (working) tr("Follow mowing", "Suivre la tonte") else tr("Start mowing", "Démarrer une tonte"),
            onStartMowing, modifier, icon = Icons.Rounded.PlayArrow)
        state.ready -> PrimaryPillButton(mapReadAction(state.mapLoading, mapReadFailureShown(state) != null, state.viaGateway), onFetch, modifier,
            enabled = mapFetchAllowed(state, false), icon = Icons.Rounded.Download)
        else -> PrimaryPillButton(tr("Connect the robot", "Connecter le robot"), onConnect, modifier, icon = Icons.Rounded.Bluetooth)
    }
}

/**
 * Under the map card's buttons while this phone has no map: the reason of a failed robot map reading (DumbyLuba#3),
 * and the reading through the Mammotion account.
 */
@Composable
private fun ColumnScope.MapReadActions(state: RobotUi, cloudState: CloudUi, map: RobotMap, localOnly: Boolean, onAccount: () -> Unit) {
    if (map.complete) return
    if (state.ready) mapReadFailureShown(state)?.let { StatusNote(it, tone = NoteTone.WARNING) }
    if (!localOnly && !cloudState.connected && cloudState.map.shapes.isEmpty()) {
        TextAction(tr("Read the map via the Mammotion account", "Lire la carte via le compte Mammotion"), onAccount, Modifier.fillMaxWidth())
    }
}

/**
 * "My map" card: thumbnail, zones and area or mowing progress, the [primary] action (mowing, or the way to a map) and
 * manual control, then [readActions] (map reading while this phone has none).
 */
@Composable
private fun MapQuickCard(
    state: RobotUi,
    map: RobotMap,
    working: Boolean,
    localOnly: Boolean,
    onOpenMap: () -> Unit,
    onOpenManual: () -> Unit,
    primary: @Composable (Modifier) -> Unit,
    readActions: @Composable ColumnScope.() -> Unit,
) {
    val colors = MammotionColors
    val zones = remember(map) { map.shapes.filter { it.kind == ShapeKind.ZONE } }
    val area = remember(map, zones) { if (map.complete) CoveragePlanner.selectedArea(map, zones.map { it.id }.toSet()) else 0.0 }
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = colors.Surface,
        border = BorderStroke(1.dp, colors.Hairline)) {
        Column(Modifier.padding(Dimens.Lg), verticalArrangement = Arrangement.spacedBy(Dimens.Md)) {
            Row(Modifier.clip(MaterialTheme.shapes.medium).clickable(role = Role.Button, onClickLabel = tr("Open the map", "Ouvrir la carte"), onClick = onOpenMap),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.Md)) {
                Surface(Modifier.size(68.dp), shape = MaterialTheme.shapes.medium, color = colors.MapBackground) {
                    if (map.complete) MapThumbnail(map, Modifier.fillMaxSize().padding(8.dp), empty = colors.MapBackground)
                    // No map yet: an outline of one rather than an empty grey tile.
                    else Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Map, contentDescription = null, tint = colors.TextTertiary, modifier = Modifier.size(28.dp))
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(tr("My map", "Ma carte"), style = EyebrowStyle, color = colors.TextTertiary)
                    Text(if (map.complete) Format.plural(zones.size, "zone", "zones") else tr("No map", "Aucune carte"),
                        style = MaterialTheme.typography.titleLarge)
                    Text(when {
                        working && state.robotRoute.count > 0 -> {
                            val pct = state.robotRoute.index * 100 / state.robotRoute.count
                            tr("$pct % mowed", "$pct % tondu")
                        }
                        map.complete -> "${Format.num(area, 0)} m²"
                        localOnly -> tr("Read the map from the robot", "Lisez la carte du robot")
                        else -> tr("Read the map from the robot or the account", "Lisez la carte du robot ou du compte")
                    },
                        style = MaterialTheme.typography.bodySmall, color = colors.TextSecondary)
                }
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = colors.TextTertiary)
            }
            if (working && state.robotRoute.count > 0)
                LubaProgress(state.robotRoute.index.toFloat() / state.robotRoute.count, Modifier.fillMaxWidth().clip(CircleShape))
            // Quick mowing (zones are chosen directly on the map), or the way to a map.
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.Sm), verticalAlignment = Alignment.CenterVertically) {
                primary(Modifier.weight(1f).heightIn(min = 56.dp))
                // Manual control: enabled only with the robot connected (gateway or direct Bluetooth).
                FilledTonalIconButton(onClick = onOpenManual, enabled = state.ready, modifier = Modifier.size(56.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = colors.SurfaceMuted, contentColor = colors.TextPrimary,
                        disabledContainerColor = colors.SurfaceMuted, disabledContentColor = colors.TextTertiary)) {
                    Icon(Icons.Rounded.Gamepad, contentDescription = tr("Manual control", "Pilotage manuel"), modifier = Modifier.size(24.dp))
                }
            }
            readActions()
        }
    }
}

/** Gateway attention point on the home screen: the first warning in one line, the others counted. */
@Composable
private fun GatewayWarningRow(gatewayWarnings: List<String>, onOpenRobot: () -> Unit) {
    val colors = MammotionColors
    Surface(onClick = onOpenRobot, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
        color = colors.WarningSoft) {
        Row(Modifier.padding(horizontal = Dimens.Md, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.Sm)) {
            Icon(Icons.Rounded.Router, contentDescription = null, tint = colors.Warning, modifier = Modifier.size(18.dp))
            Text(gatewayWarnings.first().replaceFirstChar { it.uppercase() } + if (gatewayWarnings.size > 1) " (+${gatewayWarnings.size - 1})" else "",
                style = MaterialTheme.typography.bodySmall, color = colors.TextPrimary, maxLines = 2, modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = colors.TextTertiary)
        }
    }
}

/** Header: notifications, link status in the centre, robot settings. */
@Composable
private fun HomeHeader(state: RobotUi, link: LinkStatus, cloud: Boolean, connected: Boolean, alertsBadge: Boolean,
                       gatewayWarning: Boolean, onAlerts: () -> Unit, onOpenRobot: () -> Unit) {
    val colors = MammotionColors
    Row(Modifier.fillMaxWidth().padding(top = Dimens.Sm), verticalAlignment = Alignment.CenterVertically) {
        HeaderButton(onAlerts) {
            BadgedBox(badge = { if (alertsBadge) Badge(containerColor = colors.Danger) }) {
                Icon(Icons.Rounded.Notifications, contentDescription = "Notifications", modifier = Modifier.size(22.dp))
            }
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            val (icon, label, tint) = when {
                link.connected -> Triple(if (state.viaGateway) Icons.Rounded.Router else Icons.Rounded.Bluetooth, link.short, colors.Value)
                link.connecting || connected -> Triple(Icons.AutoMirrored.Rounded.BluetoothSearching, tr("Connecting…", "Connexion…"), colors.Warning)
                // Pilot: gateway reached but robot silent, or gateway unreachable — never confused.
                link.gatewayReachable != null -> Triple(
                    Icons.Rounded.Router,
                    if (link.gatewayReachable) tr("Gateway OK · robot unreachable", "Passerelle OK · robot injoignable") else link.short,
                    if (link.gatewayReachable) colors.Value else colors.Warning)
                cloud -> Triple(Icons.Rounded.Cloud, tr("Mammotion account", "Compte Mammotion"), colors.Value)
                else -> Triple(Icons.Rounded.CloudOff, tr("Offline", "Hors ligne"), colors.TextTertiary)
            }
            Surface(onClick = onOpenRobot, shape = CircleShape, color = colors.Surface.copy(alpha = 0.7f),
                border = BorderStroke(1.dp, colors.Hairline)) {
                Row(Modifier.heightIn(min = 36.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BadgedBox(badge = { if (gatewayWarning) Badge(containerColor = colors.Warning) }) {
                        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
                    }
                    Text(label, style = MaterialTheme.typography.labelMedium, color = colors.TextPrimary, maxLines = 1)
                }
            }
        }
        HeaderButton(onOpenRobot) { Icon(Icons.Rounded.Settings, contentDescription = tr("Robot settings", "Réglages du robot"), modifier = Modifier.size(22.dp)) }
    }
}

@Composable
private fun HeaderButton(onClick: () -> Unit, content: @Composable () -> Unit) {
    val colors = MammotionColors
    Surface(onClick = onClick, shape = CircleShape, color = colors.Surface.copy(alpha = 0.7f), contentColor = colors.TextPrimary,
        border = BorderStroke(1.dp, colors.Hairline), modifier = Modifier.size(44.dp)) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}

/**
 * Robot photo on a radial halo, with an elliptical shadow on the ground, [height] tall (see [heroHeight]). The robot
 * slides and fades in on opening (disabled if system animations are).
 */
@Composable
private fun RobotHero(model: RobotModel, onOpenMap: () -> Unit, height: Dp, charging: Boolean = false) {
    val colors = MammotionColors
    val reveal = remember { Animatable(0f) }
    // Energy rings on the ground, around the robot, while it is charging.
    val rings = if (charging) rememberInfiniteTransition(label = "rings").animateFloat(0f, 1f,
        infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "phase") else null
    val ringTint = colors.Green
    LaunchedEffect(Unit) { reveal.animateTo(1f, tween(700, easing = FastOutSlowInEasing)) }
    val lift = with(LocalDensity.current) { 18.dp.toPx() }
    Box(
        Modifier.fillMaxWidth().height(height)
            .drawBehind {
                // Halo and shadow follow the drawn photo, narrower than the box when the height limits it.
                val photo = minOf(size.width, size.height * HERO_ASPECT)
                val centre = Offset(size.width / 2, size.height * 0.48f)
                drawCircle(Brush.radialGradient(listOf(colors.HeroGlow, colors.HeroGlow.copy(alpha = 0f)),
                    center = centre, radius = photo * 0.55f), radius = photo * 0.55f, center = centre)
                // Drop shadow on the ground, softer at the edges.
                val w = photo * 0.9f
                val h = size.height * 0.26f
                val c = Offset(size.width / 2, size.height * 0.8f)
                scale(scaleX = 1f, scaleY = h / w, pivot = c) {
                    drawCircle(Brush.radialGradient(0f to colors.HeroShadow, 0.45f to colors.HeroShadow.copy(alpha = colors.HeroShadow.alpha * 0.45f),
                        1f to Color.Transparent, center = c, radius = w / 2), radius = w / 2, center = c)
                    rings?.let { drawChargingRings(c, w / 2, it.value, ringTint) }
                }
            }
            .clip(MaterialTheme.shapes.extraLarge)
            .clickable(role = Role.Button, onClickLabel = tr("Open the map", "Ouvrir la carte"), onClick = onOpenMap),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painterResource(model.imageRes()),
            contentDescription = tr("${model.label} · open the map", "${model.label} · ouvrir la carte"),
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(0.94f)
                .graphicsLayer { alpha = reveal.value; translationY = (1f - reveal.value) * lift },
        )
    }
}

/** Status badge: coloured dot and label, discreet tinted background. */
@Composable
private fun StatusChip(label: String, tint: Color, pulsing: Boolean = false) {
    Surface(shape = CircleShape, color = tint.copy(alpha = 0.12f)) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (pulsing) {
                val beat by rememberInfiniteTransition(label = "badge").animateFloat(0.35f, 1f,
                    infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "beat")
                Box(Modifier.size(8.dp).graphicsLayer { alpha = beat; scaleX = 0.8f + 0.3f * beat; scaleY = scaleX }.background(tint, CircleShape))
            } else Box(Modifier.size(8.dp).background(tint, CircleShape))
            Text(label, style = MaterialTheme.typography.labelLarge, color = tint, maxLines = 2, textAlign = TextAlign.Center)
        }
    }
}
