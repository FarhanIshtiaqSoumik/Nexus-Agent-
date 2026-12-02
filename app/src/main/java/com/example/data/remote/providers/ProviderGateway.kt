package com.example.data.remote.providers

import com.example.core.error.AppError
import com.example.core.error.AppErrorCode
import com.example.core.error.AppResult
import com.example.core.security.SecretVault
import com.example.core.util.ConnectivityChecker
import com.example.data.local.db.ModelVerificationStatus
import com.example.data.local.db.ProviderId
import com.example.data.local.db.ProviderModelDao
import com.example.data.local.db.ProviderModelEntity
import com.example.data.local.db.ProviderStatusDao
import com.example.data.local.db.ProviderStatusEntity
import kotlinx.coroutines.flow.Flow

class ProviderGateway(
    private val secretVault: SecretVault,
    private val modelDao: ProviderModelDao,
    private val statusDao: ProviderStatusDao,
    private val connectivityChecker: ConnectivityChecker,
    private val adapters: Map<ProviderId, AiProviderAdapter>,
) {
    fun observeStatuses(): Flow<List<ProviderStatusEntity>> = statusDao.observeAll()
    fun observeAllModels(): Flow<List<ProviderModelEntity>> = modelDao.observeAllModels()

    fun slotFor(providerId: ProviderId): String = when (providerId) {
        ProviderId.GROQ -> SecretVault.SLOT_GROQ_KEY
        ProviderId.OPENROUTER -> SecretVault.SLOT_OPENROUTER_KEY
        ProviderId.GEMINI -> SecretVault.SLOT_GEMINI_KEY
    }

    fun hasKey(providerId: ProviderId): Boolean = secretVault.hasSecret(slotFor(providerId))
    fun getMaskedKey(providerId: ProviderId): String = secretVault.getMaskedSecret(slotFor(providerId))

    suspend fun saveAndVerifyKey(providerId: ProviderId, rawKey: String): AppResult<List<ProviderModelEntity>> {
        val clean = rawKey.trim()
        if (clean.isEmpty()) {
            return AppResult.Failure(
                AppError.from(AppErrorCode.PROVIDER_KEY_INVALID, overrideMessage = "API key cannot be empty.")
            )
        }
        secretVault.putSecret(slotFor(providerId), clean)
        return refreshCatalog(providerId)
    }

    suspend fun deleteKey(providerId: ProviderId) {
        secretVault.deleteSecret(slotFor(providerId))
        modelDao.deleteAllForProvider(providerId.name)
        statusDao.upsert(
            ProviderStatusEntity(
                providerId = providerId.name,
                isConnected = false,
                lastVerifiedAt = null,
                catalogLastRefreshedAt = null,
                lastErrorCode = null,
                lastErrorMessage = null
            )
        )
    }

    suspend fun refreshCatalog(providerId: ProviderId): AppResult<List<ProviderModelEntity>> {
        val key = secretVault.getSecret(slotFor(providerId))
            ?: return AppResult.Failure(
                AppError.from(
                    AppErrorCode.PROVIDER_KEY_INVALID,
                    overrideMessage = "No ${providerId.displayName} API key saved."
                )
            )

        if (!connectivityChecker.isCurrentlyOnline()) {
            val offlineErr = AppError.from(AppErrorCode.NET_OFFLINE)
            statusDao.upsert(
                (statusDao.get(providerId.name) ?: ProviderStatusEntity(providerId.name)).copy(
                    lastErrorCode = offlineErr.code.name,
                    lastErrorMessage = offlineErr.message
                )
            )
            return AppResult.Failure(offlineErr)
        }

        val adapter = adapters[providerId]
            ?: return AppResult.Failure(AppError.from(AppErrorCode.UNKNOWN_ERROR))

        return when (val result = adapter.fetchModels(key)) {
            is AppResult.Success -> {
                val now = System.currentTimeMillis()
                val existingById = modelDao.getModelsForProvider(providerId.name).associateBy { it.modelId }
                val merged = result.value.map { incoming ->
                    val prev = existingById[incoming.modelId]
                    if (prev != null) {
                        incoming.copy(
                            status = prev.status,
                            lastVerifiedAt = prev.lastVerifiedAt,
                            testErrorReason = prev.testErrorReason,
                            isFavorite = prev.isFavorite
                        )
                    } else {
                        incoming
                    }
                }
                modelDao.clearDiscoveredForProvider(providerId.name)
                modelDao.upsertAll(merged)
                statusDao.upsert(
                    ProviderStatusEntity(
                        providerId = providerId.name,
                        isConnected = true,
                        lastVerifiedAt = now,
                        catalogLastRefreshedAt = now,
                        lastErrorCode = null,
                        lastErrorMessage = null
                    )
                )
                AppResult.Success(merged)
            }
            is AppResult.Failure -> {
                val err = result.error
                val existingStatus = statusDao.get(providerId.name)
                val isKeyRejected = err.code == AppErrorCode.PROVIDER_KEY_INVALID
                statusDao.upsert(
                    ProviderStatusEntity(
                        providerId = providerId.name,
                        isConnected = if (isKeyRejected) false else (existingStatus?.isConnected ?: false),
                        lastVerifiedAt = existingStatus?.lastVerifiedAt,
                        catalogLastRefreshedAt = existingStatus?.catalogLastRefreshedAt,
                        lastErrorCode = err.code.name,
                        lastErrorMessage = err.message
                    )
                )
                AppResult.Failure(err)
            }
        }
    }

    suspend fun testSingleModel(providerId: ProviderId, modelId: String): AppResult<ModelTestResult> {
        val cleanId = modelId.trim()
        if (cleanId.isEmpty()) {
            return AppResult.Failure(
                AppError.from(AppErrorCode.PROVIDER_MODEL_UNAVAILABLE, overrideMessage = "Model ID cannot be empty.")
            )
        }
        val existingModel = modelDao.getModel(providerId.name, cleanId)
            ?: ProviderModelEntity(
                id = "${providerId.name}::$cleanId",
                providerId = providerId.name,
                modelId = cleanId,
                displayName = cleanId,
                status = ModelVerificationStatus.UNKNOWN.name,
                isManual = true,
                fetchedAt = System.currentTimeMillis()
            )

        val key = secretVault.getSecret(slotFor(providerId))
        if (key.isNullOrBlank()) {
            val err = AppError.from(
                AppErrorCode.PROVIDER_KEY_INVALID,
                overrideMessage = "No ${providerId.displayName} API key saved. Add a key in Providers first."
            )
            modelDao.upsert(
                existingModel.copy(
                    status = ModelVerificationStatus.TEST_FAILED.name,
                    lastVerifiedAt = System.currentTimeMillis(),
                    testErrorReason = err.message
                )
            )
            return AppResult.Failure(err)
        }
        if (!connectivityChecker.isCurrentlyOnline()) {
            val err = AppError.from(AppErrorCode.NET_OFFLINE)
            modelDao.upsert(
                existingModel.copy(
                    status = ModelVerificationStatus.TEST_FAILED.name,
                    lastVerifiedAt = System.currentTimeMillis(),
                    testErrorReason = err.message
                )
            )
            return AppResult.Failure(err)
        }
        val adapter = adapters[providerId]
            ?: return AppResult.Failure(AppError.from(AppErrorCode.UNKNOWN_ERROR))

        return when (val res = adapter.testModel(key, cleanId)) {
            is AppResult.Success -> {
                modelDao.upsert(
                    existingModel.copy(
                        status = ModelVerificationStatus.TESTED_OK.name,
                        lastVerifiedAt = res.value.verifiedAtEpochMs,
                        testErrorReason = null
                    )
                )
                res
            }
            is AppResult.Failure -> {
                modelDao.upsert(
                    existingModel.copy(
                        status = ModelVerificationStatus.TEST_FAILED.name,
                        lastVerifiedAt = System.currentTimeMillis(),
                        testErrorReason = res.error.message
                    )
                )
                res
            }
        }
    }

    suspend fun addManualModel(providerId: ProviderId, modelId: String): ProviderModelEntity? {
        val cleanId = modelId.trim()
        if (cleanId.isEmpty()) return null
        val existing = modelDao.getModel(providerId.name, cleanId)
        if (existing != null) return existing
        val entity = ProviderModelEntity(
            id = "${providerId.name}::$cleanId",
            providerId = providerId.name,
            modelId = cleanId,
            displayName = cleanId,
            status = ModelVerificationStatus.UNKNOWN.name,
            isManual = true,
            fetchedAt = System.currentTimeMillis()
        )
        modelDao.upsert(entity)
        return entity
    }

    suspend fun deleteModel(modelId: String) {
        modelDao.deleteById(modelId)
    }

    suspend fun toggleFavorite(model: ProviderModelEntity) {
        modelDao.setFavorite(model.id, !model.isFavorite)
    }

    suspend fun fetchQuota(providerId: ProviderId): AppResult<ProviderQuotaInfo?> {
        val key = secretVault.getSecret(slotFor(providerId))
            ?: return AppResult.Failure(AppError.from(AppErrorCode.PROVIDER_KEY_INVALID))
        if (!connectivityChecker.isCurrentlyOnline()) {
            return AppResult.Failure(AppError.from(AppErrorCode.NET_OFFLINE))
        }
        val adapter = adapters[providerId]
            ?: return AppResult.Failure(AppError.from(AppErrorCode.UNKNOWN_ERROR))
        return adapter.fetchQuota(key)
    }

    fun streamChat(
        providerId: ProviderId,
        modelId: String,
        messages: List<InternalChatMessage>,
        tools: List<AgentToolDefinition>,
        effortMode: com.example.data.local.prefs.EffortMode,
        enableGeminiGrounding: Boolean,
    ): Flow<ProviderStreamEvent> {
        val key = secretVault.getSecret(slotFor(providerId))
        if (key.isNullOrBlank()) {
            return kotlinx.coroutines.flow.flowOf(
                ProviderStreamEvent.Failed(AppError.from(AppErrorCode.PROVIDER_KEY_INVALID))
            )
        }
        val adapter = adapters[providerId]
            ?: return kotlinx.coroutines.flow.flowOf(
                ProviderStreamEvent.Failed(AppError.from(AppErrorCode.UNKNOWN_ERROR))
            )
        return adapter.streamChat(
            ProviderChatRequest(
                providerId = providerId,
                modelId = modelId,
                apiKey = key,
                messages = messages,
                tools = tools,
                effortMode = effortMode,
                enableGeminiGrounding = enableGeminiGrounding
            )
        )
    }
}
