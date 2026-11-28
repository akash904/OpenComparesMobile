package com.opencompares.android.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opencompares.android.R

/*
 * ChatGPT branding, following OpenAI's Sign in with ChatGPT UI guidelines
 * (developers.openai.com/siwc/ui-ux-guidelines): the approved labels, the official logo mark,
 * the black or white button, and the plan-usage wording and links.
 */

/** Where users review ChatGPT plan usage and each app's access to it. */
const val CHATGPT_USAGE_URL = "https://chatgpt.com/settings/usage"

/** OpenAI's help article on Sign in with ChatGPT. */
const val CHATGPT_SIGN_IN_HELP_URL = "https://help.openai.com/articles/20001410"

/** True when the app is drawn dark, so ChatGPT buttons use their white variant. */
@Composable
private fun darkSurface(): Boolean = MaterialTheme.colorScheme.surface.luminance() < 0.5f

/** The ChatGPT logo mark (OpenAI's own asset), in [tint]. */
@Composable
fun ChatGptLogo(modifier: Modifier = Modifier, size: Dp = 20.dp, tint: Color = MaterialTheme.colorScheme.onSurface) {
    Icon(
        painter = painterResource(R.drawable.ic_chatgpt_logo),
        contentDescription = null,
        tint = tint,
        modifier = modifier.size(size)
    )
}

/**
 * The logo on a round badge, for headers and cards: black on light screens, white on dark,
 * like the sign-in button.
 */
@Composable
fun ChatGptBadge(size: Dp = 40.dp) {
    val dark = darkSurface()
    Box(
        modifier = Modifier
            .size(size)
            .background(if (dark) Color.White else Color.Black, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        ChatGptLogo(size = size * 0.6f, tint = if (dark) Color.Black else Color.White)
    }
}

/**
 * OpenAI's sign-in button: the ChatGPT logo before an approved label, black on light screens
 * and white on dark ones. Use "Continue with ChatGPT" where it starts or leads to sign-in.
 */
@Composable
fun ContinueWithChatGptButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = "Continue with ChatGPT",
    enabled: Boolean = true
) {
    val dark = darkSurface()
    val container = if (dark) Color.White else Color.Black
    val content = if (dark) Color.Black else Color.White
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(percent = 50),
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = content,
            disabledContainerColor = container.copy(alpha = 0.38f),
            disabledContentColor = content.copy(alpha = 0.7f)
        ),
        contentPadding = PaddingValues(horizontal = 20.dp),
        modifier = modifier
            .heightIn(min = 48.dp)
            // The white variant needs an edge to stand off a dark surface's lighter cards.
            .then(if (dark) Modifier.border(1.dp, Color.Black.copy(alpha = 0.12f), RoundedCornerShape(percent = 50)) else Modifier)
    ) {
        ChatGptLogo(size = 20.dp, tint = content)
        Spacer(Modifier.width(10.dp))
        Text(label, fontSize = 16.sp, fontWeight = FontWeight.Medium)
    }
}

/**
 * "Using ChatGPT plan" with a Manage usage link, shown near the message box while the plan
 * pays for the app's AI requests. [compact] is the smaller line under the chat's message box.
 */
@Composable
fun ChatGptPlanLine(modifier: Modifier = Modifier, compact: Boolean = false) {
    val context = LocalContext.current
    val style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        ChatGptLogo(size = if (compact) 12.dp else 14.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(6.dp))
        Text(
            "Using ChatGPT plan",
            style = style,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            " · ",
            style = style,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "Manage usage",
            style = style.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .clickable { openExternal(context, CHATGPT_USAGE_URL) }
                .padding(vertical = if (compact) 3.dp else 6.dp)
        )
    }
}

/**
 * The compact "Usage limit reached" message, with the ChatGPT identity visible and Manage usage
 * as its action. Open Compares sells no credits of its own, so there is no second action.
 */
@Composable
fun UsageLimitCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ChatGptBadge(size = 28.dp)
                Spacer(Modifier.width(10.dp))
                Text("Usage limit reached", style = MaterialTheme.typography.titleSmall)
            }
            Text(
                "Review your plan or this app's limit in ChatGPT settings.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(2.dp))
            Button(onClick = { openExternal(context, CHATGPT_USAGE_URL) }) { Text("Manage usage") }
        }
    }
}

/** Opens [url] in the browser; quietly does nothing when there is none. */
fun openExternal(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: ActivityNotFoundException) {
        // No browser installed.
    }
}
