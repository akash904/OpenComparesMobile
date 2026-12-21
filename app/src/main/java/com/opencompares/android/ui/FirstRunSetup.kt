package com.opencompares.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.opencompares.android.PlaceLookup

/** One site as the setup shows it: on or off, and whether it is logged in yet. */
data class SetupSite(val key: String, val name: String, val on: Boolean, val loggedIn: Boolean, val guest: Boolean)

/** What the first-run setup shows and does; the screen that opens it supplies each part. */
class SetupActions(
    val chatGptConnected: Boolean,
    val chatGptAccount: String?,
    /** A ChatGPT sign-in was started (or refused) and hasn't connected: the sign-in tip shows open. */
    val signInTried: Boolean,
    val onSignIn: () -> Unit,
    val deliveryText: String?,
    val usingTypedPlace: Boolean,
    val placeLookup: PlaceLookup,
    val onUsePhoneLocation: () -> Unit,
    val onUseTypedPlace: (String) -> Unit,
    val sites: List<SetupSite>,
    val onSiteOn: (String, Boolean) -> Unit,
    val onOpenSite: (String) -> Unit,
    val onGuest: (String, Boolean) -> Unit,
    val onCheckSites: () -> Unit,
    /** Ends the setup; with a sample list, the chat starts with it. */
    val onFinish: (tryList: String?) -> Unit,
    /** Ends the setup on the Sites screen, to shop on the sites by hand: no ChatGPT needed. */
    val onShopOnSites: () -> Unit
)

/**
 * The first-run setup: what the app does, ChatGPT, the delivery location, which sites, logging
 * in to each, and a first list (or, without ChatGPT, the sites to shop on by hand). Every step
 * can be skipped, and the whole setup can be opened again from the chat's menu. Logging in opens
 * the site full screen, as Set up does; the setup comes back at the same step after.
 *
 * One word leaves a step: Skip. "Skip setup" leaves them all; Skip on a step left undone, or on
 * a site's login, leaves that one.
 */
@Composable
fun FirstRunSetup(step: Int, onStep: (Int) -> Unit, actions: SetupActions) {
    // A layer over the app's own screen, not a dialog window: on Android 16 a full-screen dialog
    // window was placed below the status bar but kept the screen's full height, so its bottom,
    // with the Next button, fell off the screen. The screen it covers is drawn first, so this
    // goes last; the Surface takes every touch, and Back leaves the setup as the dialog did.
    BackHandler { actions.onFinish(null) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        // Centred and no wider than a phone on tablets and in landscape, so lines stay readable.
        Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Step ${step + 1} of $STEPS",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { actions.onFinish(null) }) { Text("Skip setup") }
                }
                LinearProgressIndicator(progress = { (step + 1f) / STEPS }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(20.dp))
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when (step) {
                        0 -> Welcome()
                        1 -> ChatGptStep(actions)
                        2 -> LocationStep(actions)
                        3 -> SitesStep(actions)
                        4 -> LoginStep(actions)
                        else -> TryStep(actions)
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (step > 0) TextButton(onClick = { onStep(step - 1) }) { Text("Back") }
                    Spacer(Modifier.weight(1f))
                    if (step < STEPS - 1) {
                        Button(onClick = { onStep(step + 1) }) { Text(nextLabel(step, actions)) }
                    } else {
                        Button(onClick = { actions.onFinish(null) }) { Text("Finish") }
                    }
                }
            }
        }
    }
}

private const val STEPS = 6

/** "Next", or "Skip" on a step left undone, so skipping it is plain. */
private fun nextLabel(step: Int, actions: SetupActions): String = when {
    step == 0 -> "Get started"
    step == 1 && !actions.chatGptConnected -> "Skip"
    step == 2 && actions.deliveryText == null -> "Skip"
    else -> "Next"
}

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Body(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun Small(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Done(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = Color(0xFF2E7D32), modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Welcome() {
    var showPrivacy by rememberSaveable { mutableStateOf(false) }
    Heading("Find where your groceries cost least")
    Body("Type your list once. The app checks Blinkit, Zepto, Instamart, Amazon and Flipkart and shows the cheapest, fees included.")
    Small("You always place the order yourself. Setup takes about two minutes.")
    TextButton(onClick = { showPrivacy = true }) { Text("How your data stays private") }
    if (showPrivacy) {
        AlertDialog(
            onDismissRequest = { showPrivacy = false },
            title = { Text("How your data stays private") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Body("The app never places an order or opens payment.")
                    Body("Your logins, carts, chats and what the chat remembers stay on this phone.")
                    Body("ChatGPT sees what you type and the products found.")
                    Body("Sites get your delivery location. The app shares nothing else about you with them.")
                }
            },
            confirmButton = { TextButton(onClick = { showPrivacy = false }) { Text("OK") } }
        )
    }
}

@Composable
private fun ChatGptStep(actions: SetupActions) {
    Heading("Connect ChatGPT")
    Body("The chat runs on your own ChatGPT plan. Nothing extra to pay; it counts toward your plan's limits.")
    if (actions.chatGptConnected) {
        Done("Connected" + (actions.chatGptAccount?.let { " as $it" } ?: ""))
    } else {
        Button(onClick = actions.onSignIn) { Text("Sign in with ChatGPT") }
        Small("No ChatGPT? Skip this step. You can still shop on your sites side by side.")
        // OpenAI's refusal page never comes back to the app, so the tip can't wait for the error:
        // it opens by itself once a sign-in was tried, and behind a link before that.
        var showHelp by rememberSaveable { mutableStateOf(false) }
        if (showHelp || actions.signInTried) {
            Small(
                "Did ChatGPT say the app is \"only available to members of its workspace\"? Tap Sign in with ChatGPT, " +
                    "then Start over (or \"Use another account or workspace\"), and pick your personal account."
            )
        } else {
            TextButton(onClick = { showHelp = true }) { Text("Trouble signing in?") }
        }
    }
}

@Composable
private fun LocationStep(actions: SetupActions) {
    Heading("Where should things be delivered?")
    Body("Sites that ask for your location get this one, so their prices and delivery times are for your area.")
    actions.deliveryText?.let {
        Done(if (actions.usingTypedPlace) "$it (typed in)" else "$it (your phone's location)")
    }
    PlaceEditor(
        placeLookup = actions.placeLookup,
        onUsePhoneLocation = actions.onUsePhoneLocation,
        onUseTypedPlace = actions.onUseTypedPlace,
        onClose = null
    )
    Small("Nothing else about you is shared with the sites by the app.")
}

@Composable
private fun SitesStep(actions: SetupActions) {
    Heading("Which sites do you use?")
    Body("Every site you pick is searched for each item. Fewer sites answer faster.")
    actions.sites.forEach { site ->
        Row(
            Modifier.fillMaxWidth().clickable { actions.onSiteOn(site.key, !site.on) },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = site.on, onCheckedChange = { actions.onSiteOn(site.key, it) })
            Text(site.name, style = MaterialTheme.typography.bodyLarge)
        }
    }
    Small("At least one stays on. Change them any time under Marketplaces in the menu.")
}

@Composable
private fun LoginStep(actions: SetupActions) {
    Heading("Log in to your sites")
    Body("Logged in, a site shows your own prices, offers and delivery fees. Tap Log in, sign in and set your address, then tap Done.")
    actions.sites.filter { it.on }.forEach { site ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(site.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Small(
                    when {
                        site.loggedIn -> "Logged in"
                        site.guest -> "Skipped: searched without your login"
                        else -> "Not logged in yet"
                    }
                )
            }
            when {
                site.loggedIn -> Icon(Icons.Filled.CheckCircle, contentDescription = "Logged in", tint = Color(0xFF2E7D32))
                // Takes the skip back and opens the site to log in: one tap, as the label says.
                site.guest -> OutlinedButton(onClick = {
                    actions.onGuest(site.key, false)
                    actions.onOpenSite(site.key)
                }) { Text("Log in instead") }
                else -> {
                    TextButton(onClick = { actions.onGuest(site.key, true) }) { Text("Skip") }
                    OutlinedButton(onClick = { actions.onOpenSite(site.key) }) { Text("Log in") }
                }
            }
        }
        HorizontalDivider()
    }
    TextButton(onClick = actions.onCheckSites) { Text("Check again") }
    // What the search does: it uses every site that is on, logged in or not. A site that asks for
    // a login during a search is left out of that search, and the chat says which one.
    Small(
        "A skipped site is still searched, just without your login, so you may miss your own offers. If it asks you to " +
            "log in during a search, it's left out of that search."
    )
}

@Composable
private fun TryStep(actions: SetupActions) {
    if (actions.chatGptConnected) {
        Heading("Try your first list")
        Body("Tap one to see how it works. The app finds where it costs least; nothing goes in a cart until you say so.")
        SAMPLES.forEach { sample ->
            OutlinedButton(onClick = { actions.onFinish(sample) }, modifier = Modifier.fillMaxWidth()) {
                Text(sample)
            }
        }
    } else {
        Heading("Start shopping")
        Body("Connect ChatGPT to type a list and have the app compare it for you.")
        Button(onClick = actions.onSignIn, modifier = Modifier.fillMaxWidth()) { Text("Sign in with ChatGPT") }
        HorizontalDivider()
        Body("No ChatGPT? Open your sites side by side, search on each, and compare the prices yourself.")
        OutlinedButton(onClick = actions.onShopOnSites, modifier = Modifier.fillMaxWidth()) { Text("Shop on the sites") }
    }
    Small("You can open this setup again from the chat's menu.")
}

private val SAMPLES = listOf("Milk, bread and eggs", "Palak paneer for 4", "Atta 5 kg and Amul butter")
