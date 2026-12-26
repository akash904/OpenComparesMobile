package com.opencompares.android.ui

import android.Manifest
import android.os.Build
import com.opencompares.android.web.PaneSnapshot
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.AutoMode
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Store
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.toMutableStateList
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.opencompares.android.AppLocation
import com.opencompares.android.CompareViewModel
import com.opencompares.android.GridScrollbar
import com.opencompares.android.Provider
import com.opencompares.android.PaneWebViewStore
import com.opencompares.android.R
import com.opencompares.android.ScrollChainTarget
import com.opencompares.android.chatgpt.AccountState
import com.opencompares.android.chatgpt.ChatGptViewModel
import com.opencompares.android.data.AppSettings
import com.opencompares.android.shopping.ShoppingRunService
import com.opencompares.android.shopping.ShoppingWork
import com.opencompares.android.ShareInbox
import android.widget.Toast
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Search once, see every selected marketplace side by side. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompareScreen(viewModel: CompareViewModel = viewModel()) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val settings = viewModel.settings

    // Location: start updates as soon as permission exists. Asked for on start, but not over the
    // first-run setup (see showSetup below), which says why first and asks at its delivery step.
    val locationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) AppLocation.initialize(context) }
    val locationGranted = {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
    LaunchedEffect(Unit) { if (locationGranted()) AppLocation.initialize(context) }
    val requestLocation = { locationPermission.launch(Manifest.permission.ACCESS_FINE_LOCATION) }

    // WebViews live here for the life of the screen, independent of grid or fullscreen.
    val store = remember { PaneWebViewStore() }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, store) {
        // Followed with plain flows, not composition: the screen doesn't update while the app is
        // out of sight, and a run can start or end then. Started, not resumed: a dialog or overlay
        // pauses the activity while it is still on screen, and the sites must keep running then.
        val onScreen = lifecycleOwner.lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.STARTED) }
        val job = lifecycleOwner.lifecycleScope.launch {
            launch {
                // The sites pause only when the app is out of sight and no run needs them: every
                // step of a run is a script in a site's page, which a paused page never answers.
                combine(onScreen, viewModel.shopping.busy) { visible, busy -> visible || busy }
                    .distinctUntilChanged()
                    .collect { live -> if (live) store.onResume() else store.onPause() }
            }
            // While a run goes on, a notification keeps Android from stopping the app when it is
            // out of sight, says what the run is doing, and can stop it.
            viewModel.shopping.busy.collect { busy ->
                store.showAlways(busy)
                if (busy) ShoppingRunService.start(context) else ShoppingRunService.stop(context)
            }
        }
        onDispose {
            job.cancel()
            // The panes go with the screen, and a run can't go on without them: stop it rather
            // than let every later step fail on a destroyed page.
            viewModel.shopping.stop()
            ShoppingRunService.stop(context)
            store.destroyAll()
        }
    }
    // The run's notification needs permission on Android 13 and later: ask the first time a run starts.
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val running = viewModel.shopping.work != ShoppingWork.Idle
    var askedNotifications by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(running) {
        if (running && !askedNotifications && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askedNotifications = true
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    // Every site's page runs in one page process, so one crash takes all of them down. While a
    // run needs them they're built again at once, not left for a tap on Reload. Out of sight the
    // screen doesn't update, so then it happens as soon as the app is back on screen.
    val crashedSites = viewModel.crashedSites
    LaunchedEffect(running, crashedSites) {
        if (running) crashedSites.forEach(viewModel::rebuildCrashed)
    }
    // Free the WebViews of marketplaces the user turned off.
    val selectedKeys = settings?.selectedProviders
    LaunchedEffect(selectedKeys) {
        if (selectedKeys != null) store.retainOnly(selectedKeys)
    }

    // Grid scrolling. Panes keep their own touches, so when a page is already at its
    // top or bottom they forward the rest of the drag here to move the grid instead.
    val gridScrollState = rememberScrollState()
    val gridFlingBehavior = ScrollableDefaults.flingBehavior()
    val gridScope = rememberCoroutineScope()
    val gridScrollChain = remember(gridScrollState, gridFlingBehavior, gridScope) {
        object : ScrollChainTarget {
            override fun onTouchDown() {
                if (gridScrollState.isScrollInProgress) {
                    gridScope.launch { gridScrollState.stopScroll() }
                }
            }

            // Finger moving up (negative) scrolls the grid forward.
            override fun onUnconsumedDrag(fingerDy: Float) {
                gridScrollState.dispatchRawDelta(-fingerDy)
            }

            override fun onUnconsumedFling(fingerVelocityY: Float) {
                gridScope.launch {
                    gridScrollState.scroll {
                        with(gridFlingBehavior) { performFling(-fingerVelocityY) }
                    }
                }
            }
        }
    }

    var showSettings by remember { mutableStateOf(false) }
    var showChatGpt by remember { mutableStateOf(false) }
    // The app opens on the shopping chat; the sites are one tap away underneath it.
    var showChat by rememberSaveable { mutableStateOf(true) }
    var confirmReset by remember { mutableStateOf(false) }
    var showPastChats by remember { mutableStateOf(false) }
    var showMemory by remember { mutableStateOf(false) }
    if (showMemory) {
        val shopping = viewModel.shopping
        MemoryDialog(
            memory = shopping.memory,
            onEnabled = shopping::setMemoryEnabled,
            onAdd = shopping::addMemory,
            onEdit = shopping::editMemory,
            onDelete = shopping::forgetMemory,
            onForgetAll = shopping::forgetAllMemory,
            onDismiss = { showMemory = false }
        )
    }
    // A site's reading report, while the dialog asking to file it on GitHub is open: its name and text.
    var reportFor by remember { mutableStateOf<Pair<String, String>?>(null) }
    reportFor?.let { (name, report) -> ReadReportDialog(name, report, onDismiss = { reportFor = null }) }
    var chatMenuOpen by remember { mutableStateOf(false) }
    var showAutoMode by remember { mutableStateOf(false) }
    if (showAutoMode) {
        AutoModeDialog(
            on = viewModel.autoMode,
            emptyFirst = viewModel.autoEmptyFirst,
            onSave = { on, emptyFirst ->
                showAutoMode = false
                viewModel.setAutoMode(on, emptyFirst)
            },
            onDismiss = { showAutoMode = false }
        )
    }
    // Sites offered in the empty-carts dialog, while it is open.
    var emptyChoice by remember { mutableStateOf<List<String>?>(null) }
    emptyChoice?.let { keys ->
        EmptyCartsDialog(
            siteKeys = keys,
            siteName = { key -> viewModel.providers.firstOrNull { it.key == key }?.displayName ?: key },
            cartCount = { key -> viewModel.siteStatus[key]?.cartCount },
            onConfirm = { chosen ->
                emptyChoice = null
                viewModel.emptyCarts(store, chosen)
            },
            onDismiss = { emptyChoice = null }
        )
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Start a new list?") },
            text = {
                Text(
                    "This chat goes to Past chats, where you can open it again, and a new one starts with an empty list." +
                        if (viewModel.shopping.filledCarts) " Items the app added to site carts stay there; remove them from the totals card first if you don't want them." else ""
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmReset = false
                    viewModel.shopping.reset()
                }) { Text("New list") }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } }
        )
    }
    if (showPastChats) {
        val shopping = viewModel.shopping
        PastChatsDialog(
            chats = shopping.pastChats,
            openId = shopping.openChatId,
            busy = shopping.work != ShoppingWork.Idle,
            onOpen = { id ->
                showPastChats = false
                shopping.openChat(id)
                showChat = true
            },
            onDelete = shopping::deleteChat,
            onNewList = if (shopping.canReset) ({
                showPastChats = false
                shopping.reset()
                showChat = true
            }) else null,
            onDismiss = { showPastChats = false }
        )
    }
    // A site opened full screen to log in and set the address, with a checklist under it.
    var setupSite by rememberSaveable { mutableStateOf<String?>(null) }
    val endSetup = {
        setupSite = null
        viewModel.exitFullscreen()
        showChat = true
    }
    setupSite?.let { key ->
        // Logins and address pickers often finish without a page load, so keep checking.
        LaunchedEffect(key) {
            while (true) {
                viewModel.refreshStatus(key, store)
                kotlinx.coroutines.delay(2_000)
            }
        }
    }
    // Leaving the chat for the sites, the shopper may fill a cart there themselves: the chat
    // notes each cart's badge, and on return says which carts changed.
    var chatWasHidden by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(showChat) {
        if (!showChat) {
            viewModel.chatHidden()
            chatWasHidden = true
        } else if (chatWasHidden) {
            chatWasHidden = false
            viewModel.chatShown(store)
        }
    }
    // Back goes to the previous screen: the chat is home, the sites grid and a site full screen
    // are on top of it. Dialogs and sheets close themselves first.
    val screen = when {
        showChat -> SCREEN_CHAT
        viewModel.fullScreenPane != null -> SCREEN_FULL + viewModel.fullScreenPane
        else -> SCREEN_GRID
    }
    val backStack = rememberSaveable(saver = listSaver(save = { it.toList() }, restore = { it.toMutableStateList() })) {
        mutableStateListOf<String>()
    }
    var lastScreen by rememberSaveable { mutableStateOf(screen) }
    LaunchedEffect(screen) {
        if (screen == lastScreen) return@LaunchedEffect
        backStack.replaceWith(backStackAfter(backStack, from = lastScreen, to = screen))
        lastScreen = screen
    }
    BackHandler(enabled = backStack.isNotEmpty() || setupSite != null) {
        // Setting up a site was started from the chat: Back ends it there.
        if (setupSite != null) {
            endSetup()
            return@BackHandler
        }
        val previous = backStack.removeLastOrNull() ?: return@BackHandler
        // Recorded first, so the change below isn't taken for a new step forward.
        lastScreen = previous
        when {
            previous == SCREEN_CHAT -> showChat = true
            previous == SCREEN_GRID -> {
                viewModel.exitFullscreen()
                showChat = false
            }
            else -> {
                val key = previous.removePrefix(SCREEN_FULL)
                if (viewModel.visibleProviders.any { it.key == key }) viewModel.openFullscreen(key) else viewModel.exitFullscreen()
                showChat = false
            }
        }
    }

    val chatGptViewModel: ChatGptViewModel = viewModel()
    val chatGptState by chatGptViewModel.state.collectAsStateWithLifecycle()
    val chatGptConnected = (chatGptState as? AccountState.SignedIn)?.hasPlanUsage == true

    // A cart filled on a site, from its chip: back to the chat, which compares it with the others.
    // Comparing needs ChatGPT: without it, the chat opens on the ChatGPT sign-in instead of
    // sending a message that could only fail.
    val compareCart: (Provider) -> Unit = { provider ->
        viewModel.exitFullscreen()
        showChat = true
        if (chatGptConnected) {
            viewModel.sendShopping(store, "Compare my ${provider.displayName} cart with the other sites")
        } else {
            showChatGpt = true
        }
    }

    // A product shared from a shopping app: once the app is set up and the assistant is free,
    // back to the chat, which finds it on the other sites. A share during a run waits for it.
    val shared by ShareInbox.pending.collectAsStateWithLifecycle()
    LaunchedEffect(shared, settings != null, running) {
        if (shared == null || settings == null || running) return@LaunchedEffect
        val share = ShareInbox.take() ?: return@LaunchedEffect
        viewModel.exitFullscreen()
        showChat = true
        val image = share.image
        // A photo shared with a product's link (as some shopping apps send) is read from the
        // link's page; a photo alone is looked at.
        val withLink = image != null && com.opencompares.android.shopping.SharedProduct.parse(share.text, share.subject)?.url != null
        if (image != null && !withLink) {
            viewModel.sendPhoto(store, image, note = share.text.orEmpty().trim(), fresh = true) {
                Toast.makeText(context, "Couldn't open the shared photo", Toast.LENGTH_SHORT).show()
            }
        } else if (!viewModel.compareShared(store, share.text, share.subject)) {
            Toast.makeText(context, "No product or link in what was shared", Toast.LENGTH_SHORT).show()
        }
    }

    // First-run setup: opens by itself on a new install (settings loaded, ChatGPT not connected,
    // never finished or skipped), and from the menu any time. While a site is open full screen
    // to log in, the setup waits behind it and comes back at the same step.
    var setupStep by rememberSaveable { mutableStateOf(0) }
    var showSetup by rememberSaveable { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(settings != null, chatGptState is AccountState.Loading) {
        val loaded = settings ?: return@LaunchedEffect
        if (showSetup == null && chatGptState !is AccountState.Loading) {
            val firstRun = !loaded.setupDone && chatGptState !is AccountState.SignedIn
            showSetup = firstRun
            if (!firstRun && !locationGranted()) requestLocation()
        }
    }
    LaunchedEffect(setupStep, showSetup) {
        // The login step shows each site's state as it is now.
        if (showSetup == true && setupStep == 4) viewModel.refreshStatuses(store)
    }
    // Drawn after the Scaffold below, as a layer over it.
    val setupLayer: @Composable () -> Unit = setupLayer@{
        if (showSetup != true || setupSite != null || settings == null) return@setupLayer
        val signedIn = chatGptState as? AccountState.SignedIn
        FirstRunSetup(
            step = setupStep,
            onStep = { setupStep = it },
            actions = SetupActions(
                chatGptConnected = signedIn?.hasPlanUsage == true,
                chatGptAccount = signedIn?.email,
                signInTried = chatGptState is AccountState.SigningIn || (chatGptState as? AccountState.SignedOut)?.message != null,
                onSignIn = { showChatGpt = true },
                deliveryText = viewModel.deliveryPlace?.label ?: viewModel.addressText,
                usingTypedPlace = viewModel.deliveryPlace != null,
                placeLookup = viewModel.placeLookup,
                onUsePhoneLocation = {
                    viewModel.usePhoneLocation()
                    requestLocation()
                },
                onUseTypedPlace = viewModel::useTypedPlace,
                sites = viewModel.providers.map { p ->
                    SetupSite(
                        key = p.key,
                        name = p.displayName,
                        on = p.key in settings.selectedProviders,
                        loggedIn = viewModel.siteStatus[p.key]?.login == com.opencompares.android.sites.LoginState.In,
                        guest = p.key in viewModel.skippedLogin
                    )
                },
                onSiteOn = viewModel::setSiteOn,
                onOpenSite = { key ->
                    setupSite = key
                    showChat = false
                    viewModel.goHome(key)
                    viewModel.openFullscreen(key)
                },
                onGuest = viewModel::skipLogin,
                onCheckSites = { viewModel.refreshStatuses(store) },
                onFinish = { tryList ->
                    showSetup = false
                    setupStep = 0
                    viewModel.finishSetup()
                    if (tryList != null) {
                        showChat = true
                        viewModel.sendShopping(store, tryList)
                    }
                },
                onShopOnSites = {
                    showSetup = false
                    setupStep = 0
                    viewModel.finishSetup()
                    viewModel.exitFullscreen()
                    showChat = false
                }
            )
        )
    }

    // A phone on its side has its camera cutout at one side, and the app draws edge to edge: keep
    // the chat, the bars and the site pages out from under it, as they are kept from the bars.
    val besideCutout = WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)
    Scaffold(
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets.union(besideCutout),
        topBar = {
            // Only over the chat: the sites get one slim bar of their own, so pages keep the room.
            if (showChat) TopAppBar(
                modifier = Modifier
                    .statusBarsPadding()
                    .height(50.dp),
                title = {
                    Box(modifier = Modifier.fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_logo),
                                contentDescription = "App logo",
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            // One line that shrinks on a narrow phone or with large text: the bar
                            // has a fixed height, so a second line was cut off.
                            FitText(
                                "Open Compares",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                modifier = Modifier.weight(1f, fill = false).padding(end = 8.dp),
                                minScale = 0.6f
                            )
                        }
                    }
                },
                actions = {
                    // Centred in the bar: it is shorter than a standard top bar.
                    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                        Row(
                            Modifier.fillMaxHeight().padding(end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            // Named, not just an icon: the sites are the app's other half.
                            ScreenSwitchButton(
                                label = "Sites",
                                icon = Icons.Filled.GridView,
                                onClick = { showChat = false }
                            )
                            IconButton(onClick = { showChatGpt = true }, modifier = Modifier.size(36.dp)) {
                                // The ChatGPT mark, with a dot once the plan is connected.
                                Box {
                                    Icon(
                                        painterResource(R.drawable.ic_chatgpt_logo),
                                        contentDescription = "ChatGPT account",
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    if ((chatGptState as? AccountState.SignedIn)?.hasPlanUsage == true) {
                                        Box(
                                            Modifier
                                                .align(Alignment.BottomEnd)
                                                .size(7.dp)
                                                .background(CONNECTED_DOT, CircleShape)
                                        )
                                    }
                                }
                            }
                            Box {
                                IconButton(onClick = { chatMenuOpen = true }, modifier = Modifier.size(36.dp)) {
                                    Icon(
                                        Icons.Filled.MoreVert,
                                        contentDescription = "More options",
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                DropdownMenu(expanded = chatMenuOpen, onDismissRequest = { chatMenuOpen = false }) {
                                    if (viewModel.shopping.canReset) {
                                        DropdownMenuItem(
                                            text = { Text("New list") },
                                            leadingIcon = { Icon(Icons.Filled.RestartAlt, contentDescription = null) },
                                            onClick = {
                                                chatMenuOpen = false
                                                confirmReset = true
                                            }
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("Past chats") },
                                        leadingIcon = { Icon(Icons.Filled.History, contentDescription = null) },
                                        onClick = {
                                            chatMenuOpen = false
                                            showPastChats = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Set up again") },
                                        leadingIcon = { Icon(Icons.Filled.Checklist, contentDescription = null) },
                                        onClick = {
                                            chatMenuOpen = false
                                            setupStep = 0
                                            showSetup = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Memory") },
                                        leadingIcon = { Icon(Icons.Outlined.Lightbulb, contentDescription = null) },
                                        onClick = {
                                            chatMenuOpen = false
                                            showMemory = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(if (viewModel.autoMode) "Auto mode: on" else "Auto mode: off") },
                                        leadingIcon = { Icon(Icons.Filled.AutoMode, contentDescription = null) },
                                        onClick = {
                                            chatMenuOpen = false
                                            showAutoMode = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Marketplaces") },
                                        leadingIcon = { Icon(Icons.Filled.Store, contentDescription = null) },
                                        onClick = {
                                            chatMenuOpen = false
                                            showSettings = true
                                        }
                                    )
                                }
                            }
                        }
                    }
                },
                windowInsets = TopAppBarDefaults.windowInsets.union(besideCutout),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        }
    ) { padding ->
        // While the app searches or fills carts in the panes, the chat stays whole and shows each
        // site as a live picture on its board. Watch shrinks the chat to a panel at the bottom
        // with the sites themselves above it, until the run ends or the shopper opens the chat.
        val work = viewModel.shopping.work
        val paneWork = work is ShoppingWork.Searching || work == ShoppingWork.Matching || work is ShoppingWork.Carting || work is ShoppingWork.Acting
        var watchOpen by remember { mutableStateOf(false) }
        LaunchedEffect(paneWork) { if (!paneWork) watchOpen = false }
        // The mini player: where the shopper left it, open or folded, from run to run.
        val miniPlace = remember { MiniPlace() }
        LaunchedEffect(work == ShoppingWork.Idle) {
            if (work == ShoppingWork.Idle) {
                miniPlace.picked = null
                miniPlace.followed = null
            }
        }
        val watching = showChat && paneWork && watchOpen && viewModel.fullScreenPane == null

        BoxWithConstraints(Modifier.padding(padding).fillMaxSize()) {
            val stripHeight = maxHeight * WATCH_STRIP_SHARE
            val panelHeight = maxHeight - stripHeight
            Column(Modifier.fillMaxSize().padding(bottom = if (watching) panelHeight else 0.dp)) {
                val fullScreenProvider = viewModel.fullScreenPane?.let { key ->
                    viewModel.visibleProviders.firstOrNull { it.key == key }
                }
                // A site full screen has only its own header; the grid has this one bar.
                if (!watching && fullScreenProvider == null) {
                    SitesBar(
                        chatGptConnected = chatGptConnected,
                        onOpenChat = { showChat = true },
                        onOpenSettings = { showSettings = true },
                        onChatGpt = { showChatGpt = true },
                        zoom = viewModel.globalZoom,
                        onZoomOut = viewModel::zoomOut,
                        onZoomIn = viewModel::zoomIn
                    )
                }
                when {
                    // Saved settings are still loading; drawing nothing avoids building default panes.
                    settings == null -> Unit

                    fullScreenProvider != null -> MarketplacePane(
                        provider = fullScreenProvider,
                        pane = viewModel.pane(fullScreenProvider),
                        isFullscreen = true,
                        store = store,
                        viewModel = viewModel,
                        scrollChain = null,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        onOpenChat = { showChat = true },
                        onCompareCart = { compareCart(fullScreenProvider) }
                    )

                    viewModel.visibleProviders.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("No marketplaces selected", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    watching -> WatchStrip(viewModel = viewModel, store = store)

                    else -> MarketplaceGrid(
                        viewModel = viewModel,
                        settings = settings,
                        store = store,
                        scrollState = gridScrollState,
                        scrollChain = gridScrollChain,
                        onRequestLocation = requestLocation,
                        compareCart = compareCart
                    )
                }
                setupSite?.let { key ->
                    SetupBanner(
                        siteName = viewModel.providers.firstOrNull { it.key == key }?.displayName ?: key,
                        status = viewModel.siteStatus[key],
                        warning = viewModel.siteWarning(key),
                        deliveryText = viewModel.deliveryPlace?.label ?: viewModel.addressText,
                        onDone = endSetup
                    )
                }
            }

            // Drawn over the panes, which stay laid out so a shopping run can search in them.
            val setUpSite: (String) -> Unit = { key ->
                setupSite = key
                showChat = false
                // Sites show the login and address on their home page, not on search or cart pages.
                viewModel.goHome(key)
                viewModel.openFullscreen(key)
            }
            if (showChat) {
                val openWatch: () -> Unit = {
                    watchOpen = true
                    // The sites show as the strip, not as one site full screen.
                    viewModel.exitFullscreen()
                }
                val snapshotOf: (String, Int) -> android.graphics.Bitmap? = { key, widthPx -> store.view(key)?.let { PaneSnapshot.take(it, widthPx) } }
                val sitesCard: @Composable () -> Unit = {
                    SitesCard(
                        rows = viewModel.visibleProviders.map { p ->
                            SiteRow(
                                key = p.key,
                                name = p.displayName,
                                status = viewModel.siteStatus[p.key],
                                warning = viewModel.siteWarning(p.key),
                                loginSkipped = p.key in viewModel.skippedLogin,
                                locationSkipped = p.key in viewModel.skippedLocation,
                                readTrouble = viewModel.shopping.health.trouble(p.key)?.let(::troubleText)
                            )
                        },
                        deliveryText = viewModel.deliveryPlace?.label ?: viewModel.addressText,
                        usingTypedPlace = viewModel.deliveryPlace != null,
                        placeLookup = viewModel.placeLookup,
                        onUsePhoneLocation = {
                            viewModel.usePhoneLocation()
                            requestLocation()
                        },
                        onUseTypedPlace = viewModel::useTypedPlace,
                        onSetUp = setUpSite,
                        onSkipLogin = viewModel::skipLogin,
                        onSkipLocation = viewModel::skipLocation,
                        onManagePlatforms = { showSettings = true },
                        onCheckAgain = { viewModel.refreshStatuses(store) },
                        onEmptyCarts = if (viewModel.shopping.work == ShoppingWork.Idle && viewModel.cartSites.isNotEmpty()) {
                            { emptyChoice = viewModel.cartSites.map { it.key } }
                        } else null,
                        onReport = { key ->
                            val name = viewModel.providers.firstOrNull { it.key == key }?.displayName ?: key
                            reportFor = name to viewModel.shopping.health.report(key, name, appVersion(context), android.os.Build.VERSION.RELEASE)
                        }
                    )
                }
                ShoppingChat(
                    session = viewModel.shopping,
                    signedIn = (chatGptState as? AccountState.SignedIn)?.hasPlanUsage == true,
                    siteName = { key -> viewModel.providers.firstOrNull { it.key == key }?.displayName ?: key },
                    onSignIn = { showChatGpt = true },
                    onFindPrices = { viewModel.findBestPrices(store) },
                    // From the product view: the product on its site, full screen.
                    onOpenOffer = { key, url ->
                        viewModel.openOffer(key, url, fullScreen = true)
                        showChat = false
                    },
                    onShowOnSite = { key, offer, search ->
                        viewModel.showOnSite(store, key, offer, search)
                        showChat = false
                    },
                    onReadPage = { key, offer -> viewModel.readProductPage(store, key, offer) },
                    onFillCarts = { result, keys, mode -> viewModel.fillCarts(store, result, keys, mode) },
                    onOpenCart = { key ->
                        viewModel.openCart(key)
                        showChat = false
                    },
                    onEmptyAdded = { cart -> viewModel.emptyAdded(store, cart) },
                    onKeepPlan = { comparison -> viewModel.keepPlan(store, comparison) },
                    onCheckCartAgain = { cardId, cart -> viewModel.checkCartAgain(store, cardId, cart) },
                    onShowCart = { key -> viewModel.showCart(store, key) },
                    onRecheckFees = { key -> viewModel.recheckFees(store, key) },
                    siteKeys = viewModel.visibleProviders.map { it.key },
                    onEmptyCarts = { keys -> emptyChoice = keys },
                    cartCount = { key -> viewModel.siteStatus[key]?.cartCount },
                    onSend = { text -> viewModel.sendShopping(store, text) },
                    onSendPhoto = { uri, note ->
                        viewModel.sendPhoto(store, uri, note) {
                            Toast.makeText(context, "Couldn't open that photo", Toast.LENGTH_SHORT).show()
                        }
                    },
                    autoMode = viewModel.autoMode,
                    autoEmptyFirst = viewModel.autoEmptyFirst,
                    onAutoMode = viewModel::setAutoMode,
                    fillMode = viewModel.fillMode,
                    compact = watching,
                    onShowChat = { watchOpen = false },
                    onSetUpSite = setUpSite,
                    onWatch = if (paneWork && !watching) openWatch else null,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(animateDpAsState(if (watching) panelHeight else maxHeight, label = "chat height").value),
                    // The mini player shows the sites' pages; the chat lists their steps.
                    sitesCard = sitesCard
                )
                val miniSites = viewModel.visibleProviders.mapNotNull { p ->
                    viewModel.shopping.siteActivity[p.key]?.let { BoardSite(p.key, p.displayName, it) }
                }
                // Through the whole run, also while ChatGPT thinks between searches, so it doesn't blink.
                if (work != ShoppingWork.Idle && !watching && viewModel.fullScreenPane == null && miniSites.isNotEmpty()) {
                    MiniPlayer(
                        sites = miniSites,
                        snapshot = snapshotOf,
                        onWatch = openWatch,
                        place = miniPlace
                    )
                }
            }
        }
    }

    setupLayer()

    if (showChatGpt) {
        ChatGptDialog(viewModel = chatGptViewModel, onDismiss = { showChatGpt = false })
    }

    if (showSettings && settings != null) {
        MarketplaceSettingsDialog(
            current = settings,
            onSave = { newSettings ->
                viewModel.saveSettings(newSettings)
                showSettings = false
            },
            onDismiss = { showSettings = false }
        )
    }
}

private val CONNECTED_DOT = androidx.compose.ui.graphics.Color(0xFF2E7D32)

private fun <T> MutableList<T>.replaceWith(items: List<T>) {
    clear()
    addAll(items)
}

/** The share of the screen the live sites take while the shopper watches them work; the chat keeps the rest. */
private const val WATCH_STRIP_SHARE = 0.56f

/**
 * Every site in one row the shopper scrolls sideways, each pane shaped like the phone's own
 * screen, so a site looks as it would on the phone, only smaller. Panes stay composed, so
 * their pages keep loading while scrolled out of view. When it opens, the row slides part
 * way to the next site and back, to show that it scrolls.
 */
@Composable
private fun WatchStrip(viewModel: CompareViewModel, store: PaneWebViewStore) {
    val config = LocalConfiguration.current
    val phoneShape = config.screenWidthDp.toFloat() / config.screenHeightDp.coerceAtLeast(1)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // The page area gets the phone's shape; the slim header sits on top of it.
        val paneWidth = ((maxHeight - 8.dp - SLIM_HEADER) * phoneShape).coerceAtMost(maxWidth - 24.dp)
        val scroll = rememberScrollState()
        val peek = with(LocalDensity.current) { (paneWidth * PEEK_SHARE).roundToPx() }
        LaunchedEffect(Unit) {
            // maxValue is Int.MAX_VALUE until the row is measured, and 0 when every site fits.
            val room = withTimeoutOrNull(3_000) {
                snapshotFlow { scroll.maxValue }.first { it != Int.MAX_VALUE }
            } ?: return@LaunchedEffect
            if (room == 0) return@LaunchedEffect
            delay(600)
            // The shopper may already be swiping; a swipe also cancels the slide.
            if (scroll.isScrollInProgress || scroll.value != 0) return@LaunchedEffect
            scroll.animateScrollTo(minOf(peek, room), tween(700, easing = FastOutSlowInEasing))
            delay(400)
            scroll.animateScrollTo(0, tween(600, easing = FastOutSlowInEasing))
        }
        Row(
            Modifier.fillMaxSize().horizontalScroll(scroll).padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            viewModel.visibleProviders.forEach { provider ->
                key(provider.key) {
                    Box(Modifier.width(paneWidth).fillMaxHeight()) {
                        MarketplacePane(
                            provider = provider,
                            pane = viewModel.pane(provider),
                            isFullscreen = false,
                            store = store,
                            viewModel = viewModel,
                            scrollChain = null,
                            modifier = Modifier.fillMaxSize(),
                            activity = viewModel.shopping.siteActivity[provider.key],
                            slimHeader = true
                        )
                        // A clear cover: the app is working in these pages, so touches go to the row,
                        // which scrolls sideways, and can't press anything on a site meanwhile.
                        Box(Modifier.matchParentSize().pointerInput(Unit) {
                            awaitPointerEventScope { while (true) awaitPointerEvent() }
                        })
                    }
                }
            }
        }
    }
}

/** How far, in panes, the row slides when it opens to show that it scrolls. */
private const val PEEK_SHARE = 0.6f

/** About the height of a pane's slim header line. */
private val SLIM_HEADER = 24.dp

/**
 * A plain (non-lazy) grid: every selected pane stays composed so its WebView keeps
 * its page, scroll position and login while off screen.
 */
@Composable
private fun MarketplaceGrid(
    viewModel: CompareViewModel,
    settings: AppSettings,
    store: PaneWebViewStore,
    scrollState: androidx.compose.foundation.ScrollState,
    scrollChain: ScrollChainTarget,
    onRequestLocation: () -> Unit,
    /** Compares a site's cart, filled there by hand, with the other sites in the chat. */
    compareCart: (Provider) -> Unit
) {
    val columns = settings.gridColumns
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Never taller than the room on screen: on a short phone or in landscape, a taller pane hid
        // the bottom of its own page, which only scrolling the whole grid brought into view.
        val paneHeight = minOf(settings.gridHeightDp.dp, (maxHeight - 8.dp).coerceAtLeast(MIN_PANE_HEIGHT))
        Row(Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(scrollState)
                    .padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                viewModel.visibleProviders.chunked(columns).forEach { rowProviders ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        rowProviders.forEach { provider ->
                            key(provider.key) {
                                MarketplacePane(
                                    provider = provider,
                                    pane = viewModel.pane(provider),
                                    isFullscreen = false,
                                    store = store,
                                    viewModel = viewModel,
                                    scrollChain = scrollChain,
                                    modifier = Modifier.weight(1f).height(paneHeight),
                                    activity = viewModel.shopping.siteActivity[provider.key],
                                    onCompareCart = { compareCart(provider) }
                                )
                            }
                        }
                        // Keep a short last row's panes the same width as full rows.
                        repeat(columns - rowProviders.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                Spacer(Modifier.height(4.dp))
                LocationFooter(addressText = viewModel.addressText, onRequestLocation = onRequestLocation)
            }
            // Always-available scroll handle; see GridScrollbar.
            GridScrollbar(scrollState)
        }
    }
}

/** The least a grid pane shrinks to on a very short screen, so a page still shows something. */
private val MIN_PANE_HEIGHT = 240.dp

/**
 * The one bar over the grid of sites, where the shopper shops on the sites themselves: back to
 * the chat, and a menu for the rest (sites, ChatGPT account, page size). Searching and comparing
 * are the chat's: one way to search.
 */
@Composable
private fun SitesBar(
    chatGptConnected: Boolean,
    onOpenChat: () -> Unit,
    onOpenSettings: () -> Unit,
    onChatGpt: () -> Unit,
    zoom: Int,
    onZoomOut: () -> Unit,
    onZoomIn: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    val tint = MaterialTheme.colorScheme.onPrimaryContainer
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.primaryContainer)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            ScreenSwitchButton(label = "Chat", icon = Icons.AutoMirrored.Filled.Chat, onClick = onOpenChat)
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text("Shop on the sites", style = MaterialTheme.typography.titleSmall, color = tint, maxLines = 1)
                // Compare needs ChatGPT; without it, the shopper compares by eye.
                Text(
                    if (chatGptConnected) "Fill a cart, then tap Compare on it" else "Search each one and compare prices",
                    style = MaterialTheme.typography.labelSmall,
                    color = tint.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "More options", tint = tint, modifier = Modifier.size(20.dp))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Marketplaces") },
                        leadingIcon = { Icon(Icons.Filled.Store, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onOpenSettings()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("ChatGPT account") },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_chatgpt_logo), contentDescription = null, modifier = Modifier.size(22.dp)) },
                        onClick = {
                            menuOpen = false
                            onChatGpt()
                        }
                    )
                    ZoomMenuRow(zoom = zoom, onZoomOut = onZoomOut, onZoomIn = onZoomIn)
                }
            }
        }
    }
}

/**
 * The way between the chat and the sites: a small labelled pill in each screen's bar, so the
 * other half of the app is named, not hidden behind an icon.
 */
@Composable
private fun ScreenSwitchButton(label: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier
            // Grows with large text rather than cutting the label's foot off.
            .heightIn(min = 32.dp)
            .clip(RoundedCornerShape(16.dp))
            .border(1.dp, MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.4f), RoundedCornerShape(16.dp))
            .clickable(onClickLabel = "Show the $label", onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer, maxLines = 1)
    }
}

