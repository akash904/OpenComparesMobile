package com.opencompares.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/*
 * Where the shopper's things go, in everyday words. Every line here is a promise: check it
 * against what the app sends (AgentState, Comparison, PageRescue) and what Android may back up
 * before changing it, and keep the website's privacy policy saying the same.
 */

/** The promise in three short lines: small enough to be seen whole on a small phone's first screen. */
@Composable
fun OnYourPhoneCard() {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            IconLine(Icons.Outlined.PhoneAndroid) {
                Column {
                    Text("Your phone does the shopping", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("It opens the sites right here, like your phone's browser does.", style = MaterialTheme.typography.bodyMedium)
                }
            }
            IconLine(Icons.Outlined.Lock) {
                Text("Your logins are kept only on this phone.", style = MaterialTheme.typography.bodyMedium)
            }
            IconLine(Icons.Outlined.CloudOff) {
                Text("Nothing comes to us. We can't see what you buy.", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun IconLine(icon: ImageVector, content: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        content()
    }
}

/** One reassurance with a padlock, shown right where the shopper is asked to sign in. */
@Composable
fun SafeNote(text: String) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(12.dp)) {
            IconLine(Icons.Outlined.Lock) { Text(text, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

/** Who gets what, one short answer each. */
@Composable
fun WhoSeesWhatDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Who sees what?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Answer("Us, the makers of this app", "Nothing. Not your logins, lists, carts or location.")
                Answer("The shopping sites", "What they see when you shop on them yourself: your login, searches, cart and delivery location.")
                Answer("ChatGPT, only if you connect it", CHATGPT_GETS)
                Answer("Your phone's area lookup", "If you type an area or pincode, your phone looks it up, usually with Google.")
                Answer("Your money", "The app never pays or places an order. Only you can.")
                Answer("Want it all gone?", "Uninstall the app, and everything it kept on this phone is deleted.")
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Got it") } }
    )
}

@Composable
private fun Answer(who: String, what: String) {
    Column {
        Text(who, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
        Text(what, style = MaterialTheme.typography.bodyMedium)
    }
}

/** What ChatGPT is sent, and what it isn't: the one helper that isn't on the phone. */
const val CHATGPT_GETS =
    "It gets your messages and photos, the products, prices and cart items the app finds, and what the chat remembers " +
        "about you. The app never sends it your shopping site passwords or OTPs."
