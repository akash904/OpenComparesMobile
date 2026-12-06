package com.opencompares.android.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.opencompares.android.shopping.SiteActivity
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * A small window over the chat that shows one site at work, live, while a run goes on: the site
 * the run is busy in now, moving on to the next one as each finishes, unless the shopper picked
 * one with the arrows. It can be dragged anywhere on the chat; a tap on the picture opens Watch,
 * with the real sites; the cross hides it until the next run.
 *
 * Drawn in the box the chat fills, so it floats over the chat and never over the app bar.
 */
@Composable
internal fun MiniPlayer(
    sites: List<BoardSite>,
    snapshot: (key: String, widthPx: Int) -> Bitmap?,
    onWatch: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** Where the shopper left it; kept by the screen, so it comes back there in the next run. */
    place: MiniPlace = remember { MiniPlace() }
) {
    if (sites.isEmpty()) return
    val following = followSite(sites, place.followed)
    SideEffect { place.followed = following.key }
    val shown = sites.firstOrNull { it.key == place.picked } ?: following
    val index = sites.indexOf(shown)

    var shot by remember { mutableStateOf<ImageBitmap?>(null) }
    var shotOf by remember { mutableStateOf<String?>(null) }
    val density = LocalDensity.current
    val widthPx = with(density) { (MINI_WIDTH * PICTURE_SHARPNESS).roundToPx() }
    val key by rememberUpdatedState(shown.key)
    LaunchedEffect(Unit) {
        while (true) {
            val now = key
            snapshot(now, widthPx)?.let {
                shot = it.asImageBitmap()
                shotOf = now
            }
            delay(MINI_REFRESH_MS)
        }
    }

    // The picture is this phone's own screen in small, so a site looks as it does opened on it.
    val config = LocalConfiguration.current
    val phoneShape = (config.screenWidthDp.toFloat() / config.screenHeightDp.coerceAtLeast(1)).coerceIn(MIN_SHAPE, MAX_SHAPE)
    BoxWithConstraints(modifier.fillMaxSize()) {
        // Never taller than most of the chat, on a short screen or with the keyboard open.
        val width = MINI_WIDTH.coerceAtMost((maxHeight * MAX_HEIGHT_SHARE - CAPTION_HEIGHT) * phoneShape).coerceAtLeast(MIN_WIDTH)
        val windowHeight = width / phoneShape + CAPTION_HEIGHT
        val maxX = with(density) { (maxWidth - width - EDGE * 2).toPx() }.coerceAtLeast(0f)
        val maxY = with(density) { (maxHeight - windowHeight - EDGE * 2).toPx() }.coerceAtLeast(0f)
        // At first in the top corner, over older messages: the newest ones, the run's progress
        // and the message box are at the bottom. Once dragged, measured from the bottom, so it
        // stays put over the message box when the keyboard opens.
        val defaultLift = maxY
        val lift = (place.lift ?: defaultLift).coerceIn(0f, maxY)
        var dragX by remember { mutableStateOf<Float?>(null) }
        val x = dragX ?: if (place.onRight) maxX else 0f
        val y = maxY - lift
        Surface(
            shape = RoundedCornerShape(14.dp),
            tonalElevation = 3.dp,
            shadowElevation = 10.dp,
            modifier = Modifier
                .padding(EDGE)
                .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                .width(width)
                .border(
                    width = if (shown.activity.state == SiteActivity.State.Working) 2.dp else 1.dp,
                    color = stateColor(shown.activity.state),
                    shape = RoundedCornerShape(14.dp)
                )
                .pointerInput(maxX, maxY) {
                    // Let go, it goes to the nearer side, so it never sits in the middle of the messages.
                    val settle = {
                        place.onRight = (dragX ?: maxX) > maxX / 2
                        dragX = null
                    }
                    detectDragGestures(
                        onDragStart = { dragX = if (place.onRight) maxX else 0f },
                        onDragEnd = settle,
                        onDragCancel = settle
                    ) { change, drag ->
                        change.consume()
                        dragX = ((dragX ?: 0f) + drag.x).coerceIn(0f, maxX)
                        place.lift = ((place.lift ?: defaultLift) - drag.y).coerceIn(0f, maxY)
                    }
                }
        ) {
            Column {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(phoneShape)
                        .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable(onClickLabel = "Watch the sites", onClick = onWatch),
                    contentAlignment = Alignment.Center
                ) {
                    val picture = shot?.takeIf { shotOf == shown.key }
                    if (picture != null) {
                        // Full width, from the top of the page: a pane taller than the phone loses
                        // only its bottom, never its sides.
                        Image(picture, contentDescription = "${shown.name} now", contentScale = ContentScale.FillWidth, alignment = Alignment.TopCenter, modifier = Modifier.matchParentSize())
                    } else {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                    // Corner buttons, on a dark disc so they show on any page.
                    Row(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                        CornerButton(Icons.Filled.OpenInFull, "Watch the sites", onWatch)
                        Spacer(Modifier.width(4.dp))
                        CornerButton(Icons.Filled.Close, "Hide the mini player", onClose)
                    }
                    if (sites.size > 1) {
                        Text(
                            "${index + 1}/${sites.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(4.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.Black.copy(alpha = 0.55f))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    StepArrow(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous site", enabled = sites.size > 1) {
                        place.picked = sites[(index - 1 + sites.size) % sites.size].key
                    }
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StateIcon(shown.activity.state)
                            Spacer(Modifier.width(3.dp))
                            Text(shown.name, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(
                            miniStep(shown.activity),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (shown.activity.state == SiteActivity.State.NeedsYou) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    StepArrow(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next site", enabled = sites.size > 1) {
                        place.picked = sites[(index + 1) % sites.size].key
                    }
                }
            }
        }
    }
}

/**
 * Where the mini player sits, on which side and how far up from the bottom of the chat, and
 * which site it shows; kept while it is away, as when Watch is open.
 */
@Stable
internal class MiniPlace {
    /** The site the shopper picked with the arrows, for this run; null follows the run. */
    var picked by mutableStateOf<String?>(null)

    /** The site last shown while following the run. */
    var followed by mutableStateOf<String?>(null)

    var onRight by mutableStateOf(true)

    /** Pixels from the bottom of its room to the window; null for the top of the chat. */
    var lift by mutableStateOf<Float?>(null)
}

/**
 * The site to show while following the run: the one shown before while it still works, else
 * the first that needs the shopper, else the first still working, else the one before.
 */
internal fun followSite(sites: List<BoardSite>, before: String?): BoardSite {
    val previous = sites.firstOrNull { it.key == before }
    if (previous != null && previous.activity.state == SiteActivity.State.Working) return previous
    return sites.firstOrNull { it.activity.state == SiteActivity.State.NeedsYou }
        ?: sites.firstOrNull { it.activity.state == SiteActivity.State.Working }
        ?: previous
        ?: sites.first()
}

@Composable
private fun stateColor(state: SiteActivity.State) = when (state) {
    SiteActivity.State.Working -> MaterialTheme.colorScheme.primary
    SiteActivity.State.Done -> MaterialTheme.colorScheme.outlineVariant
    SiteActivity.State.NeedsYou -> MaterialTheme.colorScheme.error
}

@Composable
private fun CornerButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(15.dp))
    }
}

@Composable
private fun StepArrow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(width = 20.dp, height = 36.dp)
            .clickable(enabled = enabled, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (enabled) Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
}

/** A site's step in the few words the window has room for. */
private fun miniStep(activity: SiteActivity): String =
    MINI_FOUND.matchEntire(activity.text)?.let { "${it.groupValues[1]} found" } ?: activity.text

private val MINI_FOUND = Regex("""Found (\d+) products?""")

/** The window's width, and the least it shrinks to on a short screen; its height follows the phone's shape. */
private val MINI_WIDTH = 128.dp
private val MIN_WIDTH = 96.dp

/** The most of the chat's height the window takes. */
private const val MAX_HEIGHT_SHARE = 0.6f

/** The phone's width over height, held to the shapes of phones, held upright or folded open. */
private const val MIN_SHAPE = 0.4f
private const val MAX_SHAPE = 0.75f

/** The caption under the picture: the site's name and step, between the arrows. */
private val CAPTION_HEIGHT = 46.dp

/** The gap to the chat's edges. */
private val EDGE = 8.dp

/** The picture is taken this many times the window's width, so it stays sharp. */
private const val PICTURE_SHARPNESS = 2f

/** How often the shown site's picture is taken: one site, so more often than the tiles. */
private const val MINI_REFRESH_MS = 500L
