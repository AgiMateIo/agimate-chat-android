package ru.agimate.mobile.feature.chat

import org.jetbrains.compose.resources.StringResource
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ru.agimate.mobile.shared.generated.resources.*
import ru.agimate.mobile.core.ui.format.TimeFormat
import ru.agimate.mobile.core.ui.theme.AgiTheme
import java.util.Locale

/**
 * Локализованный текст известной ошибки. Неизвестные коды сюда не попадают — их показывает
 * серверный `text` пузыря.
 */
@Composable
fun MessageErrorBlock(
    content: MessageErrorContent,
    onOpenPlans: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (content) {
        is MessageErrorContent.Quota -> QuotaErrorBlock(content, onOpenPlans, modifier)
        is MessageErrorContent.Worker -> WorkerErrorBlock(content, modifier)
    }
}

@Composable
private fun QuotaErrorBlock(
    quota: MessageErrorContent.Quota,
    onOpenPlans: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val danger = AgiTheme.colors.danger
    val note = danger.copy(alpha = 0.80f)
    val locale = LocalConfiguration.current.locales[0]
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = quotaHeading(quota),
            style = bubbleTextStyle(),
            color = danger,
        )
        quota.resetsAt?.let { moment ->
            Text(
                text = stringResource(
                    Res.string.chat_error_quota_reset,
                    TimeFormat.resetMoment(moment, locale = locale),
                ),
                style = AgiTheme.typography.caption,
                color = note,
            )
        }
        if (quota.scope == QuotaScope.CAP) {
            Text(
                text = stringResource(Res.string.chat_error_quota_cap_note),
                style = AgiTheme.typography.caption,
                color = note,
            )
        }
        PlansAction(onClick = onOpenPlans)
    }
}

@Composable
private fun quotaHeading(quota: MessageErrorContent.Quota): String {
    val res = quotaHeadlineRes(quota.headline, quota.window)
    return when (quota.headline) {
        QuotaHeadline.CAP_PURPOSE -> stringResource(res, purposeText(quota.purpose.orEmpty()))
        QuotaHeadline.CAP_TOOL -> stringResource(res, quota.tool.orEmpty())
        else -> stringResource(res)
    }
}

/**
 * Канонические значения `purpose` — имена enum бэкенда (`CHAT`, `AUDIO_IN`, …), но строчные
 * алиасы тоже принимаем: дескриптор могут прислать старый сервер или тест.
 */
internal fun quotaPurposeRes(purpose: String?): StringResource? = when (purpose?.uppercase(Locale.ROOT)) {
    "CHAT" -> Res.string.chat_error_quota_purpose_chat
    "ROUTINE" -> Res.string.chat_error_quota_purpose_routine
    "IMAGE" -> Res.string.chat_error_quota_purpose_image
    "VISION" -> Res.string.chat_error_quota_purpose_vision
    "AUDIO_IN" -> Res.string.chat_error_quota_purpose_audio_in
    "AUDIO_OUT" -> Res.string.chat_error_quota_purpose_audio_out
    else -> null
}

@Composable
private fun purposeText(purpose: String): String {
    val res = quotaPurposeRes(purpose)
        // Незнакомый серверу ресурс показываем как пришёл: терять смысл ради словаря хуже.
        ?: return purpose
    return stringResource(res)
}

@Composable
private fun PlansAction(onClick: () -> Unit) {
    val danger = AgiTheme.colors.danger
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = Modifier
            .border(1.dp, danger.copy(alpha = 0.40f), shape)
            .clip(shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(Res.string.chat_error_quota_action),
            style = AgiTheme.typography.caption.copy(fontWeight = FontWeight.Medium),
            color = danger,
        )
    }
}

@Composable
private fun WorkerErrorBlock(
    worker: MessageErrorContent.Worker,
    modifier: Modifier = Modifier,
) {
    val res = workerRes(worker.kind)
    val text = if (worker.kind == WorkerErrorKind.CALL_FAILED_STATUS) {
        stringResource(res, worker.httpStatus.orEmpty())
    } else {
        stringResource(res)
    }
    Text(
        text = text,
        modifier = modifier,
        style = bubbleTextStyle(),
        color = AgiTheme.colors.danger,
    )
}

private fun quotaHeadlineRes(headline: QuotaHeadline, window: QuotaWindow): StringResource = when (headline) {
    QuotaHeadline.PLAN -> when (window) {
        QuotaWindow.FIVE_HOURS -> Res.string.chat_error_quota_plan_five_hours
        QuotaWindow.WEEK -> Res.string.chat_error_quota_plan_week
        QuotaWindow.OTHER -> Res.string.chat_error_quota_plan_other
    }
    QuotaHeadline.CAP_MODELS -> when (window) {
        QuotaWindow.FIVE_HOURS -> Res.string.chat_error_quota_cap_models_five_hours
        QuotaWindow.WEEK -> Res.string.chat_error_quota_cap_models_week
        QuotaWindow.OTHER -> Res.string.chat_error_quota_cap_models_other
    }
    QuotaHeadline.CAP_PURPOSE -> when (window) {
        QuotaWindow.FIVE_HOURS -> Res.string.chat_error_quota_cap_purpose_five_hours
        QuotaWindow.WEEK -> Res.string.chat_error_quota_cap_purpose_week
        QuotaWindow.OTHER -> Res.string.chat_error_quota_cap_purpose_other
    }
    QuotaHeadline.CAP_TOOL -> when (window) {
        QuotaWindow.FIVE_HOURS -> Res.string.chat_error_quota_cap_tool_five_hours
        QuotaWindow.WEEK -> Res.string.chat_error_quota_cap_tool_week
        QuotaWindow.OTHER -> Res.string.chat_error_quota_cap_tool_other
    }
    QuotaHeadline.CAP_TOOLS -> when (window) {
        QuotaWindow.FIVE_HOURS -> Res.string.chat_error_quota_cap_tools_five_hours
        QuotaWindow.WEEK -> Res.string.chat_error_quota_cap_tools_week
        QuotaWindow.OTHER -> Res.string.chat_error_quota_cap_tools_other
    }
}

private fun workerRes(kind: WorkerErrorKind): StringResource = when (kind) {
    WorkerErrorKind.STEP_LIMIT -> Res.string.chat_error_step_limit
    WorkerErrorKind.MODEL_NOT_CONFIGURED -> Res.string.chat_error_model_not_configured
    WorkerErrorKind.MODEL_UNAVAILABLE -> Res.string.chat_error_model_unavailable
    WorkerErrorKind.MODEL_UNAVAILABLE_GENERIC -> Res.string.chat_error_model_unavailable_generic
    WorkerErrorKind.AUTH_FAILED -> Res.string.chat_error_auth_failed
    WorkerErrorKind.CALL_FAILED -> Res.string.chat_error_call_failed
    WorkerErrorKind.CALL_FAILED_STATUS -> Res.string.chat_error_call_failed_status
    WorkerErrorKind.EMPTY_RESPONSE -> Res.string.chat_error_empty_response
    WorkerErrorKind.TRUNCATED -> Res.string.chat_error_response_truncated
    WorkerErrorKind.FILTERED -> Res.string.chat_error_response_filtered
    WorkerErrorKind.INTERNAL -> Res.string.chat_error_internal
}
