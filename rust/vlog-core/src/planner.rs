use std::collections::{HashMap, HashSet};

use chrono::{DateTime, Datelike, FixedOffset, NaiveDate, TimeZone, Timelike, Utc};

use crate::{
    ClipRecord, CoreError, HourBucket, PeriodKind, RenderPlan, RenderPlanRequest, RenderSegment,
    TimestampFormat, TimestampStyle, TwentyFourHourRing, VlogEngine, WidgetPeriod, WidgetSnapshot,
    compute_landscape_crop,
};

const DAY_MS: i64 = 86_400_000;

fn fixed_offset(seconds: i32) -> Result<FixedOffset, CoreError> {
    FixedOffset::east_opt(seconds)
        .ok_or_else(|| CoreError::InvalidArgument("UTC offset must be less than 24 hours".into()))
}

pub(crate) fn local_datetime(ms: i64, seconds: i32) -> Result<DateTime<FixedOffset>, CoreError> {
    let offset = fixed_offset(seconds)?;
    let utc = DateTime::from_timestamp_millis(ms)
        .ok_or_else(|| CoreError::InvalidArgument("timestamp is out of range".into()))?;
    utc.naive_utc()
        .checked_add_offset(offset)
        .ok_or_else(|| CoreError::InvalidArgument("local timestamp is out of range".into()))?;
    Ok(utc.with_timezone(&offset))
}

fn date_start(date: Option<NaiveDate>, offset: FixedOffset) -> Result<i64, CoreError> {
    date.and_then(|date| date.and_hms_opt(0, 0, 0))
        .and_then(|midnight| offset.from_local_datetime(&midnight).single())
        .map(|date_time| date_time.with_timezone(&Utc).timestamp_millis())
        .ok_or_else(|| CoreError::InvalidArgument("calendar date is out of range".into()))
}

pub(crate) fn period_bounds(period: PeriodKind) -> Result<(i64, i64), CoreError> {
    match period {
        PeriodKind::Hours24 {
            anchor_ms,
            utc_offset_seconds,
        }
        | PeriodKind::Hours48 {
            anchor_ms,
            utc_offset_seconds,
        } => {
            fixed_offset(utc_offset_seconds)?;
            let span = if matches!(period, PeriodKind::Hours24 { .. }) {
                DAY_MS
            } else {
                2 * DAY_MS
            };
            let start = anchor_ms
                .checked_sub(span)
                .ok_or_else(|| CoreError::InvalidArgument("period start is out of range".into()))?;
            Ok((start, anchor_ms))
        }
        PeriodKind::CalendarMonth {
            year,
            month,
            utc_offset_seconds,
        } => {
            let offset = fixed_offset(utc_offset_seconds)?;
            let start = date_start(NaiveDate::from_ymd_opt(year, month, 1), offset)?;
            let next_month = if month == 12 {
                NaiveDate::from_ymd_opt(year + 1, 1, 1)
            } else {
                NaiveDate::from_ymd_opt(year, month + 1, 1)
            };
            Ok((start, date_start(next_month, offset)? - 1))
        }
        PeriodKind::CustomRange {
            start_ms,
            end_ms,
            utc_offset_seconds,
        } => {
            fixed_offset(utc_offset_seconds)?;
            if start_ms > end_ms {
                return Err(CoreError::InvalidArgument(
                    "startMs must not exceed endMs".into(),
                ));
            }
            Ok((start_ms, end_ms))
        }
    }
}

impl VlogEngine {
    /// Builds a render plan for the supplied period and rendering preferences.
    ///
    /// # Errors
    ///
    /// Returns an error for an invalid period, invalid clip metadata, or a database failure.
    pub fn build_render_plan(&self, request: &RenderPlanRequest) -> Result<RenderPlan, CoreError> {
        let (start, end) = period_bounds(request.period)?;
        let mut clips = self.clips_between(start, end, false)?;
        let excluded: HashSet<&str> = request
            .excluded_clip_ids
            .iter()
            .map(String::as_str)
            .collect();
        clips.retain(|clip| !excluded.contains(clip.id.as_str()));
        if let Some(ordered_ids) = &request.ordered_clip_ids {
            let mut positions = HashMap::with_capacity(ordered_ids.len());
            for (index, id) in ordered_ids.iter().enumerate() {
                positions.entry(id.as_str()).or_insert(index);
            }
            clips.sort_by_key(|clip| {
                positions
                    .get(clip.id.as_str())
                    .copied()
                    .unwrap_or(usize::MAX)
            });
        }

        let show_timestamp =
            request.show_timestamp && request.timestamp_style != TimestampStyle::Hidden;
        let local_times = if show_timestamp {
            clips
                .iter()
                .map(clip_datetime)
                .collect::<Result<Vec<_>, _>>()?
        } else {
            Vec::new()
        };
        let add_dates = show_timestamp
            && request.show_date_on_day_change
            && request.timestamp_format != TimestampFormat::DateAndTime
            && local_times.first().is_some_and(|first| {
                local_times
                    .iter()
                    .any(|time| time.date_naive() != first.date_naive())
            });
        let mut seen_dates = HashSet::new();
        let mut segments = Vec::with_capacity(clips.len());
        let mut total_duration_ms = 0_i64;
        for (index, clip) in clips.into_iter().enumerate() {
            let timestamp_text = local_times.get(index).map_or_else(String::new, |time| {
                let prefix_date = add_dates && seen_dates.insert(time.date_naive());
                format_timestamp(time, request.timestamp_format, prefix_date)
            });
            let effective_duration_ms = clip.effective_duration_ms();
            let duration_ms = request
                .batch_trim_ms
                .filter(|&trim| trim > 0)
                .map_or(effective_duration_ms, |trim| {
                    effective_duration_ms.min(trim)
                });
            total_duration_ms = total_duration_ms.saturating_add(duration_ms);
            segments.push(RenderSegment {
                clip_id: clip.id,
                file_path: clip.file_path,
                trim_start_ms: clip.trim_start_ms,
                trim_end_ms: clip.trim_start_ms + duration_ms,
                timestamp_text,
                collaborator_badge: request
                    .show_collaborator_tag
                    .then_some(clip.collaborator_name),
                crop_rect: compute_landscape_crop(clip.width, clip.height, 0)?,
            });
        }
        let (output_width, output_height) = request.resolution.dimensions();
        Ok(RenderPlan {
            output_width,
            output_height,
            total_duration_ms,
            mute_original_audio: request.mute_original_audio,
            timestamp_style: request.timestamp_style,
            segments,
        })
    }

    /// Groups a local calendar day's active clips into recording-local hour buckets.
    ///
    /// # Errors
    ///
    /// Returns an error for an invalid anchor, UTC offset, or a database failure.
    pub fn get_24h_ring(
        &self,
        anchor_ms: i64,
        utc_offset_sec: i32,
    ) -> Result<TwentyFourHourRing, CoreError> {
        let anchor = local_datetime(anchor_ms, utc_offset_sec)?;
        let date = anchor.date_naive();
        let start = date_start(Some(date), *anchor.offset())?;
        let end = date_start(date.succ_opt(), *anchor.offset())? - 1;
        let clips = self.clips_between(start, end, false)?;
        let mut buckets: Vec<_> = (0..24)
            .map(|hour| HourBucket {
                hour,
                clip_count: 0,
                total_duration_ms: 0,
            })
            .collect();
        let mut total_duration_ms = 0_i64;
        for clip in &clips {
            let hour = clip_datetime(clip)?.hour() as usize;
            let duration = clip.effective_duration_ms();
            buckets[hour].clip_count = buckets[hour].clip_count.saturating_add(1);
            buckets[hour].total_duration_ms =
                buckets[hour].total_duration_ms.saturating_add(duration);
            total_duration_ms = total_duration_ms.saturating_add(duration);
        }
        Ok(TwentyFourHourRing {
            date_label: date.format("%d/%m").to_string(),
            total_clips: wire_count(clips.len()),
            total_duration_ms,
            buckets,
        })
    }

    /// Summarizes the active clips in the configured widget period.
    ///
    /// # Errors
    ///
    /// Returns an error for invalid date inputs or a database failure.
    pub fn get_widget_snapshot(
        &self,
        now_ms: i64,
        utc_offset_sec: i32,
    ) -> Result<WidgetSnapshot, CoreError> {
        let now = local_datetime(now_ms, utc_offset_sec)?;
        let period_kind = self.get_settings()?.widget_period;
        let (period, period_label) = match period_kind {
            WidgetPeriod::Hours24 => (
                PeriodKind::Hours24 {
                    anchor_ms: now_ms,
                    utc_offset_seconds: utc_offset_sec,
                },
                "Hoje · 24h".into(),
            ),
            WidgetPeriod::Hours48 => (
                PeriodKind::Hours48 {
                    anchor_ms: now_ms,
                    utc_offset_seconds: utc_offset_sec,
                },
                "Últimas 48h".into(),
            ),
            WidgetPeriod::Month => (
                PeriodKind::CalendarMonth {
                    year: now.year(),
                    month: now.month(),
                    utc_offset_seconds: utc_offset_sec,
                },
                format!("Mês · {}", now.format("%m/%Y")),
            ),
        };
        let (start, end) = period_bounds(period)?;
        let clips = self.clips_between(start, end, false)?;
        let last_clip = clips.last();
        let last_clip_time_label = last_clip
            .map(clip_datetime)
            .transpose()?
            .map(|time| time.format("%H:%M").to_string());
        Ok(WidgetSnapshot {
            period_kind,
            period_label,
            clip_count: wire_count(clips.len()),
            total_duration_ms: clips
                .iter()
                .map(ClipRecord::effective_duration_ms)
                .fold(0, i64::saturating_add),
            last_clip_time_label,
            latest_thumbnail_path: last_clip.and_then(|clip| clip.thumbnail_path.clone()),
        })
    }
}

fn wire_count(count: usize) -> i32 {
    i32::try_from(count).unwrap_or(i32::MAX)
}

fn clip_datetime(clip: &ClipRecord) -> Result<DateTime<FixedOffset>, CoreError> {
    local_datetime(clip.recorded_at_ms, clip.utc_offset_seconds)
}

fn format_timestamp(time: &DateTime<FixedOffset>, format: TimestampFormat, date: bool) -> String {
    let template = match (format, date) {
        (TimestampFormat::HmColon, false) => "%H:%M",
        (TimestampFormat::HmDot, false) => "%H.%M",
        (TimestampFormat::HmDot, true) => "%d/%m · %H.%M",
        (TimestampFormat::HmColon, true) | (TimestampFormat::DateAndTime, _) => "%d/%m · %H:%M",
    };
    time.format(template).to_string()
}
