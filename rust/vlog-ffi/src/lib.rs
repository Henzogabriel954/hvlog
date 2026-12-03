//! JNI bridge exposing `vlog-core` to Android as `libvlog_core.so`.

/// Placeholder FFI sanity check used during Wave 0 verification.
#[must_use]
pub fn ffi_version() -> &'static str {
    vlog_core::core_version()
}
