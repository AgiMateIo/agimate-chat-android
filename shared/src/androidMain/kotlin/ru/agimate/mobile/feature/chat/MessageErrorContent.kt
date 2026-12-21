package ru.agimate.mobile.feature.chat

import ru.agimate.mobile.core.network.ServerTime
import ru.agimate.mobile.data.webchat.MessageError
import kotlin.time.Instant

/** Окно квоты, как его называет бэкенд; незнакомое значение — [OTHER]. */
enum class QuotaWindow { FIVE_HOURS, WEEK, OTHER }

/** Область квоты: общий план или персональный CAP. */
enum class QuotaScope { PLAN, CAP }

/** Ресурс, на который упёрся CAP; `null` — неизвестный/отсутствующий. */
enum class QuotaResource { LLM, TOOL }

/** Заголовок блока квоты, который экран переводит в строку. */
enum class QuotaHeadline { PLAN, CAP_MODELS, CAP_PURPOSE, CAP_TOOL, CAP_TOOLS }

/** Виды worker-ошибок; текст и подстановки выбирает UI. */
enum class WorkerErrorKind {
    STEP_LIMIT,
    MODEL_NOT_CONFIGURED,
    MODEL_UNAVAILABLE,
    MODEL_UNAVAILABLE_GENERIC,
    AUTH_FAILED,
    CALL_FAILED,
    CALL_FAILED_STATUS,
    EMPTY_RESPONSE,
    TRUNCATED,
    FILTERED,
    INTERNAL,
}

/**
 * Содержимое ошибки, которое приложение умеет отрисовать само, без серверного `text`.
 * Неизвестный код дескриптора сюда не попадает — `MessageError.content()` вернёт `null`.
 */
sealed interface MessageErrorContent {
    data class Quota(
        val window: QuotaWindow,
        val scope: QuotaScope,
        val resource: QuotaResource?,
        val purpose: String?,
        val tool: String?,
        val resetsAt: Instant?,
    ) : MessageErrorContent

    data class Worker(
        val kind: WorkerErrorKind,
        /** Непустой HTTP-статус для [WorkerErrorKind.CALL_FAILED_STATUS]. */
        val httpStatus: String? = null,
    ) : MessageErrorContent
}

/**
 * Заголовок квоты. CAP с неизвестным ресурсом сохраняет примечание CAP (`scope == CAP`),
 * но заголовок падает в плановый — как в вебе.
 */
val MessageErrorContent.Quota.headline: QuotaHeadline
    get() = when {
        scope != QuotaScope.CAP || resource == null -> QuotaHeadline.PLAN
        resource == QuotaResource.LLM ->
            if (purpose != null) QuotaHeadline.CAP_PURPOSE else QuotaHeadline.CAP_MODELS
        resource == QuotaResource.TOOL ->
            if (tool != null) QuotaHeadline.CAP_TOOL else QuotaHeadline.CAP_TOOLS
        else -> QuotaHeadline.PLAN
    }

private const val QUOTA_EXCEEDED = "plan.quota_exceeded"

private val WORKER_CODES = setOf(
    "agent.step_limit_exceeded",
    "llm.model_unavailable",
    "llm.auth_failed",
    "llm.call_failed",
    "llm.empty_response",
    "llm.response_truncated",
    "llm.response_filtered",
    "internal.error",
)

/** Разбирает дескриптор ошибки; `null` — код неизвестен, показываем серверный `text`. */
fun MessageError.content(): MessageErrorContent? = when {
    code == QUOTA_EXCEEDED -> quotaContent(params)
    code in WORKER_CODES -> workerContent(code, params)
    else -> null
}

private fun quotaContent(params: Map<String, String>): MessageErrorContent.Quota {
    val scope = if (params.nonBlank("scope") == "CAP") QuotaScope.CAP else QuotaScope.PLAN
    val resource = when (params.nonBlank("resource")) {
        "LLM" -> QuotaResource.LLM
        "TOOL" -> QuotaResource.TOOL
        else -> null
    }
    val window = when (params.nonBlank("window")) {
        "FIVE_HOURS" -> QuotaWindow.FIVE_HOURS
        "WEEK" -> QuotaWindow.WEEK
        else -> QuotaWindow.OTHER
    }
    val purpose = params.nonBlank("purpose")
    val connectorCode = params.nonBlank("connectorCode")
    val toolName = params.nonBlank("toolName")
    val tool = if (connectorCode != null && toolName != null) {
        "$connectorCode.$toolName"
    } else {
        null
    }
    val resetsAt = params.nonBlank("resetsAt")?.let { raw ->
        runCatching { ServerTime.parse(raw) }.getOrNull()
    }
    return MessageErrorContent.Quota(
        window = window,
        scope = scope,
        resource = resource,
        purpose = purpose,
        tool = tool,
        resetsAt = resetsAt,
    )
}

private fun workerContent(
    code: String,
    params: Map<String, String>,
): MessageErrorContent.Worker = when (code) {
    "agent.step_limit_exceeded" ->
        MessageErrorContent.Worker(WorkerErrorKind.STEP_LIMIT)
    "llm.model_unavailable" -> MessageErrorContent.Worker(
        when (params.nonBlank("reason")) {
            "not_configured" -> WorkerErrorKind.MODEL_NOT_CONFIGURED
            "unavailable" -> WorkerErrorKind.MODEL_UNAVAILABLE
            else -> WorkerErrorKind.MODEL_UNAVAILABLE_GENERIC
        },
    )
    "llm.auth_failed" ->
        MessageErrorContent.Worker(WorkerErrorKind.AUTH_FAILED)
    "llm.call_failed" -> {
        val status = params.nonBlank("httpStatus")
        if (status != null) {
            MessageErrorContent.Worker(WorkerErrorKind.CALL_FAILED_STATUS, status)
        } else {
            MessageErrorContent.Worker(WorkerErrorKind.CALL_FAILED)
        }
    }
    "llm.empty_response" ->
        MessageErrorContent.Worker(WorkerErrorKind.EMPTY_RESPONSE)
    "llm.response_truncated" ->
        MessageErrorContent.Worker(WorkerErrorKind.TRUNCATED)
    "llm.response_filtered" ->
        MessageErrorContent.Worker(WorkerErrorKind.FILTERED)
    else ->
        MessageErrorContent.Worker(WorkerErrorKind.INTERNAL)
}

/** Пустые и пробельные строки параметров трактуем как отсутствие. */
private fun Map<String, String>.nonBlank(key: String): String? =
    this[key]?.takeUnless { it.isBlank() }
