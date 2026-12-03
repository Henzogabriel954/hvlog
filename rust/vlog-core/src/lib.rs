#![forbid(unsafe_code)]

//! Pure safe Rust core for TeamVlog (Wave 0 skeleton).

/// Placeholder version check used during Wave 0 verification.
#[must_use]
pub fn core_version() -> &'static str {
    env!("CARGO_PKG_VERSION")
}
