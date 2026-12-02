package com.example.data.remote.connectors

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import androidx.browser.customtabs.CustomTabsIntent
import com.example.core.error.AppError
import com.example.core.error.AppErrorCode
import com.example.core.error.AppResult
import com.example.core.security.SecretVault
import com.example.data.local.db.ConnectorStateDao
import com.example.data.local.db.ConnectorStateEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest
import java.security.SecureRandom

enum class GoogleConnectorId(
    val id: String,
    val title: String,
    val requiredScopes: List<String>,
    val scopeDescription: String,
) {
    GMAIL(
        id = "gmail",
        title = "Gmail",
        requiredScopes = listOf(
            "https://www.googleapis.com/auth/gmail.readonly",
            "https://www.googleapis.com/auth/gmail.compose",
            "https://www.googleapis.com/auth/userinfo.email"
        ),
        scopeDescription = "Read messages and create/update drafts (never sends email automatically)."
    ),
    DRIVE(
        id = "drive",
        title = "Google Drive",
        requiredScopes = listOf(
            "https://www.googleapis.com/auth/drive.file",
            "https://www.googleapis.com/auth/userinfo.email"
        ),
        scopeDescription = "Access only files selected or created with this app (drive.file) — not your entire Google Drive."
    ),
    DOCS(
        id = "docs",
        title = "Google Docs",
        requiredScopes = listOf(
            "https://www.googleapis.com/auth/documents",
            "https://www.googleapis.com/auth/drive.file",
            "https://www.googleapis.com/auth/userinfo.email"
        ),
        scopeDescription = "Read and apply user-approved text edits to authorized Google Docs."
    ),
    SHEETS(
        id = "sheets",
        title = "Google Sheets",
        requiredScopes = listOf(
            "https://www.googleapis.com/auth/spreadsheets",
            "https://www.googleapis.com/auth/drive.file",
            "https://www.googleapis.com/auth/userinfo.email"
        ),
        scopeDescription = "Read cell ranges and apply user-approved cell updates to authorized spreadsheets."
    ),
    CALENDAR(
        id = "calendar",
        title = "Google Calendar",
        requiredScopes = listOf(
            "https://www.googleapis.com/auth/calendar.readonly",
            "https://www.googleapis.com/auth/calendar.events",
            "https://www.googleapis.com/auth/userinfo.email"
        ),
        scopeDescription = "List calendars/events and create or update events only after explicit approval."
    )
}

/**
 * Native Android Google OAuth 2.0 Authorization Code + PKCE (S256) manager using Custom Tabs.
 * Never embeds a confidential client secret in the APK.
 */
class GoogleOAuthManager(
    private val context: Context,
    private val secretVault: SecretVault,
    private val connectorStateDao: ConnectorStateDao,
    private val httpClient: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val tokenEndpoint: String = "https://oauth2.googleapis.com/token",
    private val revokeEndpoint: String = "https://oauth2.googleapis.com/revoke",
    private val userInfoEndpoint: String = "https://www.googleapis.com/oauth2/v2/userinfo",
) {
    private var pendingState: String? = null
    private var pendingCodeVerifier: String? = null
    private var pendingConnector: GoogleConnectorId? = null

    private val _authProgress = MutableStateFlow<String?>(null)
    val authProgress: StateFlow<String?> = _authProgress.asStateFlow()

    fun getConfiguredClientId(): String? = secretVault.getSecret(SecretVault.SLOT_GOOGLE_CLIENT_ID)

    fun saveClientId(clientId: String) {
        val trimmed = clientId.trim()
        if (trimmed.isEmpty()) {
            secretVault.deleteSecret(SecretVault.SLOT_GOOGLE_CLIENT_ID)
        } else {
            secretVault.putSecret(SecretVault.SLOT_GOOGLE_CLIENT_ID, trimmed)
        }
    }

    fun getGrantedScopes(): Set<String> {
        val raw = secretVault.getSecret(SecretVault.SLOT_GOOGLE_SCOPES) ?: return emptySet()
        return raw.split(" ").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    fun getConnectedEmail(): String? = secretVault.getSecret(SecretVault.SLOT_GOOGLE_ACCOUNT_EMAIL)

    fun hasScope(scope: String): Boolean = getGrantedScopes().contains(scope)

    fun launchAuthorization(
        activityContext: Context,
        connector: GoogleConnectorId,
    ): AppResult<Unit> {
        val clientId = getConfiguredClientId()
        if (clientId.isNullOrBlank()) {
            return AppResult.Failure(
                AppError.from(
                    AppErrorCode.CONNECTOR_CONFIG_MISSING,
                    overrideMessage = "Google OAuth Client ID is not configured. Add an Android/Installed OAuth Client ID from Google Cloud Console in Connector Setup."
                )
            )
        }

        val verifier = generateCodeVerifier()
        val challenge = sha256Base64Url(verifier)
        val state = generateState()
        val combinedScopes = (getGrantedScopes() + connector.requiredScopes).sorted().joinToString(" ")

        pendingCodeVerifier = verifier
        pendingState = state
        pendingConnector = connector
        _authProgress.value = "Waiting for Google sign-in in browser..."

        val authUri = Uri.parse("https://accounts.google.com/o/oauth2/v2/auth").buildUpon()
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", combinedScopes)
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", state)
            .appendQueryParameter("access_type", "offline")
            .appendQueryParameter("include_granted_scopes", "true")
            .appendQueryParameter("prompt", "consent")
            .build()

        return runCatching {
            val customTabsIntent = CustomTabsIntent.Builder().build()
            customTabsIntent.launchUrl(activityContext, authUri)
            AppResult.Success(Unit)
        }.getOrElse {
            runCatching {
                val browserIntent = Intent(Intent.ACTION_VIEW, authUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                activityContext.startActivity(browserIntent)
                AppResult.Success(Unit)
            }.getOrElse { ex ->
                _authProgress.value = null
                AppResult.Failure(
                    AppError.from(
                        AppErrorCode.CONNECTOR_CONFIG_MISSING,
                        overrideMessage = "No browser is available to complete Google authorization.",
                        rawDetails = ex.message
                    )
                )
            }
        }
    }

    suspend fun handleRedirectUri(uri: Uri): AppResult<String> = withContext(Dispatchers.IO) {
        _authProgress.value = null
        val errorParam = uri.getQueryParameter("error")
        if (!errorParam.isNullOrBlank()) {
            val code = if (errorParam == "access_denied") {
                AppErrorCode.CONNECTOR_PERMISSION_DENIED
            } else {
                AppErrorCode.CONNECTOR_SCOPE_RESTRICTED
            }
            return@withContext AppResult.Failure(
                AppError.from(
                    code,
                    overrideMessage = "Google authorization did not complete ($errorParam). If this app is in Testing mode, verify your Google account is listed as a Test User.",
                    rawDetails = uri.getQueryParameter("error_description")
                )
            )
        }

        val state = uri.getQueryParameter("state")
        val code = uri.getQueryParameter("code")
        val expectedState = pendingState
        val verifier = pendingCodeVerifier
        val clientId = getConfiguredClientId()

        pendingState = null
        pendingCodeVerifier = null

        if (state.isNullOrBlank() || state != expectedState || code.isNullOrBlank() || verifier.isNullOrBlank() || clientId.isNullOrBlank()) {
            return@withContext AppResult.Failure(
                AppError.from(
                    AppErrorCode.CONNECTOR_AUTH_EXPIRED,
                    overrideMessage = "OAuth state mismatch or missing authorization code. Please retry connecting."
                )
            )
        }

        exchangeAuthorizationCode(clientId, code, verifier)
    }

    private suspend fun exchangeAuthorizationCode(
        clientId: String,
        code: String,
        verifier: String,
    ): AppResult<String> {
        return runCatching {
            val form = FormBody.Builder()
                .add("client_id", clientId)
                .add("code", code)
                .add("code_verifier", verifier)
                .add("redirect_uri", REDIRECT_URI)
                .add("grant_type", "authorization_code")
                .build()

            val req = Request.Builder().url(tokenEndpoint).post(form).build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val errCode = if (body.contains("invalid_client") || body.contains("client_secret")) {
                        AppErrorCode.CONNECTOR_CONFIG_MISSING
                    } else {
                        AppErrorCode.CONNECTOR_AUTH_EXPIRED
                    }
                    return AppResult.Failure(
                        AppError.from(errCode, httpStatus = resp.code, rawDetails = body)
                    )
                }
                persistTokenResponse(body)
            }
        }.getOrElse { ex ->
            if (ex is CancellationException) throw ex
            AppResult.Failure(AppError.from(AppErrorCode.NET_SERVICE_UNAVAILABLE, rawDetails = ex.message))
        }
    }

    private suspend fun persistTokenResponse(body: String): AppResult<String> {
        val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return AppResult.Failure(AppError.from(AppErrorCode.PROVIDER_RESPONSE_INVALID))
        val accessToken = obj["access_token"]?.jsonPrimitive?.contentOrNull
            ?: return AppResult.Failure(AppError.from(AppErrorCode.PROVIDER_RESPONSE_INVALID))
        val refreshToken = obj["refresh_token"]?.jsonPrimitive?.contentOrNull
        val expiresIn = obj["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600L
        val scope = obj["scope"]?.jsonPrimitive?.contentOrNull.orEmpty()

        secretVault.putSecret(SecretVault.SLOT_GOOGLE_ACCESS_TOKEN, accessToken)
        if (!refreshToken.isNullOrBlank()) {
            secretVault.putSecret(SecretVault.SLOT_GOOGLE_REFRESH_TOKEN, refreshToken)
        }
        secretVault.putSecret(
            SecretVault.SLOT_GOOGLE_TOKEN_EXPIRY,
            (System.currentTimeMillis() + (expiresIn - 60).coerceAtLeast(60) * 1000L).toString()
        )
        if (scope.isNotBlank()) {
            secretVault.putSecret(SecretVault.SLOT_GOOGLE_SCOPES, scope)
        }

        val email = fetchUserEmail(accessToken) ?: getConnectedEmail() ?: "Connected Google Account"
        secretVault.putSecret(SecretVault.SLOT_GOOGLE_ACCOUNT_EMAIL, email)

        val grantedSet = getGrantedScopes()
        val now = System.currentTimeMillis()
        for (connector in GoogleConnectorId.entries) {
            val missing = connector.requiredScopes.filter { it != "https://www.googleapis.com/auth/userinfo.email" && !grantedSet.contains(it) }
            val status = when {
                missing.isEmpty() -> "CONNECTED"
                missing.size < connector.requiredScopes.size - 1 -> "PARTIALLY_CONNECTED"
                else -> "NOT_CONNECTED"
            }
            if (status != "NOT_CONNECTED") {
                connectorStateDao.upsert(
                    ConnectorStateEntity(
                        connectorId = connector.id,
                        status = status,
                        accountIdentity = email,
                        grantedScopesJson = json.encodeToString(grantedSet.toList()),
                        lastUsedAt = now
                    )
                )
            }
        }
        return AppResult.Success(email)
    }

    private fun fetchUserEmail(accessToken: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url(userInfoEndpoint)
                .get()
                .header("Authorization", "Bearer $accessToken")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                json.parseToJsonElement(body).jsonObject["email"]?.jsonPrimitive?.contentOrNull
            }
        }.getOrNull()
    }

    suspend fun getValidAccessToken(requiredScope: String? = null): AppResult<String> = withContext(Dispatchers.IO) {
        val access = secretVault.getSecret(SecretVault.SLOT_GOOGLE_ACCESS_TOKEN)
        val expiry = secretVault.getSecret(SecretVault.SLOT_GOOGLE_TOKEN_EXPIRY)?.toLongOrNull() ?: 0L
        if (access.isNullOrBlank()) {
            return@withContext AppResult.Failure(AppError.from(AppErrorCode.CONNECTOR_NOT_CONNECTED))
        }
        if (requiredScope != null && !hasScope(requiredScope)) {
            return@withContext AppResult.Failure(
                AppError.from(
                    AppErrorCode.CONNECTOR_SCOPE_RESTRICTED,
                    overrideMessage = "Missing Google permission scope: $requiredScope. Reconnect and review permissions."
                )
            )
        }
        if (System.currentTimeMillis() < expiry) {
            return@withContext AppResult.Success(access)
        }

        val refresh = secretVault.getSecret(SecretVault.SLOT_GOOGLE_REFRESH_TOKEN)
        val clientId = getConfiguredClientId()
        if (refresh.isNullOrBlank() || clientId.isNullOrBlank()) {
            return@withContext AppResult.Failure(AppError.from(AppErrorCode.CONNECTOR_AUTH_EXPIRED))
        }

        runCatching {
            val form = FormBody.Builder()
                .add("client_id", clientId)
                .add("refresh_token", refresh)
                .add("grant_type", "refresh_token")
                .build()
            val req = Request.Builder().url(tokenEndpoint).post(form).build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext AppResult.Failure(
                        AppError.from(AppErrorCode.CONNECTOR_AUTH_EXPIRED, httpStatus = resp.code, rawDetails = body)
                    )
                }
                when (val res = persistTokenResponse(body)) {
                    is AppResult.Success -> {
                        val freshToken = secretVault.getSecret(SecretVault.SLOT_GOOGLE_ACCESS_TOKEN)
                        if (freshToken != null) AppResult.Success(freshToken)
                        else AppResult.Failure(AppError.from(AppErrorCode.CONNECTOR_AUTH_EXPIRED))
                    }
                    is AppResult.Failure -> res
                }
            }
        }.getOrElse { ex ->
            AppResult.Failure(AppError.from(AppErrorCode.NET_SERVICE_UNAVAILABLE, rawDetails = ex.message))
        }
    }

    suspend fun disconnectAndRevoke(): AppResult<Boolean> = withContext(Dispatchers.IO) {
        val token = secretVault.getSecret(SecretVault.SLOT_GOOGLE_REFRESH_TOKEN)
            ?: secretVault.getSecret(SecretVault.SLOT_GOOGLE_ACCESS_TOKEN)

        var remoteRevoked = false
        if (!token.isNullOrBlank()) {
            remoteRevoked = runCatching {
                val form = FormBody.Builder().add("token", token).build()
                val req = Request.Builder().url(revokeEndpoint).post(form).build()
                httpClient.newCall(req).execute().use { it.isSuccessful }
            }.getOrDefault(false)
        }

        secretVault.deleteSecret(SecretVault.SLOT_GOOGLE_ACCESS_TOKEN)
        secretVault.deleteSecret(SecretVault.SLOT_GOOGLE_REFRESH_TOKEN)
        secretVault.deleteSecret(SecretVault.SLOT_GOOGLE_TOKEN_EXPIRY)
        secretVault.deleteSecret(SecretVault.SLOT_GOOGLE_SCOPES)
        secretVault.deleteSecret(SecretVault.SLOT_GOOGLE_ACCOUNT_EMAIL)

        for (c in GoogleConnectorId.entries) {
            connectorStateDao.upsert(
                ConnectorStateEntity(
                    connectorId = c.id,
                    status = "DISCONNECTED",
                    accountIdentity = null,
                    grantedScopesJson = "[]"
                )
            )
        }
        AppResult.Success(remoteRevoked)
    }

    private fun generateCodeVerifier(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun sha256Base64Url(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun generateState(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    companion object {
        const val REDIRECT_URI = "com.aistudio.cairnagent.k7m4xp:/oauth2redirect"
        const val GOOGLE_PERMISSIONS_URL = "https://myaccount.google.com/permissions"
    }
}
