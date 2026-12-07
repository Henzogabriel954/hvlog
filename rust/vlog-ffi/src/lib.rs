//! JNI bridge exposing `hvlog`'s SQLite core as `libvlog_core.so`.

use std::panic::{AssertUnwindSafe, catch_unwind};
use std::ptr;
use std::sync::{Mutex, MutexGuard, OnceLock, PoisonError};

use jni::JNIEnv;
use jni::objects::{JObject, JString};
use jni::sys::{jint, jlong, jstring};
use serde::Serialize;
use serde::de::DeserializeOwned;
use serde_json::json;
use vlog_engine::{CoreError, InitResult, VlogEngine, compute_landscape_crop};

static ENGINE: OnceLock<Mutex<Option<VlogEngine>>> = OnceLock::new();
const PANIC_RESPONSE: &str =
    r#"{"ok":false,"error":{"code":"INTERNAL_PANIC","message":"Native operation panicked"}}"#;

fn engine_lock() -> MutexGuard<'static, Option<VlogEngine>> {
    ENGINE
        .get_or_init(|| Mutex::new(None))
        .lock()
        .unwrap_or_else(PoisonError::into_inner)
}

fn with_engine<T>(
    operation: impl FnOnce(&mut VlogEngine) -> Result<T, CoreError>,
) -> Result<T, CoreError> {
    let mut engine = engine_lock();
    operation(engine.as_mut().ok_or(CoreError::NotInitialized)?)
}

fn read_string(env: &mut JNIEnv<'_>, input: &JString<'_>) -> Result<String, CoreError> {
    if input.is_null() {
        return Err(CoreError::InvalidArgument(
            "native string argument cannot be null".into(),
        ));
    }
    env.get_string(input)
        .map(Into::into)
        .map_err(|err| CoreError::InvalidArgument(err.to_string()))
}

fn read_json<T: DeserializeOwned>(
    env: &mut JNIEnv<'_>,
    input: &JString<'_>,
) -> Result<T, CoreError> {
    Ok(serde_json::from_str(&read_string(env, input)?)?)
}

fn error_json(error: &CoreError) -> String {
    json!({"ok": false, "error": {"code": error.code(), "message": error.to_string()}}).to_string()
}

fn respond<T: Serialize>(
    mut env: JNIEnv<'_>,
    operation: impl FnOnce(&mut JNIEnv<'_>) -> Result<T, CoreError>,
) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let response = match operation(&mut env) {
            Ok(data) => match serde_json::to_value(data) {
                Ok(data) => json!({"ok": true, "data": data}).to_string(),
                Err(err) => error_json(&CoreError::DatabaseData(err.to_string())),
            },
            Err(error) => error_json(&error),
        };
        env.new_string(response).map(JString::into_raw)
    }));

    match result {
        Ok(Ok(value)) => value,
        Ok(Err(_)) => ptr::null_mut(),
        Err(payload) => {
            // A custom panic payload can itself panic when dropped.
            std::mem::forget(payload);
            catch_unwind(AssertUnwindSafe(|| {
                env.new_string(PANIC_RESPONSE)
                    .map_or(ptr::null_mut(), JString::into_raw)
            }))
            .unwrap_or_else(|payload| {
                std::mem::forget(payload);
                ptr::null_mut()
            })
        }
    }
}

macro_rules! jni_entry {
    ($name:ident($($arg:ident: $type:ty),*) |$env:ident| $body:expr) => {
        #[allow(unsafe_code, reason = "JNI resolves the unique exported symbol by name")]
        // SAFETY: Each export has a unique class-qualified JNI symbol. Its extern "system"
        // calling convention, JNI arguments, and jstring return match the native declaration.
        #[unsafe(no_mangle)]
        pub extern "system" fn $name(env: JNIEnv<'_>, _: JObject<'_>, $($arg: $type),*) -> jstring {
            respond(env, |$env| $body)
        }
    };
}

jni_entry! {
    Java_online_hcraft_hvlog_data_jni_VlogCoreBridge_nativeInit(
        db_path: JString<'_>, device_id: JString<'_>
    ) |env| {
        let db_path = read_string(env, &db_path)?;
        let device_id = read_string(env, &device_id)?;
        let mut engine = engine_lock();
        let opened = VlogEngine::open(db_path, &device_id)?;
        let db_version = opened.db_version();
        *engine = Some(opened);
        Ok(InitResult { db_version, initialized: true })
    }
}

jni_entry! {
    Java_online_hcraft_hvlog_data_jni_VlogCoreBridge_nativeRegisterClip(
        payload: JString<'_>
    ) |env| {
        with_engine(|engine| engine.register_clip(read_json(env, &payload)?))
    }
}

jni_entry! {
    Java_online_hcraft_hvlog_data_jni_VlogCoreBridge_nativeMarkClipNormalized(
        payload: JString<'_>
    ) |env| {
        with_engine(|engine| engine.mark_clip_normalized(read_json(env, &payload)?))
    }
}

jni_entry! {
    Java_online_hcraft_hvlog_data_jni_VlogCoreBridge_nativeListClips(
        payload: JString<'_>
    ) |env| {
        with_engine(|engine| engine.list_clips(&read_json(env, &payload)?))
    }
}

jni_entry! {
    Java_online_hcraft_hvlog_data_jni_VlogCoreBridge_nativeUpdateClipTrim(
        payload: JString<'_>
    ) |env| {
        with_engine(|engine| engine.update_clip_trim(&read_json(env, &payload)?))
    }
}

jni_entry! {
    Java_online_hcraft_hvlog_data_jni_VlogCoreBridge_nativeDeleteClip(
        clip_id: JString<'_>
    ) |env| {
        with_engine(|engine| engine.delete_clip(&read_string(env, &clip_id)?))
    }
}

jni_entry! {
    Java_online_hcraft_hvlog_data_jni_VlogCoreBridge_nativeGet24HourRing(
        anchor_ms: jlong, utc_offset_sec: jint
    ) |_env| {
        with_engine(|engine| engine.get_24h_ring(anchor_ms, utc_offset_sec))
    }
}

jni_entry! {
    Java_online_hcraft_hvlog_data_jni_VlogCoreBridge_nativeGetWidgetSnapshot(
        now_ms: jlong, utc_offset_sec: jint
    ) |_env| {
        with_engine(|engine| engine.get_widget_snapshot(now_ms, utc_offset_sec))
    }
}

jni_entry! {
    Java_online_hcraft_hvlog_data_jni_VlogCoreBridge_nativeBuildRenderPlan(
        payload: JString<'_>
    ) |env| {
        with_engine(|engine| engine.build_render_plan(&read_json(env, &payload)?))
    }
}

jni_entry! {
    Java_online_hcraft_hvlog_data_jni_VlogCoreBridge_nativeRecordExport(
        payload: JString<'_>
    ) |env| {
        with_engine(|engine| engine.record_export(read_json(env, &payload)?))
    }
}

jni_entry! {
    Java_online_hcraft_hvlog_data_jni_VlogCoreBridge_nativeListExports(
        limit: jint
    ) |_env| {
        with_engine(|engine| engine.list_exports(limit))
    }
}

jni_entry! {
    Java_online_hcraft_hvlog_data_jni_VlogCoreBridge_nativeGetSettings() |_env| {
        with_engine(|engine| engine.get_settings())
    }
}

jni_entry! {
    Java_online_hcraft_hvlog_data_jni_VlogCoreBridge_nativeUpdateSettings(
        settings: JString<'_>
    ) |env| {
        with_engine(|engine| engine.update_settings(read_json(env, &settings)?))
    }
}

jni_entry! {
    Java_online_hcraft_hvlog_data_jni_VlogCoreBridge_nativeComputeLandscapeCrop(
        width: jint, height: jint, rotation_deg: jint
    ) |_env| {
        compute_landscape_crop(width, height, rotation_deg)
    }
}

jni_entry! {
    Java_online_hcraft_hvlog_data_jni_VlogCoreBridge_nativeGetSyncSummary() |_env| {
        with_engine(|engine| engine.get_sync_summary())
    }
}

jni_entry! {
    Java_online_hcraft_hvlog_data_jni_VlogCoreBridge_nativeCreateProject(
        payload: JString<'_>
    ) |env| {
        with_engine(|engine| engine.create_project(&read_json(env, &payload)?))
    }
}

jni_entry! {
    Java_online_hcraft_hvlog_data_jni_VlogCoreBridge_nativeUpdateProject(
        payload: JString<'_>
    ) |env| {
        with_engine(|engine| engine.update_project(&read_json(env, &payload)?))
    }
}

jni_entry! {
    Java_online_hcraft_hvlog_data_jni_VlogCoreBridge_nativeListProjects() |_env| {
        with_engine(|engine| engine.list_projects())
    }
}

jni_entry! {
    Java_online_hcraft_hvlog_data_jni_VlogCoreBridge_nativeSetActiveProject(
        project_id: JString<'_>
    ) |env| {
        with_engine(|engine| engine.set_active_project(&read_string(env, &project_id)?))
    }
}

jni_entry! {
    Java_online_hcraft_hvlog_data_jni_VlogCoreBridge_nativeDeleteProject(
        project_id: JString<'_>
    ) |env| {
        with_engine(|engine| engine.delete_project(&read_string(env, &project_id)?))
    }
}

/// Returns the version of the linked core crate.
#[must_use]
pub fn ffi_version() -> &'static str {
    vlog_engine::core_version()
}
