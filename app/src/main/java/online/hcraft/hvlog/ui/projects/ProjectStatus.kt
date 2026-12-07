package online.hcraft.hvlog.ui.projects

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import online.hcraft.hvlog.core.contract.ProjectRecord
import online.hcraft.hvlog.ui.common.BrazilianPortuguese
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

internal val ProjectDeadlineFormat = DateTimeFormatter.ofPattern("dd/MM 'às' HH:mm", BrazilianPortuguese)
internal const val ProjectCompleteLabel = "Concluído · Pronto para montar"

internal fun ProjectRecord.remainingHours(nowMs: Long): Long? {
    if (nowMs >= endsAtMs) return null
    val remainingMs = endsAtMs - nowMs
    return (remainingMs + 3_599_999) / 3_600_000
}

@Composable
internal fun rememberProjectClock() = produceState(ZonedDateTime.now()) {
    while (true) {
        value = ZonedDateTime.now()
        delay(1_000)
    }
}
