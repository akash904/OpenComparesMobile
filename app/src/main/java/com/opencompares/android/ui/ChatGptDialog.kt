package com.opencompares.android.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.opencompares.android.chatgpt.AccountState
import com.opencompares.android.chatgpt.ChatGptViewModel
import com.opencompares.android.chatgpt.ConnectionTest

/**
 * The ChatGPT account: offer to use the ChatGPT plan, sign in, show the connected account and
 * its plan usage, test it, and sign out. Wording and branding follow OpenAI's Sign in with
 * ChatGPT guidelines.
 */
@Composable
fun ChatGptDialog(viewModel: ChatGptViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val signIn = { askConsent: Boolean -> viewModel.signIn({ url -> openSignInTab(context, url) }, askConsent) }
    val startOver = { viewModel.startOver { url -> openSignInTab(context, url) } }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier
                .padding(horizontal = 20.dp, vertical = 24.dp)
                .widthIn(max = 440.dp)
                .fillMaxWidth()
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) {
                Header(state, onClose = onDismiss)
                Spacer(Modifier.height(20.dp))
                when (val s = state) {
                    AccountState.Loading -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(28.dp))
                    }
                    is AccountState.SignedOut -> SignedOutBody(s, onContinue = { signIn(false) }, onNotNow = onDismiss, onStartOver = startOver)
                    is AccountState.SigningIn -> SigningInBody(s, onCancel = viewModel::cancelSignIn, onStartOver = startOver)
                    is AccountState.SignedIn -> SignedInBody(
                        s,
                        viewModel = viewModel,
                        onAllowPlanUsage = { signIn(true) },
                        onDone = onDismiss
                    )
                }
            }
        }
    }

    // Shown once, the first time the user signs in with plan usage allowed.
    val signedIn = state as? AccountState.SignedIn
    if (signedIn?.showWelcome == true) {
        AlertDialog(
            onDismissRequest = viewModel::dismissWelcome,
            icon = { ChatGptBadge(size = 40.dp) },
            title = { Text("You're using your ChatGPT plan", textAlign = TextAlign.Center) },
            text = { Text("Eligible usage in this app uses your ChatGPT plan. Manage usage in your ChatGPT settings.") },
            confirmButton = { TextButton(onClick = viewModel::dismissWelcome) { Text("Got it") } }
        )
    }
}

@Composable
private fun Header(state: AccountState, onClose: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        ChatGptBadge(size = 44.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("ChatGPT", style = MaterialTheme.typography.titleLarge)
            val (status, color) = when (state) {
                AccountState.Loading -> "Checking…" to MaterialTheme.colorScheme.onSurfaceVariant
                is AccountState.SignedOut -> "Not connected" to MaterialTheme.colorScheme.onSurfaceVariant
                is AccountState.SigningIn -> "Connecting…" to MaterialTheme.colorScheme.onSurfaceVariant
                is AccountState.SignedIn ->
                    if (state.hasPlanUsage) "Connected" to CONNECTED_GREEN
                    else "Connected · plan use off" to MaterialTheme.colorScheme.onSurfaceVariant
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state is AccountState.SignedIn && state.hasPlanUsage) {
                    Box(Modifier.size(8.dp).background(CONNECTED_GREEN, CircleShape))
                    Spacer(Modifier.width(6.dp))
                }
                Text(status, style = MaterialTheme.typography.bodyMedium, color = color)
            }
        }
        IconButton(onClick = onClose) {
            Icon(Icons.Filled.Close, contentDescription = "Close", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The offer to use the ChatGPT plan, in OpenAI's words, and what it means here. */
@Composable
private fun SignedOutBody(state: AccountState.SignedOut, onContinue: () -> Unit, onNotNow: () -> Unit, onStartOver: () -> Unit) {
    val context = LocalContext.current
    Text("Use your ChatGPT plan", style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(6.dp))
    Text(
        "Complete eligible AI requests in this app with usage included in your ChatGPT plan or credits balance.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(16.dp))
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Point(Icons.Outlined.PhoneAndroid, "Your phone talks straight to ChatGPT, not through us. It gets your messages, photos, products and carts found, and what the chat remembers.")
        Point(Icons.Outlined.Lock, "You sign in on OpenAI's own page. We never see your password.")
        // OpenAI asks apps to keep ChatGPT plan usage apart from their own charges.
        Point(Icons.Outlined.Sell, "Open Compares is free. It has no subscription or charges of its own.")
    }
    state.message?.let {
        Spacer(Modifier.height(16.dp))
        Callout(Icons.Filled.ErrorOutline, it, error = true)
    }
    state.notice?.let {
        Spacer(Modifier.height(16.dp))
        Callout(Icons.Outlined.Info, it) {
            TextButton(onClick = { openExternal(context, CHATGPT_USAGE_URL) }) { Text("Open ChatGPT settings") }
        }
    }
    Spacer(Modifier.height(24.dp))
    ContinueWithChatGptButton(onClick = onContinue, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(4.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { openExternal(context, CHATGPT_SIGN_IN_HELP_URL) }) { Text("Learn more") }
        TextButton(onClick = onNotNow) { Text("Not now") }
    }
    // A sign-in OpenAI refused in the browser never comes back here, so the way out is offered up front.
    TextButton(onClick = onStartOver, modifier = Modifier.fillMaxWidth()) { Text("Use another account or workspace") }
}

@Composable
private fun SigningInBody(state: AccountState.SigningIn, onCancel: () -> Unit, onStartOver: () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 3.dp)
        Spacer(Modifier.height(16.dp))
        Text(state.step, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(
            "OpenAI's sign-in page opened in your browser. Come back here when you're done.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(16.dp))
        Text(
            "Did OpenAI say this app is only for members of its workspace? Start over and pick the account " +
                "or workspace you want to use.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        TextButton(onClick = onStartOver) { Text("Start over") }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
    }
}

@Composable
private fun SignedInBody(
    state: AccountState.SignedIn,
    viewModel: ChatGptViewModel,
    onAllowPlanUsage: () -> Unit,
    onDone: () -> Unit
) {
    val context = LocalContext.current
    AccountRow(name = state.name, email = state.email)
    Spacer(Modifier.height(16.dp))
    if (state.hasPlanUsage) {
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = CONNECTED_GREEN, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text("Using ChatGPT plan", style = MaterialTheme.typography.titleSmall)
            }
            Text(
                "Eligible AI requests in this app use your ChatGPT plan or credits.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            TextButton(
                onClick = { openExternal(context, CHATGPT_USAGE_URL) },
                contentPadding = PaddingValues(horizontal = 0.dp)
            ) { Text("Manage usage") }
        }
    } else {
        // Signed in, but plan usage was declined: keep the sign-in and offer to allow it.
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text("ChatGPT plan use isn't enabled", style = MaterialTheme.typography.titleSmall)
            }
            Text(
                "You're signed in, but this app can't make AI requests until you allow it to use your ChatGPT plan.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            ContinueWithChatGptButton(onClick = onAllowPlanUsage, modifier = Modifier.fillMaxWidth())
        }
    }
    Spacer(Modifier.height(12.dp))
    SectionCard {
        ConnectionTestSection(viewModel, enabled = state.hasPlanUsage)
    }
    Spacer(Modifier.height(16.dp))
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = viewModel::signOut) {
            Text("Sign out", color = MaterialTheme.colorScheme.error)
        }
        FilledTonalButton(onClick = onDone) { Text("Done") }
    }
}

/** The connected account: initial, name and email. */
@Composable
private fun AccountRow(name: String?, email: String?) {
    val title = name ?: email ?: "ChatGPT account"
    val initial = title.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?"
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(40.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(initial, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Signed in as", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (name != null && email != null) {
                Text(
                    email,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ConnectionTestSection(viewModel: ChatGptViewModel, enabled: Boolean) {
    val test = viewModel.connectionTest
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Connection", style = MaterialTheme.typography.titleSmall)
            Text(
                when (test) {
                    ConnectionTest.Idle -> "Send one short request to check that everything works."
                    is ConnectionTest.Running -> test.partialText.ifEmpty { "Asking ChatGPT…" }
                    is ConnectionTest.Passed -> "Working. ${test.reply}"
                    is ConnectionTest.Failed -> test.message
                },
                style = MaterialTheme.typography.bodySmall,
                color = when (test) {
                    is ConnectionTest.Failed -> MaterialTheme.colorScheme.error
                    is ConnectionTest.Passed -> CONNECTED_GREEN
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
        Spacer(Modifier.width(8.dp))
        if (test is ConnectionTest.Running) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
            OutlinedButton(onClick = viewModel::testConnection, enabled = enabled) {
                Text(if (test == ConnectionTest.Idle) "Test" else "Test again")
            }
        }
    }
}

@Composable
private fun SectionCard(content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            content()
        }
    }
}

@Composable
private fun Point(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Callout(icon: ImageVector, text: String, error: Boolean = false, action: (@Composable () -> Unit)? = null) {
    val container = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer
    val content = if (error) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer
    Surface(shape = RoundedCornerShape(12.dp), color = container, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = if (action == null) 12.dp else 0.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(text, style = MaterialTheme.typography.bodyMedium, color = content)
            }
            action?.invoke()
        }
    }
}

private val CONNECTED_GREEN = Color(0xFF2E7D32)

/** Opens OpenAI's sign-in in a browser tab inside the app, or the full browser as a fallback. */
private fun openSignInTab(context: Context, url: String) {
    try {
        CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, Uri.parse(url))
    } catch (_: ActivityNotFoundException) {
        openExternal(context, url)
    }
}
