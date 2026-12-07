package com.opencompares.android.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Warning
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
 * one with the arrows. A site that needs the shopper is shown first.
 *
 * A tap anywhere on it opens Watch, with the real sites; the arrows on the picture's sides go
 * through the sites; it can be dragged anywhere on the chat. The shrink button folds it into a
 * bubble, which a tap opens again; it stays a bubble, in later runs too, until it is opened.
 *
 * Drawn in the box the chat fills, so it floats over the chat and never over the app bar.
 */
@Composable
internal fun MiniPlayer(
    sites: List<BoardSite>,
    snapshot: (key: String, widthPx: Int) -> Bitmap?,
    onWatch: () -> Unit,
    modifier: Modifier = Modifier,
    /** Where the shopper left it; kept by the screen, so it comes back there in the next run. */
    place: MiniPlace = remember { MiniPlace() }
) {
    if (sites.isEmpty()) return
    val following = followSite(sites, place.followed)
    SideEffect { place.followed = following.key }
    // A site that starts needing the shopper is shown, even over one they picked.
    val needing = sites.firstOrNull { it.activity.state == SiteActivity.State.NeedsYou }?.key
    LaunchedEffect(needing) { if (needing != null) place.picked = null }
    val shown = sites.firstOrNull { it.key == place.picked } ?: following

    val density = LocalDensity.current
    // The picture is this phone's own screen in small, so a site looks as it does opened on it.
    val config = LocalConfiguration.current
    val phoneShape = (config.screenWidthDp.toFloat() / config.screenHeightDp.coerceAtLeast(1)).coerceIn(MIN_SHAPE, MAX_SHAPE)
    BoxWithConstraints(modifier.fillMaxSize()) {
        // Never taller than most of the chat, on a short screen or with the keyboard open.
        val width = MINI_WIDTH.coerceAtMost((maxHeight * MAX_HEIGHT_SHARE - CAPTION_HEIGHT) * phoneShape).coerceAtLeast(MIN_WIDTH)
        val outerWidth = if (place.folded) BUBBLE else width
        val outerHeight = if (place.folded) BUBBLE else width / phoneShape + CAPTION_HEIGHT
        val maxX = with(density) { (maxWidth - outerWidth - EDGE * 2).toPx() }.coerceAtLeast(0f)
        val maxY = with(density) { (maxHeight - outerHeight - EDGE * 2).toPx() }.coerceAtLeast(0f)
        // At first in the top corner, over older messages: the newest ones, the run's progress
        // and the message box are at the bottom. Once dragged, measured from the bottom, so it
        // stays put over the message box when the keyboard opens.
        val defaultLift = maxY
        val lift = (place.lift ?: defaultLift).coerceIn(0f, maxY)
        var dragX by remember { mutableStateOf<Float?>(null) }
        val x = dragX ?: if (place.onRight) maxX else 0f
        val y = maxY - lift
        val moving = Modifier
            .padding(EDGE)
            .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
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
        if (place.folded) {
            MiniBubble(sites, onOpen = { place.folded = false }, modifier = moving)
        } else {
            MiniWindow(
                sites = sites,
                shown = shown,
                snapshot = snapshot,
                phoneShape = phoneShape,
                onWatch = onWatch,
                onFold = { place.folded = true },
                onPick = { place.picked = it },
                modifier = moving.width(width)
            )
        }
    }
}

@Composable
private fun MiniWindow(
    sites: List<BoardSite>,
    shown: BoardSite,
    snapshot: (key: String, widthPx: Int) -> Bitmap?,
    phoneShape: Float,
    onWatch: () -> Unit,
    onFold: () -> Unit,
    onPick: (String) -> Unit,
    modifier: Modifier
) {
    val index = sites.indexOf(shown)
    var shot by remember { mutableStateOf<ImageBitmap?>(null) }
    var shotOf by remember { mutableStateOf<String?>(null) }
    val widthPx = with(LocalDensity.current) { (MINI_WIDTH * PICTURE_SHARPNESS).roundToPx() }
    val key by rememberUpdatedState(shown.key)
    // Only while the window is open: a bubble takes no pictures.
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

    Surface(
        shape = RoundedCornerShape(14.dp),
        tonalElevation = 3.dp,
        shadowElevation = 10.dp,
        modifier = modifier.border(
            width = if (shown.activity.state == SiteActivity.State.Working) 2.dp else 1.dp,
            color = stateColor(shown.activity.state),
            shape = RoundedCornerShape(14.dp)
        )
    ) {
        // A tap anywhere but on a button opens Watch.
        Column(Modifier.clickable(onClickLabel = "Watch the sites", onClick = onWatch)) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(phoneShape)
                    .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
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
                // Buttons on a dark disc so they show on any page, each with room for a thumb.
                PictureButton(Icons.Filled.OpenInFull, "Watch the sites", onWatch, Modifier.align(Alignment.TopStart))
                PictureButton(Icons.Filled.CloseFullscreen, "Shrink the mini player", onFold, Modifier.align(Alignment.TopEnd))
                if (sites.size > 1) {
                    PictureButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous site", { onPick(sites[(index - 1 + sites.size) % sites.size].key) }, Modifier.align(Alignment.CenterStart), tall = true)
                    PictureButton(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next site", { onPick(sites[(index + 1) % sites.size].key) }, Modifier.align(Alignment.CenterEnd), tall = true)
                    Text(
                        "${index + 1}/${sites.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(4.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black.copy(alpha = 0.55f))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StateIcon(shown.activity.state)
                    Spacer(Modifier.width(4.dp))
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
        }
    }
}

/**
 * The mini player folded: a round button that spins while the sites work and turns red with a
 * warning when one needs the shopper. A tap opens the window again.
 */
@Composable
private fun MiniBubble(sites: List<BoardSite>, onOpen: () -> Unit, modifier: Modifier) {
    val needsYou = sites.any { it.activity.state == SiteActivity.State.NeedsYou }
    val working = sites.any { it.activity.state == SiteActivity.State.Working }
    val color = if (needsYou) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    // Drawn small, in a bigger touch area so it is still easy to tap.
    Box(
        modifier
            .size(BUBBLE)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClickLabel = "Show the mini player",
                onClick = onOpen
            ),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = CircleShape,
            tonalElevation = 3.dp,
            shadowElevation = 6.dp,
            modifier = Modifier
                .size(BUBBLE_DRAWN)
                .border(1.5.dp, color, CircleShape)
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (working && !needsYou) {
                    CircularProgressIndicator(Modifier.fillMaxSize().padding(2.dp), strokeWidth = 1.5.dp)
                }
                Icon(
                    if (needsYou) Icons.Filled.Warning else Icons.Filled.PictureInPictureAlt,
                    contentDescription = if (needsYou) "A site needs you. Show the mini player" else "Show the mini player",
                    tint = color,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}

/**
 * Where the mini player sits, on which side and how far up from the bottom of the chat, which
 * site it shows and whether it is folded; kept while it is away, as when Watch is open.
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

    /** Shrunk to a bubble by the shopper; it stays so, in later runs too, until they open it. */
    var folded by mutableStateOf(false)
}

/**
 * The site to show while following the run: one that needs the shopper (the one shown before,
 * if it does), else the one shown before while it still works, else the first still working,
 * else the one before.
 */
internal fun followSite(sites: List<BoardSite>, before: String?): BoardSite {
    val previous = sites.firstOrNull { it.key == before }
    return previous?.takeIf { it.activity.state == SiteActivity.State.NeedsYou }
        ?: sites.firstOrNull { it.activity.state == SiteActivity.State.NeedsYou }
        ?: previous?.takeIf { it.activity.state == SiteActivity.State.Working }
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

/**
 * A button over the picture: a small dark disc in a bigger touch area, so it is easy to hit
 * without hiding much of the page. A [tall] one, for the arrows on the sides, is taller still.
 */
@Composable
private fun PictureButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier,
    tall: Boolean = false
) {
    Box(
        modifier
            .size(width = TOUCH, height = if (tall) TOUCH_TALL else TOUCH)
            .clickable(onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .size(DISC)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.55f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(if (tall) 22.dp else 16.dp))
        }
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

/** The caption under the picture: the site's name and step. */
private val CAPTION_HEIGHT = 46.dp

/** A button's touch area over the picture, the arrows' taller one, and the disc drawn in it. */
private val TOUCH = 40.dp
private val TOUCH_TALL = 64.dp
private val DISC = 28.dp

/** The folded mini player: its touch area, and the bubble drawn in it. */
private val BUBBLE = 44.dp
private val BUBBLE_DRAWN = 32.dp

/** The gap to the chat's edges. */
private val EDGE = 8.dp

/** The picture is taken this many times the window's width, so it stays sharp. */
private const val PICTURE_SHARPNESS = 2f

/** How often the shown site's picture is taken: one site, so more often than the tiles. */
private const val MINI_REFRESH_MS = 500L
