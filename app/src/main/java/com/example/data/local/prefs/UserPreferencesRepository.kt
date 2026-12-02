package com.example.data.local.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.local.db.MissedRunPolicy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class ThemeMode { SYSTEM, DARK, LIGHT }
enum class AccentFamily { TEAL, BLUE, VIOLET }
enum class EffortMode(
    val label: String,
    val maxToolSteps: Int,
    val maxOutputTokens: Int,
    val description: String,
) {
    QUICK("Quick", maxToolSteps = 2, maxOutputTokens = 2048, description = "Up to 2 tool calls, faster & lower quota"),
    BALANCED("Balanced", maxToolSteps = 5, maxOutputTokens = 4096, description = "Up to 5 tool calls, standard depth"),
    DEEP("Deep", maxToolSteps = 10, maxOutputTokens = 8192, description = "Up to 10 tool calls, higher cost & latency")
}

enum class SearchProviderType(val label: String) {
    NONE("Direct URL reading only"),
    GEMINI_GROUNDING("Gemini Google Search grounding"),
    TAVILY("Tavily Search API"),
    BRAVE("Brave Search API")
}

data class UserPreferences(
    val onboardingCompleted: Boolean = false,
    val userDisplayName: String = "",
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val accentFamily: AccentFamily = AccentFamily.TEAL,
    val textScale: Float = 1.0f,
    val reducedMotion: Boolean = false,
    val hapticsEnabled: Boolean = true,
    val defaultProviderId: String? = null,
    val defaultModelId: String? = null,
    val defaultEffort: EffortMode = EffortMode.BALANCED,
    val memoryRetrievalEnabled: Boolean = true,
    val memorySuggestionsEnabled: Boolean = true,
    val searchProviderType: SearchProviderType = SearchProviderType.NONE,
    val defaultMissedRunPolicy: MissedRunPolicy = MissedRunPolicy.ASK,
    val appDailyBudgetUsd: Double? = null,
    val appMonthlyTokenBudget: Long? = null,
)

private val Context.cairnPrefsDataStore: DataStore<Preferences> by preferencesDataStore(name = "cairn_user_prefs")

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val USER_DISPLAY_NAME = stringPreferencesKey("user_display_name")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val ACCENT_FAMILY = stringPreferencesKey("accent_family")
        val TEXT_SCALE = floatPreferencesKey("text_scale")
        val REDUCED_MOTION = booleanPreferencesKey("reduced_motion")
        val HAPTICS_ENABLED = booleanPreferencesKey("haptics_enabled")
        val DEFAULT_PROVIDER_ID = stringPreferencesKey("default_provider_id")
        val DEFAULT_MODEL_ID = stringPreferencesKey("default_model_id")
        val DEFAULT_EFFORT = stringPreferencesKey("default_effort")
        val MEMORY_RETRIEVAL = booleanPreferencesKey("memory_retrieval")
        val MEMORY_SUGGESTIONS = booleanPreferencesKey("memory_suggestions")
        val SEARCH_PROVIDER = stringPreferencesKey("search_provider")
        val DEFAULT_MISSED_RUN_POLICY = stringPreferencesKey("default_missed_run_policy")
        val APP_DAILY_BUDGET_USD = doublePreferencesKey("app_daily_budget_usd")
        val APP_MONTHLY_TOKEN_BUDGET = longPreferencesKey("app_monthly_token_budget")
    }

    val preferences: Flow<UserPreferences> = context.cairnPrefsDataStore.data.map { prefs ->
        UserPreferences(
            onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false,
            userDisplayName = prefs[Keys.USER_DISPLAY_NAME] ?: "",
            themeMode = prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
            accentFamily = prefs[Keys.ACCENT_FAMILY]?.let { runCatching { AccentFamily.valueOf(it) }.getOrNull() } ?: AccentFamily.TEAL,
            textScale = (prefs[Keys.TEXT_SCALE] ?: 1.0f).coerceIn(0.85f, 1.4f),
            reducedMotion = prefs[Keys.REDUCED_MOTION] ?: false,
            hapticsEnabled = prefs[Keys.HAPTICS_ENABLED] ?: true,
            defaultProviderId = prefs[Keys.DEFAULT_PROVIDER_ID],
            defaultModelId = prefs[Keys.DEFAULT_MODEL_ID],
            defaultEffort = prefs[Keys.DEFAULT_EFFORT]?.let { runCatching { EffortMode.valueOf(it) }.getOrNull() } ?: EffortMode.BALANCED,
            memoryRetrievalEnabled = prefs[Keys.MEMORY_RETRIEVAL] ?: true,
            memorySuggestionsEnabled = prefs[Keys.MEMORY_SUGGESTIONS] ?: true,
            searchProviderType = prefs[Keys.SEARCH_PROVIDER]?.let { runCatching { SearchProviderType.valueOf(it) }.getOrNull() } ?: SearchProviderType.NONE,
            defaultMissedRunPolicy = prefs[Keys.DEFAULT_MISSED_RUN_POLICY]?.let { runCatching { MissedRunPolicy.valueOf(it) }.getOrNull() } ?: MissedRunPolicy.ASK,
            appDailyBudgetUsd = prefs[Keys.APP_DAILY_BUDGET_USD],
            appMonthlyTokenBudget = prefs[Keys.APP_MONTHLY_TOKEN_BUDGET],
        )
    }

    suspend fun current(): UserPreferences = preferences.first()

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.cairnPrefsDataStore.edit { it[Keys.ONBOARDING_COMPLETED] = completed }
    }

    suspend fun setUserDisplayName(name: String) {
        context.cairnPrefsDataStore.edit { it[Keys.USER_DISPLAY_NAME] = name.trim().take(64) }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.cairnPrefsDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setAccentFamily(accent: AccentFamily) {
        context.cairnPrefsDataStore.edit { it[Keys.ACCENT_FAMILY] = accent.name }
    }

    suspend fun setTextScale(scale: Float) {
        context.cairnPrefsDataStore.edit { it[Keys.TEXT_SCALE] = scale.coerceIn(0.85f, 1.4f) }
    }

    suspend fun setReducedMotion(enabled: Boolean) {
        context.cairnPrefsDataStore.edit { it[Keys.REDUCED_MOTION] = enabled }
    }

    suspend fun setHapticsEnabled(enabled: Boolean) {
        context.cairnPrefsDataStore.edit { it[Keys.HAPTICS_ENABLED] = enabled }
    }

    suspend fun setDefaultModel(providerId: String?, modelId: String?) {
        context.cairnPrefsDataStore.edit {
            if (providerId == null) it.remove(Keys.DEFAULT_PROVIDER_ID) else it[Keys.DEFAULT_PROVIDER_ID] = providerId
            if (modelId == null) it.remove(Keys.DEFAULT_MODEL_ID) else it[Keys.DEFAULT_MODEL_ID] = modelId
        }
    }

    suspend fun setDefaultEffort(effort: EffortMode) {
        context.cairnPrefsDataStore.edit { it[Keys.DEFAULT_EFFORT] = effort.name }
    }

    suspend fun setMemoryRetrievalEnabled(enabled: Boolean) {
        context.cairnPrefsDataStore.edit { it[Keys.MEMORY_RETRIEVAL] = enabled }
    }

    suspend fun setMemorySuggestionsEnabled(enabled: Boolean) {
        context.cairnPrefsDataStore.edit { it[Keys.MEMORY_SUGGESTIONS] = enabled }
    }

    suspend fun setSearchProviderType(type: SearchProviderType) {
        context.cairnPrefsDataStore.edit { it[Keys.SEARCH_PROVIDER] = type.name }
    }

    suspend fun setDefaultMissedRunPolicy(policy: MissedRunPolicy) {
        context.cairnPrefsDataStore.edit { it[Keys.DEFAULT_MISSED_RUN_POLICY] = policy.name }
    }

    suspend fun setBudgets(dailyUsd: Double?, monthlyTokens: Long?) {
        context.cairnPrefsDataStore.edit {
            if (dailyUsd == null || dailyUsd <= 0.0) it.remove(Keys.APP_DAILY_BUDGET_USD) else it[Keys.APP_DAILY_BUDGET_USD] = dailyUsd
            if (monthlyTokens == null || monthlyTokens <= 0L) it.remove(Keys.APP_MONTHLY_TOKEN_BUDGET) else it[Keys.APP_MONTHLY_TOKEN_BUDGET] = monthlyTokens
        }
    }

    suspend fun clearAll() {
        context.cairnPrefsDataStore.edit { it.clear() }
    }
}
