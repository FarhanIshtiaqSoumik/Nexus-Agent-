package com.example.ui.screens.research

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.AppContainer
import com.example.core.error.AppError
import com.example.core.error.AppResult
import com.example.core.security.SecretVault
import com.example.data.local.prefs.SearchProviderType
import com.example.data.local.prefs.UserPreferences
import com.example.data.remote.providers.SourceCitation
import com.example.data.remote.research.ExtractedWebPage
import com.example.ui.components.ActionableErrorCard
import com.example.ui.components.SemanticBadge
import com.example.ui.components.SemanticTone
import com.example.ui.components.openSafeExternalUrl
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ResearchScreen(
    container: AppContainer,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs by container.preferencesRepository.preferences.collectAsStateWithLifecycle(initialValue = UserPreferences())

    var searchKeyInput by remember { mutableStateOf("") }
    var urlInput by remember { mutableStateOf("") }
    var queryInput by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var errorState by remember { mutableStateOf<AppError?>(null) }
    var extractedPage by remember { mutableStateOf<ExtractedWebPage?>(null) }
    var searchResults by remember { mutableStateOf<List<SourceCitation>>(emptyList()) }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Research & Sources") }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Search Provider Configuration", style = MaterialTheme.typography.titleMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            SearchProviderType.entries.forEach { sp ->
                                FilterChip(
                                    selected = prefs.searchProviderType == sp,
                                    onClick = { scope.launch { container.preferencesRepository.setSearchProviderType(sp) } },
                                    label = { Text(sp.label) }
                                )
                            }
                        }
                        if (prefs.searchProviderType == SearchProviderType.TAVILY || prefs.searchProviderType == SearchProviderType.BRAVE) {
                            val slot = if (prefs.searchProviderType == SearchProviderType.TAVILY) {
                                SecretVault.SLOT_SEARCH_TAVILY_KEY
                            } else SecretVault.SLOT_SEARCH_BRAVE_KEY
                            val masked = container.secretVault.getMaskedSecret(slot)
                            Text("Saved key: $masked", style = MaterialTheme.typography.labelSmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = searchKeyInput,
                                    onValueChange = { searchKeyInput = it },
                                    label = { Text("${prefs.searchProviderType.label} Key") },
                                    visualTransformation = PasswordVisualTransformation(),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    enabled = searchKeyInput.isNotBlank(),
                                    onClick = {
                                        container.secretVault.putSecret(slot, searchKeyInput)
                                        searchKeyInput = ""
                                    }
                                ) { Text("Save") }
                            }
                        } else if (prefs.searchProviderType == SearchProviderType.NONE) {
                            Text(
                                "No search API configured. You can always read any supplied public HTTP/HTTPS URL directly.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Direct URL Reader
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Read Public URL", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = urlInput,
                                onValueChange = { urlInput = it },
                                placeholder = { Text("https://example.com/article") },
                                leadingIcon = { Icon(Icons.Outlined.Link, contentDescription = null) },
                                singleLine = true,
                                modifier = Modifier.weight(1f).testTag("research_url_input")
                            )
                            Button(
                                enabled = urlInput.isNotBlank() && !isLoading,
                                onClick = {
                                    activeJob = scope.launch {
                                        isLoading = true
                                        errorState = null
                                        when (val res = container.webPageReader.readPublicPage(urlInput)) {
                                            is AppResult.Success -> extractedPage = res.value
                                            is AppResult.Failure -> errorState = res.error
                                        }
                                        isLoading = false
                                    }
                                },
                                modifier = Modifier.testTag("research_read_url_button")
                            ) { Text("Read") }
                        }
                    }
                }

                // Web Search Query
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Run Web Search", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = queryInput,
                                onValueChange = { queryInput = it },
                                placeholder = { Text("Search query...") },
                                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                enabled = queryInput.isNotBlank() && !isLoading,
                                onClick = {
                                    activeJob = scope.launch {
                                        isLoading = true
                                        errorState = null
                                        when (val res = container.searchServiceClient.search(queryInput)) {
                                            is AppResult.Success -> searchResults = res.value.results
                                            is AppResult.Failure -> errorState = res.error
                                        }
                                        isLoading = false
                                    }
                                }
                            ) { Text("Search") }
                        }
                        if (isLoading) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text("Fetching...", style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = { activeJob?.cancel(); isLoading = false }) { Text("Cancel") }
                            }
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

                extractedPage?.let { page ->
                    val df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(page.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                OutlinedButton(onClick = { openSafeExternalUrl(context, page.finalUrl) }) {
                                    Text("Open")
                                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                                }
                            }
                            Text(page.finalUrl, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                SemanticBadge("Accessed ${df.format(Date(page.accessedAtEpochMs))}", SemanticTone.SUCCESS)
                                page.publishedDate?.let { SemanticBadge("Published: $it", SemanticTone.NEUTRAL) }
                                if (page.contentTruncated) SemanticBadge("Truncated at limit", SemanticTone.CAUTION)
                                if (page.jsWarning) SemanticBadge("May need JS", SemanticTone.CAUTION)
                            }
                            Text(
                                text = page.extractedText.take(2500),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }

                if (searchResults.isNotEmpty()) {
                    Text("Search Results (${searchResults.size})", style = MaterialTheme.typography.titleMedium)
                    searchResults.forEach { res ->
                        Card(
                            onClick = { urlInput = res.url },
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(res.title, style = MaterialTheme.typography.titleSmall)
                                Text(res.url, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                res.snippet?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                                Row {
                                    TextButton(onClick = { openSafeExternalUrl(context, res.url) }) { Text("Open in Browser") }
                                    TextButton(onClick = {
                                        urlInput = res.url
                                        scope.launch {
                                            isLoading = true
                                            when (val p = container.webPageReader.readPublicPage(res.url)) {
                                                is AppResult.Success -> extractedPage = p.value
                                                is AppResult.Failure -> errorState = p.error
                                            }
                                            isLoading = false
                                        }
                                    }) { Text("Read Page") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
