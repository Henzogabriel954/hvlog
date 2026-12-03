#![forbid(unsafe_code)]

//! SQLite-backed timeline and render planning for `TeamVlog`.

mod db;
mod error;
mod geometry;
mod models;
mod planner;
pub mod sync;

#[cfg(test)]
mod tests;

pub use db::VlogEngine;
pub use error::CoreError;
pub use geometry::compute_landscape_crop;
pub use models::*;

/// Returns the version of the core crate.
#[must_use]
pub fn core_version() -> &'static str {
    env!("CARGO_PKG_VERSION")
}
