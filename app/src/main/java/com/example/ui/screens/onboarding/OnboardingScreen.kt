package com.example.ui.screens.onboarding

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.AppContainer
import com.example.R
import com.example.core.error.AppError
import com.example.core.error.AppResult
import com.example.data.local.db.ProviderId
import com.example.data.local.db.ProviderModelEntity
import com.example.data.remote.providers.ModelTestResult
import com.example.ui.components.ActionableErrorCard
import com.example.ui.components.SemanticBadge
import com.example.ui.components.SemanticTone
import com.example.ui.components.openSafeExternalUrl
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingScreen(
    container: AppContainer,
    onFinish: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val isOnline by container.networkMonitor.isOnline.collectAsStateWithLifecycle()
    val models by container.providerGateway.observeAllModels().collectAsStateWithLifecycle(initialValue = emptyList())

    var step by remember { mutableIntStateOf(0) }
    var displayName by remember { mutableStateOf("") }
    var selectedProvider by remember { mutableStateOf(ProviderId.GROQ) }
    var apiKeyInput by remember { mutableStateOf("") }
    var isVerifying by remember { mutableStateOf(false) }
    var errorState by remember { mutableStateOf<AppError?>(null) }
    var selectedModel by remember { mutableStateOf<ProviderModelEntity?>(null) }
    var testResult by remember { mutableStateOf<ModelTestResult?>(null) }
    var isTestingModel by remember { mutableStateOf(false) }

    val scrollState = rememberScrollState()
    androidx.compose.runtime.LaunchedEffect(step) {
        scrollState.scrollTo(0)
    }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(scrollState)
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Step ${step + 1} of 3",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (!isOnline) {
                        SemanticBadge("Offline", SemanticTone.ERROR)
                    }
                }

                when (step) {
                    0 -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_agenty_logo),
                                contentDescription = "Agenty logo",
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(10.dp))
                            )
                            Text("Welcome to Agenty", style = MaterialTheme.typography.headlineMedium)
                        }
                        Text(
                            "A local-first personal AI agent where you control your API keys, files, memory, and approvals.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        DisclosureCard(
                            icon = Icons.Outlined.Devices,
                            title = "Stored on your phone",
                            body = "Chats, memories, task rules, and encrypted keys live locally on this device. No developer backend is required."
                        )
                        DisclosureCard(
                            icon = Icons.Outlined.CloudOff,
                            title = "External providers process prompts",
                            body = "When you send a message or enable search/connectors, the relevant prompt and context leave the device for your chosen AI or Google service."
                        )
                        DisclosureCard(
                            icon = Icons.Outlined.Key,
                            title = "Provider keys ≠ Google account access",
                            body = "A Gemini API key does not grant Gmail, Drive, Docs, Sheets, or Calendar access. Those use separate OAuth permissions."
                        )
                        DisclosureCard(
                            icon = Icons.Outlined.Schedule,
                            title = "Best-effort scheduled tasks",
                            body = "Android schedules background work best-effort while the phone is running. Tasks cannot run while powered off or force-stopped."
                        )

                        OutlinedTextField(
                            value = displayName,
                            onValueChange = { displayName = it },
                            label = { Text("Preferred name (optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("onboarding_name_input")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        container.preferencesRepository.setOnboardingCompleted(true)
                                        onFinish()
                                    }
                                },
                                modifier = Modifier.testTag("onboarding_skip_button")
                            ) {
                                Text("Explore first")
                            }
                            Spacer(Modifier.weight(1f))
                            Button(
                                onClick = {
                                    scope.launch {
                                        if (displayName.isNotBlank()) {
                                            container.preferencesRepository.setUserDisplayName(displayName)
                                        }
                                        step = 1
                                    }
                                },
                                modifier = Modifier.testTag("onboarding_next_button")
                            ) {
                                Text("Continue")
                            }
                        }
                    }

                    1 -> {
                        Text("Connect an AI Provider", style = MaterialTheme.typography.headlineMedium)
                        Text(
                            "Bring your own API key for Groq, OpenRouter, or Google Gemini. Keys are encrypted with Android Keystore on this device.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ProviderId.entries.forEach { p ->
                                FilterChip(
                                    selected = selectedProvider == p,
                                    onClick = {
                                        selectedProvider = p
                                        errorState = null
                                    },
                                    label = { Text(p.displayName) }
                                )
                            }
                        }

                        TextButton(onClick = { openSafeExternalUrl(context, selectedProvider.keyConsoleUrl) }) {
                            Text("Get a ${selectedProvider.displayName} API key")
                        }

                        OutlinedTextField(
                            value = apiKeyInput,
                            onValueChange = { apiKeyInput = it; errorState = null },
                            label = { Text("${selectedProvider.displayName} API key") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("onboarding_api_key_input")
                        )

                        errorState?.let { err ->
                            ActionableErrorCard(
                                errorCode = err.code.name,
                                message = err.message,
                                recoveryHint = err.recoveryHint,
                                sanitizedDetails = err.sanitizedDetails
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = { step = 0 }) { Text("Back") }
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        container.preferencesRepository.setOnboardingCompleted(true)
                                        onFinish()
                                    }
                                }
                            ) { Text("Skip for now") }
                            Spacer(Modifier.weight(1f))
                            Button(
                                enabled = !isVerifying && apiKeyInput.isNotBlank(),
                                onClick = {
                                    scope.launch {
                                        isVerifying = true
                                        errorState = null
                                        when (val res = container.providerGateway.saveAndVerifyKey(selectedProvider, apiKeyInput)) {
                                            is AppResult.Success -> {
                                                selectedModel = res.value.firstOrNull()
                                                step = 2
                                            }
                                            is AppResult.Failure -> errorState = res.error
                                        }
                                        isVerifying = false
                                    }
                                },
                                modifier = Modifier.testTag("onboarding_verify_key_button")
                            ) {
                                if (isVerifying) {
                                    CircularProgressIndicator(modifier = Modifier.height(18.dp), strokeWidth = 2.dp)
                                } else {
                                    Text("Save & Verify")
                                }
                            }
                        }
                    }

                    2 -> {
                        val providerModels = models.filter { it.providerId == selectedProvider.name }
                        Text("Pick a Starting Model", style = MaterialTheme.typography.headlineMedium)
                        Text(
                            "Catalog entries are listed by the provider; you can optionally run one minimal test call (sends 'Reply with OK.', uses minimal tokens/quota).",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (providerModels.isEmpty()) {
                            SemanticBadge("Provider returned an empty chat model list.", SemanticTone.CAUTION)
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                providerModels.take(8).forEach { m ->
                                    val isSel = selectedModel?.id == m.id
                                    Card(
                                        onClick = { selectedModel = m; testResult = null; errorState = null },
                                        colors = CardDefaults.cardColors(
                                            containerColor = if (isSel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(12.dp)) {
                                            Text(m.displayName, style = MaterialTheme.typography.titleSmall)
                                            Text(m.modelId, style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }

                        selectedModel?.let { chosen ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    enabled = !isTestingModel,
                                    onClick = {
                                        scope.launch {
                                            isTestingModel = true
                                            errorState = null
                                            when (val res = container.providerGateway.testSingleModel(selectedProvider, chosen.modelId)) {
                                                is AppResult.Success -> testResult = res.value
                                                is AppResult.Failure -> errorState = res.error
                                            }
                                            isTestingModel = false
                                        }
                                    },
                                    modifier = Modifier.testTag("onboarding_test_model_button")
                                ) {
                                    Text(if (isTestingModel) "Testing..." else "Run 1 minimal test")
                                }
                                testResult?.let {
                                    SemanticBadge("Verified: ${it.sampleReply}", SemanticTone.SUCCESS)
                                }
                            }
                        }

                        errorState?.let { err ->
                            ActionableErrorCard(
                                errorCode = err.code.name,
                                message = err.message,
                                recoveryHint = err.recoveryHint,
                                sanitizedDetails = err.sanitizedDetails
                            )
                        }

                        Row(modifier = Modifier.fillMaxWidth()) {
                            TextButton(onClick = { step = 1 }) { Text("Back") }
                            Spacer(Modifier.weight(1f))
                            Button(
                                onClick = {
                                    scope.launch {
                                        selectedModel?.let {
                                            container.preferencesRepository.setDefaultModel(it.providerId, it.modelId)
                                        }
                                        container.preferencesRepository.setOnboardingCompleted(true)
                                        onFinish()
                                    }
                                },
                                modifier = Modifier.testTag("onboarding_open_chat_button")
                            ) {
                                Text("Open Chat")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DisclosureCard(icon: ImageVector, title: String, body: String) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
