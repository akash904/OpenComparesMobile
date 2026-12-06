package com.opencompares.android.chatgpt

import android.content.Context
import android.util.Base64
import android.util.Log
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

/** What the app currently knows about the user's ChatGPT connection. */
sealed interface AccountState {
    data object Loading : AccountState
    /** [message] is a problem to show; [notice] is information, such as an unconfirmed sign-out. */
    data class SignedOut(val message: String? = null, val notice: String? = null) : AccountState
    data class SigningIn(val step: String) : AccountState
    data class SignedIn(
        val email: String?,
        val name: String?,
        val hasPlanUsage: Boolean,
        val showWelcome: Boolean
    ) : AccountState
}

/**
 * The user's ChatGPT sign-in for this install: runs the browser flow, keeps tokens fresh,
 * and hands out access tokens to features that call the model.
 *
 * Every request uses this user's own plan, from this device only, for this app's features.
 */
class ChatGptAccount private constructor(private val appContext: Context) {

    private val store = CredentialStore(appContext)
    private val client = SiwcClient()
    private val refreshLock = Mutex()

    private val _state = MutableStateFlow<AccountState>(AccountState.Loading)
    val state: StateFlow<AccountState> = _state.asStateFlow()

    suspend fun load() {
        val creds = withContext(Dispatchers.IO) { store.load() }
        _state.value = creds?.toState() ?: AccountState.SignedOut()
    }

    /**
     * Signs in through the browser. [openBrowser] must show [url] in a browser tab; the
     * call then waits for OpenAI's redirect to the app's loopback listener.
     *
     * With [askConsent], a signed-in user is asked again for ChatGPT plan usage they didn't
     * allow before. If that attempt is cancelled or fails, they stay signed in as they were.
     */
    suspend fun signIn(openBrowser: (url: String) -> Unit, askConsent: Boolean = false, newRegistration: Boolean = false) {
        val existing = withContext(Dispatchers.IO) { store.load() }
        // The host ID must be chosen and saved before the first sign-in and then reused.
        val kept = existing ?: StoredCredentials(hostId = SiwcConfig.newHostId())
        if (existing == null) withContext(Dispatchers.IO) { store.save(kept) }
        // A registration is bound to the ChatGPT workspace it was made in, and OpenAI refuses it
        // for any other ("only available to members of its workspace"). Starting over registers
        // again from this host, as for adding another account; the old one stays saved until the
        // new one is issued.
        val base = if (newRegistration) StoredCredentials(hostId = kept.hostId) else kept
        val replaced = existing.takeIf { newRegistration }
        // A sign-in that doesn't finish leaves a signed-in user as they were.
        val stayAs = existing?.takeIf { it.isSignedIn }?.toState()
        fun failed(message: String?) {
            _state.value = stayAs ?: AccountState.SignedOut(message)
        }

        val server = withContext(Dispatchers.IO) { LoopbackCallbackServer.start() }
        val pending = PendingAuthorization.create(server.port, base.clientId, base.hostId)
        SignInKeepAliveService.start(appContext)
        try {
            _state.value = AccountState.SigningIn("Finish signing in in your browser.")
            openBrowser(AuthorizeUrl.build(pending, idTokenHint = base.idToken, askConsent = askConsent))

            val returnUri = AuthReturnActivity.returnUri(appContext)
            val params = withTimeout(SIGN_IN_TIMEOUT_MS) {
                server.awaitCallback { LoopbackCallbackServer.callbackPage(it, returnUri) }
            }
            _state.value = AccountState.SigningIn("Finishing sign-in…")

            val result = CallbackValidator.validate(params, pending)
            val callback = when (result) {
                is CallbackResult.Code -> result
                is CallbackResult.Denied -> {
                    failed("Sign-in was cancelled.")
                    return
                }
                is CallbackResult.Invalid -> throw IllegalStateException(result.reason)
            }

            // Registration is complete once OpenAI issues a client ID; keep it even if later steps fail.
            var creds = base
            if (pending.isRegistration) {
                creds = creds.copy(clientId = callback.clientId)
                withContext(Dispatchers.IO) { store.save(creds) }
            }

            val tokens = client.exchangeCode(pending, callback.clientId, callback.code)
            val idToken = tokens.idToken ?: throw IllegalStateException("OpenAI didn't return an ID token.")
            val identity = IdTokenVerifier.verify(idToken, client.fetchJwks(), callback.clientId, pending.nonce)

            // A registration belongs to one account; never mix another account's tokens into it.
            if (creds.subject != null && creds.subject != identity.subject) {
                tokens.refreshToken?.let { runCatching { client.revoke(callback.clientId, it) } }
                withContext(Dispatchers.IO) { store.save(StoredCredentials(hostId = creds.hostId)) }
                _state.value = AccountState.SignedOut(
                    "That was a different ChatGPT account. Tap Continue with ChatGPT again to connect it."
                )
                return
            }

            val refreshToken = tokens.refreshToken
                ?: throw IllegalStateException("OpenAI didn't grant offline access, so the session can't be kept.")
            val scopes = tokens.scopes ?: callback.grantedScopes ?: emptySet()
            creds = creds.copy(
                clientId = callback.clientId,
                subject = identity.subject,
                email = identity.email,
                name = identity.name,
                idToken = idToken,
                accessToken = tokens.accessToken,
                refreshToken = refreshToken,
                accessExpiresAtMillis = System.currentTimeMillis() + tokens.expiresInSeconds * 1000,
                scopes = scopes
            )
            withContext(Dispatchers.IO) { store.save(creds) }
            _state.value = creds.toState()
            // The registration this one replaced keeps no session behind.
            val oldClient = replaced?.clientId
            val oldRefresh = replaced?.refreshToken
            if (oldClient != null && oldRefresh != null && oldClient != creds.clientId) {
                runCatching { client.revoke(oldClient, oldRefresh) }
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            failed("Sign-in timed out. Please try again.")
        } catch (e: kotlinx.coroutines.CancellationException) {
            failed(null)
            throw e
        } catch (e: SiwcApiException) {
            failed(e.userMessage)
        } catch (e: IdTokenException) {
            failed("Couldn't verify your ChatGPT sign-in: ${e.message}")
        } catch (e: Exception) {
            failed(e.message ?: "Sign-in failed. Please try again.")
        } finally {
            server.close()
            SignInKeepAliveService.stop(appContext)
        }
    }

    /** A valid access token, refreshed when it is within a minute of expiring. */
    suspend fun accessToken(): String = refreshLock.withLock {
        val creds = withContext(Dispatchers.IO) { store.load() }
        if (creds == null || !creds.isSignedIn) throw SiwcApiException(401, null, "Not signed in")
        if (creds.accessExpiresAtMillis - System.currentTimeMillis() > 60_000) return creds.accessToken!!

        try {
            val tokens = client.refresh(creds.clientId!!, creds.refreshToken!!)
            // Refresh tokens rotate: always keep the newest one.
            val updated = creds.copy(
                accessToken = tokens.accessToken,
                refreshToken = tokens.refreshToken ?: creds.refreshToken,
                idToken = tokens.idToken ?: creds.idToken,
                accessExpiresAtMillis = System.currentTimeMillis() + tokens.expiresInSeconds * 1000,
                scopes = tokens.scopes ?: creds.scopes
            )
            withContext(Dispatchers.IO) { store.save(updated) }
            updated.accessToken!!
        } catch (e: SiwcApiException) {
            if (e.requiresSignIn) {
                withContext(Dispatchers.IO) { store.save(creds.signedOut()) }
                _state.value = AccountState.SignedOut(e.userMessage)
            }
            throw e
        }
    }

    /** Lists the plan's models and streams one short reply, proving the whole chain works. */
    suspend fun testConnection(onDelta: (String) -> Unit): String {
        val token = accessToken()
        val model = chooseModel(token, refresh = true)
        val text = client.streamText(token, model, userInput("Reply with exactly: Open Compares is connected."), onDelta = onDelta)
        return "$model: $text"
    }

    /** Sends one prompt to the plan's model and returns the whole reply. */
    suspend fun ask(instructions: String, prompt: String, onDelta: (String) -> Unit = {}): String = overDrops {
        val token = accessToken()
        val model = chooseModel(token, refresh = false)
        client.streamText(token, model, userInput(prompt), instructions, onDelta)
    }

    /**
     * Runs [request] again when the connection drops (Wi-Fi to mobile data, a lift, a tunnel),
     * for about a minute, instead of ending a run that may have searched for minutes. Nothing
     * is kept at OpenAI between tries (`store: false`), so a try sends the whole request again.
     */
    private suspend fun <T> overDrops(request: suspend () -> T): T {
        for (wait in RETRY_WAITS_MS) {
            try {
                return request()
            } catch (e: IOException) {
                Log.w("OCChatGpt", "connection dropped (${e.javaClass.simpleName}), trying again in ${wait / 1000} s")
                delay(wait)
            }
        }
        return request()
    }

    /**
     * Asks the plan's model [question] about photos ([jpegs], JPEG bytes). Returns the model's
     * name and its reply, so a test can say which model looked.
     */
    suspend fun askAboutPhotos(
        instructions: String,
        question: String,
        jpegs: List<ByteArray>,
        /** "low" for a small crop; "high" to read small print, as on a pack or a handwritten list. */
        detail: String = "low"
    ): Pair<String, String> = overDrops {
        val token = accessToken()
        val model = chooseModel(token, refresh = false)
        val input = JSONArray().put(photosMessage(question, jpegs, detail))
        model to client.streamText(token, model, input, instructions)
    }

    /**
     * One step of a tool-using conversation: sends the whole [input] so far, with [tools], and
     * returns what the model said and did. The caller appends the returned items and any tool
     * results to [input] for the next step.
     */
    suspend fun turn(
        instructions: String,
        input: JSONArray,
        tools: JSONArray,
        onDelta: (String) -> Unit = {},
        /** How much the model thinks first ("low" is quicker); dropped for a model that won't take it. */
        effort: String? = null,
        /** Hears a summary of the model's thinking as it comes; dropped for a model that won't give one. */
        onThinking: ((String) -> Unit)? = null
    ): ResponseTurn = overDrops { turnOnce(instructions, input, tools, onDelta, effort, onThinking) }

    private suspend fun turnOnce(
        instructions: String,
        input: JSONArray,
        tools: JSONArray,
        onDelta: (String) -> Unit,
        effort: String?,
        onThinking: ((String) -> Unit)?
    ): ResponseTurn {
        val token = accessToken()
        val model = chooseModel(token, refresh = false)
        val thinking = onThinking?.takeUnless { model in noSummary }
        val asked = effort?.takeUnless { model in noEffort }
        return try {
            client.streamTurn(token, model, input, instructions, tools, onDelta, asked, thinking)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException || e.message?.contains("reasoning", ignoreCase = true) != true) throw e
            when {
                // A summary is the extra: drop it first, now and from now on.
                thinking != null -> {
                    noSummary += model
                    turnOnce(instructions, input, tools, onDelta, effort, onThinking)
                }
                asked != null -> {
                    // This model doesn't take a reasoning effort: ask without one, now and from now on.
                    noEffort += model
                    client.streamTurn(token, model, input, instructions, tools, onDelta, null)
                }
                else -> throw e
            }
        }
    }

    /** Models that refused a reasoning effort, so it isn't sent to them again. */
    private val noEffort = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** Models that refused to summarize their reasoning, so it isn't asked of them again. */
    private val noSummary = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** The saved model if the plan still offers it, else the plan's first listed model. */
    private suspend fun chooseModel(token: String, refresh: Boolean): String {
        val creds = withContext(Dispatchers.IO) { store.load() }
        val saved = creds?.preferredModel
        if (!refresh && saved != null) return saved
        val models = client.listModels(token)
        val model = saved?.takeIf { p -> models.any { it.slug == p } }
            ?: models.firstOrNull()?.slug
            ?: throw IllegalStateException("No models are available on this ChatGPT plan.")
        if (creds != null && creds.preferredModel != model) {
            withContext(Dispatchers.IO) { store.save(creds.copy(preferredModel = model)) }
        }
        return model
    }

    private fun userInput(text: String): JSONArray =
        JSONArray().put(JSONObject().put("role", "user").put("content", text))

    suspend fun dismissWelcome() {
        val updated = withContext(Dispatchers.IO) {
            val creds = store.load() ?: return@withContext null
            creds.copy(welcomeShown = true).also { store.save(it) }
        } ?: return
        _state.value = updated.toState()
    }

    /**
     * Revokes the session at OpenAI, then clears tokens. The registration itself is kept for reuse.
     * If OpenAI doesn't confirm the revocation, the user is told and can disconnect the app in
     * ChatGPT settings.
     */
    suspend fun signOut() {
        val creds = withContext(Dispatchers.IO) { store.load() } ?: return
        val clientId = creds.clientId
        val refreshToken = creds.refreshToken
        val confirmed = clientId == null || refreshToken == null || revokeConfirmed(clientId, refreshToken)
        withContext(Dispatchers.IO) { store.save(creds.signedOut()) }
        _state.value = AccountState.SignedOut(
            notice = if (confirmed) null else
                "You're signed out on this phone, but OpenAI didn't confirm it. To be sure, disconnect Open Compares in your ChatGPT settings."
        )
    }

    /** Revokes [refreshToken], retrying network and server failures with a growing wait. */
    private suspend fun revokeConfirmed(clientId: String, refreshToken: String): Boolean {
        repeat(REVOKE_ATTEMPTS) { attempt ->
            if (attempt > 0) delay(1_000L shl (attempt - 1))
            try {
                client.revoke(clientId, refreshToken)
                return true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: SiwcApiException) {
                // Only server failures are worth another try.
                if (e.httpStatus < 500) return false
            } catch (_: Exception) {
                // A network failure: try again.
            }
        }
        return false
    }

    private fun StoredCredentials.toState(): AccountState =
        if (isSignedIn) {
            AccountState.SignedIn(email, name, hasPlanUsage, showWelcome = hasPlanUsage && !welcomeShown)
        } else {
            AccountState.SignedOut()
        }

    companion object {
        private const val SIGN_IN_TIMEOUT_MS = 10 * 60 * 1000L
        private const val REVOKE_ATTEMPTS = 3

        /** Waits before each new try of a request whose connection dropped: about a minute in all. */
        private val RETRY_WAITS_MS = listOf(2_000L, 4_000L, 8_000L, 15_000L, 15_000L, 15_000L)

        /**
         * A user message holding [text] and photos, each sent inline, at low detail unless asked:
         * a small crop is enough to tell a grip sole or a pack size, and costs the plan little.
         */
        fun photosMessage(text: String, jpegs: List<ByteArray>, detail: String = "low"): JSONObject {
            val content = JSONArray().put(JSONObject().put("type", "input_text").put("text", text))
            jpegs.forEach { jpeg ->
                content.put(
                    JSONObject()
                        .put("type", "input_image")
                        .put("image_url", "data:image/jpeg;base64," + Base64.encodeToString(jpeg, Base64.NO_WRAP))
                        .put("detail", detail)
                )
            }
            return JSONObject().put("role", "user").put("content", content)
        }

        @Volatile private var instance: ChatGptAccount? = null

        fun get(context: Context): ChatGptAccount =
            instance ?: synchronized(this) {
                instance ?: ChatGptAccount(context.applicationContext).also { instance = it }
            }
    }
}
