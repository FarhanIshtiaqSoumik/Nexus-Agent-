package com.example.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
sealed interface CairnRoute {
    @Serializable data object Onboarding : CairnRoute
    @Serializable data class Chat(val conversationId: String? = null) : CairnRoute
    @Serializable data class ConversationDetails(val conversationId: String) : CairnRoute
    @Serializable data object Providers : CairnRoute
    @Serializable data object Memory : CairnRoute
    @Serializable data object Connectors : CairnRoute
    @Serializable data class LocalFiles(val uriString: String? = null) : CairnRoute
    @Serializable data object Research : CairnRoute
    @Serializable data object Tasks : CairnRoute
    @Serializable data class TaskHistory(val taskId: String) : CairnRoute
    @Serializable data object Usage : CairnRoute
    @Serializable data object Activity : CairnRoute
    @Serializable data object Settings : CairnRoute
    @Serializable data object Notices : CairnRoute
}
