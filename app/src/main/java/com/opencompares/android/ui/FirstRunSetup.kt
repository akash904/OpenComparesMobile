package com.opencompares.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.opencompares.android.PlaceLookup

/** One site as the setup shows it: on or off, and whether it is logged in yet. */
data class SetupSite(val key: String, val name: String, val on: Boolean, val loggedIn: Boolean, val guest: Boolean)

/** What the first-run setup shows and does; the screen that opens it supplies each part. */
class SetupActions(
    val chatGptConnected: Boolean,
    val chatGptAccount: String?,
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
    val onFinish: (tryList: String?) -> Unit
)

/**
 * The first-run setup: what the app does, ChatGPT, the delivery location, which sites, logging
 * in to each, and a first list. Every step can be skipped, and the whole setup can be opened
 * again from the chat's menu. Logging in opens the site full screen, as Set up does; the setup
 * comes back at the same step after.
 */
@Composable
fun FirstRunSetup(step: Int, onStep: (Int) -> Unit, actions: SetupActions) {
    Dialog(
        onDismissRequest = { actions.onFinish(null) },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp)) {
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

/** "Next", or "Later" on a step left undone, so skipping it is plain. */
private fun nextLabel(step: Int, actions: SetupActions): String = when {
    step == 0 -> "Get started"
    step == 1 && !actions.chatGptConnected -> "Later"
    step == 2 && actions.deliveryText == null -> "Later"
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
    Heading("Compare your grocery sites in one chat")
    Body(
        "Tell the chat what you need, like \"palak paneer for 4\" or \"milk, bread and eggs\". It searches Blinkit, Zepto, " +
            "Instamart, Amazon and Flipkart in the app, picks the right products, and shows where your order costs least, " +
            "delivery and other fees included."
    )
    Body("When you say so, it puts the items in a site's cart and reads the real bill. You order on the site yourself.")
    HorizontalDivider()
    Small(
        "The app never places an order or opens payment. Your logins, carts, chats and what the chat remembers stay on this " +
            "phone; ChatGPT sees what you type and the products found."
    )
    Small("Setup takes about two minutes, and every step can be skipped.")
}

@Composable
private fun ChatGptStep(actions: SetupActions) {
    Heading("Connect ChatGPT")
    Body("The chat runs on your own ChatGPT plan, so it costs nothing extra here and counts toward your plan's limits.")
    if (actions.chatGptConnected) {
        Done("Connected" + (actions.chatGptAccount?.let { " as $it" } ?: ""))
    } else {
        Button(onClick = actions.onSignIn) { Text("Sign in with ChatGPT") }
        Small(
            "If ChatGPT says the app is \"only available to members of its workspace\", use Start over in the sign-in " +
                "window and pick your personal account."
        )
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
    Body(
        "Logged in, a site shows your own prices and offers, and the app can read your real delivery fees. Each opens full " +
            "screen: log in and set your address there, then tap Done."
    )
    actions.sites.filter { it.on }.forEach { site ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(site.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Small(
                    when {
                        site.loggedIn -> "Logged in"
                        site.guest -> "Shopping as a guest"
                        else -> "Not logged in yet"
                    }
                )
            }
            if (site.loggedIn) {
                Icon(Icons.Filled.CheckCircle, contentDescription = "Logged in", tint = Color(0xFF2E7D32))
            } else {
                TextButton(onClick = { actions.onGuest(site.key, !site.guest) }) { Text(if (site.guest) "Ask again" else "Skip") }
                OutlinedButton(onClick = { actions.onOpenSite(site.key) }) { Text("Log in") }
            }
        }
        HorizontalDivider()
    }
    TextButton(onClick = actions.onCheckSites) { Text("Check again") }
    Small("Skipped sites are still searched, as a guest.")
}

@Composable
private fun TryStep(actions: SetupActions) {
    Heading("Try your first list")
    Body("Start with a small list to see how it works. The chat searches your sites and shows where it costs least; nothing goes in a cart until you say so.")
    SAMPLES.forEach { sample ->
        OutlinedButton(onClick = { actions.onFinish(sample) }, enabled = actions.chatGptConnected, modifier = Modifier.fillMaxWidth()) {
            Text(sample)
        }
    }
    if (!actions.chatGptConnected) Small("Connect ChatGPT first (step 2) to try a list.")
    Small("You can open this setup again from the chat's menu.")
}

private val SAMPLES = listOf("Milk, bread and eggs", "Palak paneer for 4", "Atta 5 kg and Amul butter")
