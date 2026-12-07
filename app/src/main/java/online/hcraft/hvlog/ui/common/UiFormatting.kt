package online.hcraft.hvlog.ui.common

import online.hcraft.hvlog.core.contract.ClipRecord
import online.hcraft.hvlog.core.contract.PeriodKind
import online.hcraft.hvlog.core.contract.TimestampFormat
import online.hcraft.hvlog.core.contract.TimestampStyle
import online.hcraft.hvlog.core.contract.WidgetPeriod
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val BrazilianPortuguese = Locale.forLanguageTag("pt-BR")
internal val ClockFormat = DateTimeFormatter.ofPattern("HH:mm", BrazilianPortuguese)
internal const val DayMs = 86_400_000L

internal fun hours24(now: ZonedDateTime = ZonedDateTime.now()): PeriodKind.Hours24 =
    PeriodKind.Hours24(now.toInstant().toEpochMilli(), now.offset.totalSeconds)

internal fun durationLabel(durationMs: Long): String {
    val seconds = durationMs.coerceAtLeast(0) / 1000
    return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
}

internal fun secondsLabel(durationMs: Long): String {
    if (durationMs % 1000 == 0L) return "${durationMs / 1000}s"
    return String.format(BrazilianPortuguese, "%.1fs", durationMs / 1000.0)
}

internal fun clipCountLabel(count: Int) = if (count == 1) "1 clipe" else "$count clipes"

internal fun ClipRecord.clockLabel(): String =
    Instant.ofEpochMilli(recordedAtMs).atOffset(ZoneOffset.ofTotalSeconds(utcOffsetSeconds))
        .format(ClockFormat)

internal fun PeriodKind.CalendarMonth.yearMonth(): YearMonth = YearMonth.of(year, month)

internal fun PeriodKind.title(): String = when (this) {
    is PeriodKind.Hours24 -> "Últimas 24h"
    is PeriodKind.Hours48 -> "Últimas 48h"
    is PeriodKind.CalendarMonth -> yearMonth()
        .format(DateTimeFormatter.ofPattern("MMMM uuuu", BrazilianPortuguese))
        .replaceFirstChar { it.titlecase(BrazilianPortuguese) }
    is PeriodKind.CustomRange -> "Período personalizado"
    is PeriodKind.Project -> "Projeto"
}

internal fun PeriodKind.exportRange(): LongRange = when (this) {
    is PeriodKind.Hours24 -> (anchorMs - DayMs)..anchorMs
    is PeriodKind.Hours48 -> (anchorMs - 2 * DayMs)..anchorMs
    is PeriodKind.CalendarMonth -> {
        val offset = ZoneOffset.ofTotalSeconds(utcOffsetSeconds)
        val start = yearMonth().atDay(1).atStartOfDay().toInstant(offset).toEpochMilli()
        val end = yearMonth().plusMonths(1).atDay(1).atStartOfDay().toInstant(offset).toEpochMilli() - 1
        start..end
    }
    is PeriodKind.CustomRange -> startMs..endMs
    is PeriodKind.Project -> 0L..System.currentTimeMillis()
}

internal fun YearMonth.period(zone: ZoneId): PeriodKind.CalendarMonth =
    PeriodKind.CalendarMonth(year, monthValue, atDay(1).atStartOfDay(zone).offset.totalSeconds)

internal fun TimestampFormat.label(): String = when (this) {
    TimestampFormat.HM_COLON -> "HH:mm"
    TimestampFormat.HM_DOT -> "HH.mm"
    TimestampFormat.DATE_AND_TIME -> "dd/MM · HH:mm"
}

internal fun TimestampStyle.label(): String = when (this) {
    TimestampStyle.CENTER_CLEAN -> "Centro"
    TimestampStyle.BOTTOM_LEFT_MINIMAL -> "Canto"
    TimestampStyle.PILL_BADGE -> "Badge"
    TimestampStyle.HIDDEN -> "Oculto"
}

internal fun WidgetPeriod.label(): String = when (this) {
    WidgetPeriod.HOURS_24 -> "24h"
    WidgetPeriod.HOURS_48 -> "48h"
    WidgetPeriod.MONTH -> "Mês"
}
