package com.opencompares.android.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.opencompares.android.CompareViewModel
import com.opencompares.android.PaneError
import com.opencompares.android.PaneState
import com.opencompares.android.PaneWebViewEvents
import com.opencompares.android.PaneWebViewHost
import com.opencompares.android.PaneWebViewStore
import com.opencompares.android.Provider
import com.opencompares.android.ScrollChainTarget
import com.opencompares.android.shopping.SiteActivity

/**
 * One marketplace: a header with navigation controls above its WebView.
 * The same card is used in the grid and fullscreen; the WebView moves between them intact.
 */
@Composable
fun MarketplacePane(
    provider: Provider,
    pane: PaneState,
    isFullscreen: Boolean,
    store: PaneWebViewStore,
    viewModel: CompareViewModel,
    scrollChain: ScrollChainTarget?,
    modifier: Modifier = Modifier,
    /** What a shopping run is doing in this pane right now, if anything. */
    activity: SiteActivity? = null,
    /** One slim line for the name and [activity] and no buttons, for the strip of panes the shopper watches. */
    slimHeader: Boolean = false,
    /** Back to the shopping chat; full screen, where this header is the only bar. */
    onOpenChat: (() -> Unit)? = null,
    /** Compares this site's cart with the other sites, in the chat; shown once the cart has items. */
    onCompareCart: (() -> Unit)? = null
) {
    val key = provider.key
    // Only refers to the view model and the key, so it never goes stale.
    val events = remember(key, viewModel) {
        object : PaneWebViewEvents {
            override fun onPageStarted(url: String) = viewModel.onPageStarted(key)
            override fun onProgress(percent: Int) = viewModel.onProgress(key, percent)
            override fun onPageFinished(url: String, canGoBack: Boolean) = viewModel.onPageFinished(key, url, canGoBack)
            override fun onMainFrameError(url: String, errorCode: Int, description: String) =
                viewModel.onMainFrameError(key, url, errorCode)
            override fun onRenderProcessGone() = viewModel.onRenderProcessGone(key)
        }
    }

    // Each finished load may change the login or address; sites fill these in a moment later.
    LaunchedEffect(key, pane.loads, pane.instanceId) {
        kotlinx.coroutines.delay(2_500)
        viewModel.refreshStatus(key, store)
    }
    // A shopper adding to the cart on the site rarely loads a page: look at its cart icon now and
    // then, for the cart chip, while the app isn't working in this pane itself.
    if (onCompareCart != null && activity == null) {
        LaunchedEffect(key, pane.instanceId) {
            while (true) {
                kotlinx.coroutines.delay(CART_LOOK_MS)
                viewModel.refreshStatus(key, store)
            }
        }
    }
    val inCart = viewModel.siteStatus[key]?.cartCount?.takeIf { it > 0 }

    // While a run works here: an outline that pulses while busy, green once done, red if it needs the shopper.
    val outline: Color? = when (activity?.state) {
        null -> null
        SiteActivity.State.Working -> {
            val pulse by rememberInfiniteTransition(label = "busy").animateFloat(
                initialValue = 0.3f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
                label = "busy outline"
            )
            MaterialTheme.colorScheme.primary.copy(alpha = pulse)
        }
        SiteActivity.State.Done -> DONE_GREEN
        SiteActivity.State.NeedsYou -> MaterialTheme.colorScheme.error
    }
    Card(
        modifier = modifier.then(if (outline != null) Modifier.border(2.dp, outline, CardDefaults.shape) else Modifier),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(Modifier.fillMaxSize()) {
            if (slimHeader) {
                ActivityStrip(activity, siteName = provider.displayName)
            } else {
                PaneHeader(
                    provider = provider,
                    pane = pane,
                    isFullscreen = isFullscreen,
                    onBack = { viewModel.goBack(key) },
                    onToggleFullscreen = {
                        if (isFullscreen) viewModel.exitFullscreen() else viewModel.openFullscreen(key)
                    },
                    onHome = { viewModel.goHome(key) },
                    onReload = { viewModel.reload(key) },
                    onToggleDesktop = { viewModel.toggleDesktop(key) },
                    onOpenChat = onOpenChat,
                    // Full screen has no other bar, so the page size lives in this menu then.
                    zoom = if (isFullscreen) viewModel.globalZoom else null,
                    onZoomOut = viewModel::zoomOut,
                    onZoomIn = viewModel::zoomIn
                )
                activity?.let { ActivityStrip(it) }
                // The cart filled here by hand, one tap from being compared with the other sites.
                if (activity == null && inCart != null && onCompareCart != null) CartStrip(inCart, onCompareCart)
            }

            // Thin loading bar; the spacer keeps the WebView from jumping when it hides.
            if (pane.loading) {
                LinearProgressIndicator(
                    progress = { pane.progress / 100f },
                    modifier = Modifier.fillMaxWidth().height(2.dp)
                )
            } else {
                Spacer(Modifier.height(2.dp))
            }

            Box(Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 2.dp)) {
                // A crashed WebView is gone; a new one is built when the user retries. The site is
                // part of the key too: the fullscreen pane can switch sites in place, and must not
                // keep showing the previous site's WebView.
                if (pane.error?.kind != PaneError.Kind.Crashed) {
                    key(key, pane.instanceId) {
                        PaneWebViewHost(
                            provider = provider,
                            pane = pane,
                            store = store,
                            events = events,
                            scrollChain = scrollChain,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                pane.error?.let { error ->
                    PaneErrorOverlay(
                        error = error,
                        siteName = provider.displayName,
                        onRetry = { viewModel.retry(key) },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}

private val DONE_GREEN = Color(0xFF2E7D32)

/** How often a pane the shopper may be shopping in has its cart icon looked at (ms). */
private const val CART_LOOK_MS = 5_000L

/** Under a pane's header while its cart has items: how many, and a tap to compare it with the other sites. */
@Composable
private fun CartStrip(inCart: Int, onCompare: () -> Unit) {
    val foreground = MaterialTheme.colorScheme.onPrimaryContainer
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.primaryContainer)
            .clickable(onClickLabel = "Compare this cart on the other sites", onClick = onCompare)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Filled.ShoppingCart, contentDescription = null, tint = foreground, modifier = Modifier.size(14.dp))
        Spacer(Modifier.size(6.dp))
        Text(
            "$inCart in cart",
            style = MaterialTheme.typography.labelMedium,
            color = foreground,
            maxLines = 1,
            modifier = Modifier.weight(1f)
        )
        Text(
            "Compare",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = foreground,
            maxLines = 1
        )
    }
}

/**
 * One line saying what the app is doing in a pane, under its header. With [siteName] it is
 * the whole header, as in the strip of panes the shopper watches, and works without an activity too.
 */
@Composable
private fun ActivityStrip(activity: SiteActivity?, siteName: String? = null) {
    val (background, foreground) = when (activity?.state) {
        null -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
        SiteActivity.State.Working -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        SiteActivity.State.Done -> DONE_GREEN.copy(alpha = 0.15f) to DONE_GREEN
        SiteActivity.State.NeedsYou -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    }
    Row(
        Modifier.fillMaxWidth().background(background).padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        siteName?.let {
            Text(it, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), color = foreground, maxLines = 1)
            Spacer(Modifier.size(6.dp))
        }
        if (activity == null) return@Row
        when (activity.state) {
            SiteActivity.State.Working -> CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = foreground)
            SiteActivity.State.Done -> Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = foreground, modifier = Modifier.size(14.dp))
            SiteActivity.State.NeedsYou -> Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = foreground, modifier = Modifier.size(14.dp))
        }
        Spacer(Modifier.size(6.dp))
        Text(
            activity.text,
            style = MaterialTheme.typography.labelMedium,
            color = foreground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PaneHeader(
    provider: Provider,
    pane: PaneState,
    isFullscreen: Boolean,
    onBack: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onHome: () -> Unit,
    onReload: () -> Unit,
    onToggleDesktop: () -> Unit,
    onOpenChat: (() -> Unit)?,
    zoom: Int?,
    onZoomOut: () -> Unit,
    onZoomIn: () -> Unit
) {
    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }

    // A narrow pane (two side by side on a small phone) shows Back only when the page can go
    // back, so the site's name keeps the room a greyed-out arrow would take.
    val density = LocalDensity.current
    var narrow by remember { mutableStateOf(false) }
    val showBack = pane.canGoBack || !narrow
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { narrow = with(density) { it.width.toDp() } < NARROW_PANE }
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Two panes side by side on a narrow phone leave the name little room beside the buttons.
        FitText(
            provider.displayName,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
            minScale = 0.6f
        )

        Row(verticalAlignment = Alignment.CenterVertically) {
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                if (showBack) {
                    IconButton(onClick = onBack, enabled = pane.canGoBack, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Go back",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                IconButton(onClick = onToggleFullscreen, modifier = Modifier.size(28.dp)) {
                    Icon(
                        if (isFullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                        contentDescription = if (isFullscreen) "Exit fullscreen" else "Enter fullscreen",
                        modifier = Modifier.size(16.dp)
                    )
                }
                onOpenChat?.let { open ->
                    IconButton(onClick = open, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.AutoMirrored.Filled.Chat,
                            contentDescription = "Shopping chat",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Box {
                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Filled.MoreVert,
                            contentDescription = "More options",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Open in browser") },
                            onClick = {
                                menuOpen = false
                                try {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(pane.currentUrl)))
                                } catch (_: ActivityNotFoundException) {
                                    // No browser installed; nothing sensible to do.
                                }
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Home") },
                            onClick = {
                                menuOpen = false
                                onHome()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Reload") },
                            onClick = {
                                menuOpen = false
                                onReload()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Desktop mode") },
                            trailingIcon = {
                                Checkbox(checked = pane.desktopMode, onCheckedChange = { onToggleDesktop() })
                            },
                            onClick = {
                                menuOpen = false
                                onToggleDesktop()
                            }
                        )
                        zoom?.let { ZoomMenuRow(zoom = it, onZoomOut = onZoomOut, onZoomIn = onZoomIn) }
                    }
                }
            }
        }
    }
}

/** Below this width a pane's header hides Back while there is nowhere to go back to. */
private val NARROW_PANE = 180.dp

/**
 * A menu line for the page size: smaller, how big, bigger. Its buttons leave the menu open,
 * so a few presses can find the right size.
 */
@Composable
internal fun ZoomMenuRow(zoom: Int, onZoomOut: () -> Unit, onZoomIn: () -> Unit) {
    Row(
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Page size", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(end = 8.dp))
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            IconButton(onClick = onZoomOut, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Filled.ZoomOut, contentDescription = "Smaller", modifier = Modifier.size(20.dp))
            }
            LinearProgressIndicator(
                progress = { zoom / 100f },
                modifier = Modifier.width(48.dp).height(4.dp)
            )
            IconButton(onClick = onZoomIn, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Filled.ZoomIn, contentDescription = "Bigger", modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun PaneErrorOverlay(
    error: PaneError,
    siteName: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (title, body) = when (error.kind) {
        PaneError.Kind.Offline -> "No connection" to "Couldn't reach $siteName. Check your internet connection."
        PaneError.Kind.LoadFailed -> "Page didn't load" to "$siteName couldn't be loaded right now."
        PaneError.Kind.Crashed -> "Page stopped" to "$siteName stopped working, often because the phone ran low on memory."
    }
    Surface(modifier = modifier, color = MaterialTheme.colorScheme.surface) {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                if (error.kind == PaneError.Kind.Offline) Icons.Filled.CloudOff else Icons.Filled.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(32.dp)
            )
            Spacer(Modifier.height(8.dp))
            Text(title, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            Text(
                body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(12.dp))
            Button(onClick = onRetry) { Text(if (error.kind == PaneError.Kind.Crashed) "Reload" else "Retry") }
        }
    }
}
