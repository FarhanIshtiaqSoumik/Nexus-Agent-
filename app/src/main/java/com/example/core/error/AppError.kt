package com.example.core.error

import com.example.core.security.SecretRedactor

enum class AppErrorCode(
    val defaultMessage: String,
    val recoveryHint: String,
) {
    // General & Network
    NET_OFFLINE(
        "You're offline. Connect to the internet and try again.",
        "Check Wi-Fi or mobile data, then retry. Unsent drafts remain saved."
    ),
    NET_TIMEOUT(
        "The request took too long. It may still have reached the service.",
        "Retry safe read operations; verify uncertain external writes before retrying."
    ),
    NET_SERVICE_UNAVAILABLE(
        "The service is temporarily unavailable.",
        "Wait a moment and retry."
    ),
    NET_TLS_ERROR(
        "A secure connection could not be established.",
        "Check your network connection and device clock; do not bypass TLS checks."
    ),
    REQUEST_CANCELLED(
        "You stopped this request.",
        "Partial output is preserved and marked incomplete."
    ),
    UNKNOWN_ERROR(
        "Something went wrong. We couldn't determine the cause.",
        "Retry or inspect sanitized diagnostic details."
    ),

    // Providers, Models & Usage
    PROVIDER_KEY_INVALID(
        "The provider rejected this key. Check it or add a different one.",
        "Edit or replace the saved API key in Providers."
    ),
    PROVIDER_AUTH_UNKNOWN(
        "The provider couldn't verify this key. The reason is unclear.",
        "Retry verification or review sanitized details."
    ),
    PROVIDER_ACCESS_DENIED(
        "Your account or key doesn't have permission for this request.",
        "Check your provider account permissions and selected model."
    ),
    PROVIDER_RATE_LIMITED(
        "The provider's usage limit was reached.",
        "Wait until the retry window passes or explicitly pick another model."
    ),
    PROVIDER_BILLING_REQUIRED(
        "This request needs billing or credits, according to the provider.",
        "Open your provider dashboard to add credits. Agenty won't fall back silently."
    ),
    PROVIDER_MODEL_UNAVAILABLE(
        "This model couldn't be used right now.",
        "Retry or select a different model."
    ),
    PROVIDER_CAPABILITY_UNSUPPORTED(
        "This model doesn't support the requested feature, or support could not be confirmed.",
        "Switch to a model with verified support or proceed without that capability."
    ),
    PROVIDER_CATALOG_UNAVAILABLE(
        "We couldn't refresh the model list.",
        "Retry refreshing or use cached results with their verification date."
    ),
    PROVIDER_RESPONSE_INVALID(
        "The provider returned a response the app couldn't understand.",
        "Retry or view sanitized diagnostic details."
    ),
    CONTEXT_TOO_LARGE(
        "This conversation is too large for the selected model.",
        "Generate a compact summary, remove attachments, or pick a larger-context model."
    ),
    APP_BUDGET_REACHED(
        "This request would exceed the app's configured budget or safety threshold.",
        "Adjust your app budget in Usage or cancel this request."
    ),
    USAGE_UNAVAILABLE(
        "This provider didn't supply the requested usage or limit information.",
        "View app-recorded usage or open your provider dashboard."
    ),

    // Files & Research
    FILE_PERMISSION_EXPIRED(
        "The app no longer has access to this file.",
        "Select the file again using the Android file picker."
    ),
    FILE_NOT_FOUND(
        "The file was moved, deleted, or is unavailable.",
        "Choose another file."
    ),
    FILE_UNSUPPORTED(
        "This file type can't be edited safely in this app.",
        "Open a plain-text or Markdown file (.txt, .md)."
    ),
    FILE_TOO_LARGE(
        "This file is too large to process safely.",
        "Choose a smaller file under the safety limit."
    ),
    FILE_CONFLICT(
        "The file changed since it was opened.",
        "Reload the latest version, save a copy, or confirm overwrite."
    ),
    FILE_READ_ONLY(
        "The file can be read but not saved.",
        "Use Save a Copy to write to a writable location."
    ),
    FILE_SAVE_FAILED(
        "The changes weren't confirmed saved.",
        "Retry safely or save a copy."
    ),
    WEB_SEARCH_NOT_CONFIGURED(
        "Web search isn't set up. You can still provide a public link to read.",
        "Enable Gemini Grounding or add a Search API key in Research / Settings."
    ),
    WEB_SEARCH_FAILED(
        "Search couldn't be completed.",
        "Retry or provide direct public URLs."
    ),
    WEB_PAGE_BLOCKED(
        "This page doesn't allow access or needs a sign-in.",
        "Open it in your browser or provide another public source."
    ),
    WEB_PAGE_UNREADABLE(
        "We couldn't extract enough text from this page.",
        "Open the page in a browser (it may require JavaScript) or pick another source."
    ),
    WEB_UNSAFE_ADDRESS(
        "This address can't be opened by the research tool.",
        "Provide a public http:// or https:// URL (local/private addresses are blocked)."
    ),
    WEB_SOURCE_UNVERIFIED(
        "We couldn't verify this claim from the available sources.",
        "Review retrieved sources; Agenty will not invent facts."
    ),

    // Connectors, Approvals & Tasks
    CONNECTOR_NOT_CONNECTED(
        "Connect this service before using it.",
        "Open Connectors to authorize access."
    ),
    CONNECTOR_CONFIG_MISSING(
        "This service isn't configured correctly for this app.",
        "Add a valid Google OAuth Client ID in Connector Setup."
    ),
    CONNECTOR_AUTH_EXPIRED(
        "Your connection expired.",
        "Reconnect your account in Connectors."
    ),
    CONNECTOR_PERMISSION_DENIED(
        "The service didn't grant access to this action or item.",
        "Review granted permissions or select a different item."
    ),
    CONNECTOR_SCOPE_RESTRICTED(
        "Google approval or additional authorization is required for this access.",
        "Review Google OAuth setup and test-user/verification status."
    ),
    CONNECTOR_ITEM_NOT_FOUND(
        "This item was moved, deleted, or is inaccessible.",
        "Refresh or select another item."
    ),
    CONNECTOR_WRITE_CONFLICT(
        "The item changed before the edit was applied.",
        "Reload the current version and review the proposed diff."
    ),
    CONNECTOR_WRITE_UNKNOWN(
        "We couldn't confirm whether the action completed.",
        "Check the service directly before retrying so nothing is duplicated."
    ),
    APPROVAL_REQUIRED(
        "Review and approve this action before it runs.",
        "Inspect the proposed content and choose Approve, Edit, or Cancel."
    ),
    APPROVAL_REJECTED(
        "This action was not approved, so nothing was changed.",
        "Revise your request or cancel."
    ),
    APPROVAL_EXPIRED(
        "The approval expired before the action could run.",
        "Review and approve the action again."
    ),
    TASK_TIME_AMBIGUOUS(
        "We need a date, time, or time zone to schedule this.",
        "Specify an explicit time and timezone."
    ),
    TASK_PERMISSION_REVOKED(
        "The scheduled task no longer has the access it needs.",
        "Reconnect the required service and review task authorization."
    ),
    TASK_DELAYED(
        "Android delayed this task. It may run later according to your settings.",
        "Review missed-run policy or run now manually."
    ),
    TASK_MISSED(
        "This task didn't run at the scheduled time.",
        "Choose whether to run now or skip according to your missed-run policy."
    ),
    TASK_FAILED(
        "The task ran but couldn't finish.",
        "Review sanitized run details and retry safely."
    ),
    TASK_RESULT_UNKNOWN(
        "We couldn't confirm whether the external action completed.",
        "Reconcile with the external service before retrying."
    ),
    MEMORY_SAVE_FAILED(
        "We couldn't save this memory.",
        "Retry saving; Agenty won't mark it saved without confirmation."
    )
}

data class AppError(
    val code: AppErrorCode,
    val message: String = code.defaultMessage,
    val recoveryHint: String = code.recoveryHint,
    val httpStatus: Int? = null,
    val retryAfterSeconds: Long? = null,
    val sanitizedDetails: String? = null,
) {
    companion object {
        fun from(
            code: AppErrorCode,
            overrideMessage: String? = null,
            overrideRecovery: String? = null,
            httpStatus: Int? = null,
            retryAfterSeconds: Long? = null,
            rawDetails: String? = null,
        ): AppError = AppError(
            code = code,
            message = overrideMessage ?: code.defaultMessage,
            recoveryHint = overrideRecovery ?: code.recoveryHint,
            httpStatus = httpStatus,
            retryAfterSeconds = retryAfterSeconds,
            sanitizedDetails = rawDetails?.let { SecretRedactor.redact(it).take(600) }
        )
    }
}

sealed interface AppResult<out T> {
    data class Success<T>(val value: T) : AppResult<T>
    data class Failure(val error: AppError) : AppResult<Nothing>

    val isSuccess: Boolean get() = this is Success
    fun getOrNull(): T? = (this as? Success)?.value
    fun errorOrNull(): AppError? = (this as? Failure)?.error
}
