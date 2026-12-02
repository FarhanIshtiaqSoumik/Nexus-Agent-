package com.example

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.core.error.AppResult
import com.example.ui.navigation.CairnNavHost
import com.example.ui.theme.CairnTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val oauthBannerMessage = MutableStateFlow<String?>(null)

    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handlePotentialOAuthIntent(intent)

        val app = application as CairnApp

        setContent {
            val prefs by app.container.preferencesRepository.preferences
                .collectAsStateWithLifecycle(initialValue = null)
            val oauthMsg by oauthBannerMessage.collectAsStateWithLifecycle()
            val windowSizeClass = calculateWindowSizeClass(this)

            val currentPrefs = prefs
            if (currentPrefs == null) {
                CairnTheme {
                    Surface(
                        color = MaterialTheme.colorScheme.background,
                        modifier = Modifier.fillMaxSize()
                    ) {}
                }
            } else {
                CairnTheme(
                    themeMode = currentPrefs.themeMode,
                    accentFamily = currentPrefs.accentFamily,
                    textScale = currentPrefs.textScale,
                    reducedMotion = currentPrefs.reducedMotion
                ) {
                    CairnNavHost(
                        container = app.container,
                        windowSizeClass = windowSizeClass,
                        initialOnboardingCompleted = currentPrefs.onboardingCompleted,
                        oauthBannerMessage = oauthMsg,
                        onDismissOAuthBanner = { oauthBannerMessage.value = null }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handlePotentialOAuthIntent(intent)
    }

    private fun handlePotentialOAuthIntent(intent: Intent?) {
        val data: Uri = intent?.data ?: return
        if (data.scheme == "com.aistudio.cairnagent.k7m4xp" && data.path == "/oauth2redirect") {
            val app = application as CairnApp
            lifecycleScope.launch {
                when (val res = app.container.googleOAuthManager.handleRedirectUri(data)) {
                    is AppResult.Success -> {
                        oauthBannerMessage.value = "Google connected for ${res.value}."
                    }
                    is AppResult.Failure -> {
                        oauthBannerMessage.value = res.error.message
                    }
                }
            }
        }
    }
}
