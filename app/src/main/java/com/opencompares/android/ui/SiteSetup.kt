package com.opencompares.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.opencompares.android.PlaceLookup
import com.opencompares.android.sites.LocationState
import com.opencompares.android.sites.LoginState
import com.opencompares.android.sites.SiteStatus

/** One marketplace as shown in the "Your sites" card. */
data class SiteRow(
    val key: String,
    val name: String,
    val status: SiteStatus?,
    /** Why its prices may not suit the shopper, e.g. another delivery address. */
    val warning: String?,
    /** The shopper chose to use this site without logging in. */
    val loginSkipped: Boolean,
    /** The shopper chose to let this site use its own idea of their area. */
    val locationSkipped: Boolean,
    /** What went wrong reading this site lately, in words; null when reading it looks fine. */
    val readTrouble: String? = null
) {
    val loginDone: Boolean get() = status?.login == LoginState.In
    val locationDone: Boolean get() = status?.location == LocationState.Set && warning == null
    val ready: Boolean get() = (loginDone || loginSkipped) && (locationDone || locationSkipped)
}

/**
 * The shopper's delivery location and each site's login and address, with a way to fix
 * or skip each. Skipping keeps the site in searches: without your login, or with its own area.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SitesCard(
    rows: List<SiteRow>,
    deliveryText: String?,
    usingTypedPlace: Boolean,
    placeLookup: PlaceLookup,
    onUsePhoneLocation: () -> Unit,
    onUseTypedPlace: (String) -> Unit,
    onSetUp: (String) -> Unit,
    onSkipLogin: (String, Boolean) -> Unit,
    onSkipLocation: (String, Boolean) -> Unit,
    onManagePlatforms: () -> Unit,
    onCheckAgain: () -> Unit,
    /** Opens the empty-carts dialog; null while the app is busy with the panes. */
    onEmptyCarts: (() -> Unit)?,
    /** Shares a report of a site's reading trouble, by site key. */
    onReport: (String) -> Unit = {}
) {
    val readyCount = rows.count { it.ready }
    val active = rows.size
    val troubled = rows.filter { it.readTrouble != null }
    // Open while something needs setting up; once every site is ready, one line, unless opened.
    var toggled by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val expanded = toggled ?: (readyCount < active || deliveryText == null)
    var changingPlace by rememberSaveable { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .padding(12.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().clickable { toggled = !expanded },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Your sites", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Text(
                "$readyCount of $active ready" + if (expanded) "" else " · show",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (!expanded) {
            deliveryText?.let {
                Text(
                    "Delivering to $it",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
            }
            if (troubled.isNotEmpty()) {
                Text(
                    "Couldn't read ${troubled.joinToString { it.name }} lately · show",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.clickable { toggled = true }
                )
            }
            return@Column
        }

        // Delivery location, shared by every site.
        Spacer(Modifier.height(8.dp))
        Text("Deliver to", style = MaterialTheme.typography.labelMedium)
        Text(
            when {
                deliveryText == null -> "Not set. Share your location or type an area."
                usingTypedPlace -> "$deliveryText (typed in)"
                else -> "$deliveryText (your phone's location)"
            },
            style = MaterialTheme.typography.bodyMedium
        )
        if (!changingPlace) {
            TextButton(onClick = { changingPlace = true }) { Text(if (deliveryText == null) "Set location" else "Change") }
        } else {
            PlaceEditor(
                placeLookup = placeLookup,
                onUsePhoneLocation = {
                    onUsePhoneLocation()
                    changingPlace = false
                },
                onUseTypedPlace = onUseTypedPlace,
                onClose = { changingPlace = false }
            )
        }
        Hint("Sites that ask for your location get this one. Nothing else about you is shared with them by the app.")

        rows.forEach { row ->
            Spacer(Modifier.height(8.dp))
            HorizontalDivider()
            Spacer(Modifier.height(8.dp))
            SiteLine(row, onSetUp, onSkipLogin, onSkipLocation, onReport)
        }
        Spacer(Modifier.height(8.dp))
        Hint("Logging in shows your own prices and offers, and lets the app read real delivery fees later. You can skip logging in or setting the address on any site; it is still searched.")
        // Wraps to a new line when they don't fit side by side, instead of squeezing a label onto two lines.
        FlowRow {
            TextButton(onClick = onManagePlatforms) { Text("Manage platforms") }
            TextButton(onClick = onCheckAgain) { Text("Check again") }
            TextButton(onClick = { onEmptyCarts?.invoke() }, enabled = onEmptyCarts != null) { Text("Empty carts") }
        }
    }
}

@Composable
internal fun PlaceEditor(
    placeLookup: PlaceLookup,
    onUsePhoneLocation: () -> Unit,
    onUseTypedPlace: (String) -> Unit,
    /** Closes the editor; null where it always shows (the first-run setup), so no Close button. */
    onClose: (() -> Unit)?
) {
    var text by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        OutlinedButton(onClick = onUsePhoneLocation) { Text("Use my phone's location") }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                // One line like the field itself; with large text, a wrapped hint made the box twice as tall.
                placeholder = { Text("Area and city, or pincode", maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onUseTypedPlace(text) })
            )
            Spacer(Modifier.width(8.dp))
            if (placeLookup == PlaceLookup.Searching) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                Button(onClick = { onUseTypedPlace(text) }, enabled = text.isNotBlank()) { Text("Use") }
            }
        }
        if (placeLookup is PlaceLookup.Failed) {
            Text(placeLookup.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        onClose?.let { TextButton(onClick = it) { Text("Close") } }
    }
}

@Composable
private fun SiteLine(
    row: SiteRow,
    onSetUp: (String) -> Unit,
    onSkipLogin: (String, Boolean) -> Unit,
    onSkipLocation: (String, Boolean) -> Unit,
    onReport: (String) -> Unit
) {
    val s = row.status
    val (icon, tint) = when {
        row.ready -> Icons.Filled.CheckCircle to Color(0xFF2E7D32)
        s == null -> Icons.Filled.HelpOutline to MaterialTheme.colorScheme.onSurfaceVariant
        else -> Icons.Filled.ErrorOutline to Color(0xFFB26A00)
    }
    Row(verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp).padding(top = 2.dp))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(row.name, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.weight(1f))
                if (s != null && !row.ready) {
                    TextButton(onClick = { onSetUp(row.key) }) { Text("Set up") }
                }
            }
            StepLine(
                text = loginText(row),
                done = row.loginDone,
                skipLabel = when {
                    row.loginDone || s == null -> null
                    row.loginSkipped -> "Log in instead"
                    else -> "Skip login"
                },
                // "Log in instead" takes the skip back and opens the site to log in, as it says.
                onSkip = {
                    onSkipLogin(row.key, !row.loginSkipped)
                    if (row.loginSkipped) onSetUp(row.key)
                }
            )
            StepLine(
                text = locationText(row),
                done = row.locationDone,
                skipLabel = when {
                    row.locationDone || s == null -> null
                    row.locationSkipped -> "Set address instead"
                    else -> "Skip location"
                },
                onSkip = {
                    onSkipLocation(row.key, !row.locationSkipped)
                    if (row.locationSkipped) onSetUp(row.key)
                }
            )
            row.warning?.takeIf { s?.location == LocationState.Set && !row.locationSkipped }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            row.readTrouble?.let {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                    TextButton(onClick = { onReport(row.key) }) { Text("Report", style = MaterialTheme.typography.labelSmall) }
                }
            }
        }
    }
}

/** One of a site's two steps, with a small button to skip it or, once skipped, to do it instead. */
@Composable
private fun StepLine(text: String, done: Boolean, skipLabel: String?, onSkip: () -> Unit) {
    if (text.isEmpty()) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = if (done) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        if (skipLabel != null) {
            TextButton(onClick = onSkip) { Text(skipLabel, style = MaterialTheme.typography.labelSmall) }
        }
    }
}

/** A site's latest failed read, for its line in the sites card. */
fun troubleText(o: com.opencompares.android.shopping.ReadOutcome): String {
    val what = when (o.kind) {
        com.opencompares.android.shopping.ReadKind.Search -> "search results"
        com.opencompares.android.shopping.ReadKind.Cart -> "cart"
        com.opencompares.android.shopping.ReadKind.Bill -> "bill"
    }
    return "Couldn't read its $what lately: it ${o.issue?.text ?: "didn't make sense"}. The site may have changed its page."
}

/** Where problems with the app are reported: its public GitHub issues. */
private const val NEW_ISSUE_URL = "https://github.com/akash904/OpenComparesMobile/issues/new"

/**
 * Asks the shopper to report a site the app couldn't read as a GitHub issue. The link opens a new
 * issue with the [report] filled in, which they see before sending: counts and page shapes only,
 * nothing about them or their carts.
 */
@Composable
fun ReadReportDialog(siteName: String, report: String, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Report a problem with $siteName") },
        text = {
            Text(
                "The app couldn't read $siteName's page, most likely because the site changed it. " +
                    "Please report it on GitHub so it can be fixed. The issue opens with the details filled in: " +
                    "counts and how the page is built, nothing about you or your carts. You can check it before you " +
                    "send it. You'll need a GitHub account."
            )
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                val url = NEW_ISSUE_URL +
                    "?title=" + android.net.Uri.encode("Couldn't read $siteName") +
                    "&body=" + android.net.Uri.encode("```\n$report\n```\n\nWhat were you doing when it happened? (optional)\n")
                runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
            }) { Text("Open GitHub") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Not now") } }
    )
}

fun appVersion(context: android.content.Context): String =
    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"

private fun loginText(row: SiteRow): String {
    val s = row.status ?: return "Not checked yet"
    return when {
        s.login == LoginState.In -> "Logged in"
        row.loginSkipped -> "Skipped: searched without your login"
        s.login == LoginState.Out -> "Not logged in"
        else -> "Login not detected yet"
    }
}

private fun locationText(row: SiteRow): String {
    val s = row.status ?: return ""
    if (row.locationSkipped && !row.locationDone) {
        return "Using the site's own area" + (s.label?.let { ": $it" } ?: "")
    }
    return when (s.location) {
        LocationState.Set -> "Delivering to ${s.label ?: "your chosen address"}"
        LocationState.Guessed -> "Guessing your area" + (s.label?.let { ": $it" } ?: "") + ". Pick your address."
        LocationState.Missing -> "No delivery address set"
        LocationState.Unknown -> "Delivery address not detected"
    }
}

/**
 * Shown under a site opened full screen for setup: what is left to do there, ticking off
 * live as the app notices the login and address.
 */
@Composable
fun SetupBanner(
    siteName: String,
    status: SiteStatus?,
    warning: String?,
    deliveryText: String?,
    onDone: () -> Unit
) {
    val loggedIn = status?.login == LoginState.In
    val placed = status?.location == LocationState.Set && warning == null
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, tonalElevation = 2.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text("Setting up $siteName", style = MaterialTheme.typography.titleSmall)
            if (!loggedIn) Hint("This is $siteName's own website, open on your phone. We never see your number, password or OTP.")
            Step(
                done = loggedIn,
                doneText = "Logged in",
                todoText = "Log in on $siteName above, usually with your phone number and an OTP. Optional, but it shows your own prices and fees."
            )
            Step(
                done = placed,
                doneText = "Delivering to ${status?.label ?: "your address"}",
                todoText = (if (status?.location == LocationState.Set && warning != null) "$warning " else "") +
                    "Tap the location at the top of $siteName and choose \"use current location\"" +
                    (deliveryText?.let { ": it will get $it" } ?: "") + ". Or type your address there."
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (loggedIn && placed) {
                    Button(onClick = onDone) { Text("All set") }
                } else {
                    TextButton(onClick = onDone) { Text("Done for now") }
                }
            }
        }
    }
}

@Composable
private fun Step(done: Boolean, doneText: String, todoText: String) {
    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.Top) {
        Icon(
            if (done) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
            contentDescription = null,
            tint = if (done) Color(0xFF2E7D32) else Color(0xFFB26A00),
            modifier = Modifier.size(18.dp).padding(top = 2.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(if (done) doneText else todoText, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Hint(text: String) {
    if (text.isEmpty()) return
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
