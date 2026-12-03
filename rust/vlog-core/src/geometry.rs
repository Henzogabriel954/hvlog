use crate::{CoreError, NormalizedCropRect};

/// Computes a centered 16:9 crop in upright display coordinates.
///
/// # Errors
///
/// Returns an invalid argument error for nonpositive dimensions.
pub fn compute_landscape_crop(
    width: i32,
    height: i32,
    rotation_deg: i32,
) -> Result<NormalizedCropRect, CoreError> {
    if width <= 0 || height <= 0 {
        return Err(CoreError::InvalidArgument(
            "dimensions must be positive".into(),
        ));
    }
    let (upright_width, upright_height) = match rotation_deg.rem_euclid(360) {
        90 | 270 => (height, width),
        _ => (width, height),
    };
    let width = f64::from(upright_width);
    let height = f64::from(upright_height);
    let target_aspect = 16.0 / 9.0;
    let aspect_difference = width / height - target_aspect;
    let (left, top) = if aspect_difference < -1e-5 {
        (0.0, (height - width / target_aspect) / (2.0 * height))
    } else if aspect_difference > 1e-5 {
        ((width - height * target_aspect) / (2.0 * width), 0.0)
    } else {
        (0.0, 0.0)
    };
    Ok(NormalizedCropRect {
        left,
        top,
        right: 1.0 - left,
        bottom: 1.0 - top,
        upright_width,
        upright_height,
    })
}
