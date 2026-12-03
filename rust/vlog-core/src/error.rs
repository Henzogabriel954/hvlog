use thiserror::Error;

#[derive(Debug, Error)]
pub enum CoreError {
    #[error("The vlog engine has not been initialized")]
    NotInitialized,
    #[error("Invalid JSON: {0}")]
    InvalidJson(#[from] serde_json::Error),
    #[error("Invalid argument: {0}")]
    InvalidArgument(String),
    #[error("{0} was not found")]
    NotFound(String),
    #[error("Database error: {0}")]
    Database(#[from] rusqlite::Error),
    #[error("Database error: {0}")]
    DatabaseData(String),
    #[error("Internal panic: {0}")]
    InternalPanic(String),
}

impl CoreError {
    #[must_use]
    pub const fn code(&self) -> &'static str {
        match self {
            Self::NotInitialized => "NOT_INITIALIZED",
            Self::InvalidJson(_) => "INVALID_JSON",
            Self::InvalidArgument(_) => "INVALID_ARGUMENT",
            Self::NotFound(_) => "NOT_FOUND",
            Self::Database(_) | Self::DatabaseData(_) => "DATABASE_ERROR",
            Self::InternalPanic(_) => "INTERNAL_PANIC",
        }
    }
}
