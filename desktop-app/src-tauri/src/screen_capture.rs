use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
use image::codecs::jpeg::JpegEncoder;
use image::imageops::{resize, FilterType};
use image::{DynamicImage, ExtendedColorType, RgbImage, RgbaImage};
use serde::Serialize;
use std::io::Cursor;
use xcap::{Monitor, Window};

pub const MAX_DESKTOP_IMAGE_BYTES: usize = 1_400_000;

#[derive(Debug, Clone, Serialize)]
pub struct CapturedImageResult {
    pub image_base64: String,
    pub image_mime_type: String,
    pub width: u32,
    pub height: u32,
    pub byte_count: usize,
    pub source_label: String,
}

pub fn capture_screen_sync(mode: &str) -> Result<CapturedImageResult, String> {
    let (rgba, source_label) = match mode {
        "active_window" => capture_active_window_rgba()?,
        _ => capture_primary_monitor_rgba()?,
    };
    encode_rgba_under_limit(&rgba, source_label, MAX_DESKTOP_IMAGE_BYTES)
}

fn capture_primary_monitor_rgba() -> Result<(RgbaImage, String), String> {
    let monitors = Monitor::all()
        .map_err(|e| format!("Не удалось получить список мониторов: {e}"))?;
    if monitors.is_empty() {
        return Err("Не найдено ни одного доступного монитора.".to_string());
    }
    let primary = monitors
        .iter()
        .find(|m| m.is_primary().unwrap_or(false))
        .unwrap_or(&monitors[0]);
    let name = primary
        .friendly_name()
        .ok()
        .filter(|s| !s.trim().is_empty())
        .or_else(|| primary.name().ok())
        .unwrap_or_else(|| "Основной экран".to_string());
    let img = primary
        .capture_image()
        .map_err(|e| format!("Не удалось сделать снимок экрана: {e}"))?;
    Ok((img, name))
}

fn capture_active_window_rgba() -> Result<(RgbaImage, String), String> {
    let windows = Window::all()
        .map_err(|e| format!("Не удалось получить список окон: {e}"))?;
    let target = windows
        .into_iter()
        .find(|w| {
            !w.is_minimized().unwrap_or(false)
                && w.is_focused().unwrap_or(false)
                && !w.title().unwrap_or_default().trim().is_empty()
                && w.app_name().unwrap_or_default() != "Secretary Desktop"
        });
    let Some(win) = target else {
        return capture_primary_monitor_rgba();
    };
    let title = win.title().unwrap_or_else(|_| "Активное окно".to_string());
    let img = win
        .capture_image()
        .map_err(|e| format!("Не удалось захватить активное окно: {e}"))?;
    Ok((img, title))
}

pub fn encode_rgba_under_limit(
    rgba: &RgbaImage,
    source_label: String,
    max_bytes: usize,
) -> Result<CapturedImageResult, String> {
    let mut rgb: RgbImage = DynamicImage::ImageRgba8(rgba.clone()).to_rgb8();
    if rgb.width() > 1920 {
        let new_h = ((rgb.height() as u64 * 1920) / rgb.width() as u64).max(1) as u32;
        rgb = resize(&rgb, 1920, new_h, FilterType::Triangle);
    }

    let attempts = [
        (None::<u32>, 82u8),
        (None::<u32>, 70u8),
        (None::<u32>, 55u8),
        (Some(1280u32), 70u8),
        (Some(1280u32), 52u8),
        (Some(960u32), 48u8),
    ];

    for (max_w, quality) in attempts {
        let candidate = if let Some(limit_w) = max_w {
            if rgb.width() > limit_w {
                let new_h = ((rgb.height() as u64 * limit_w as u64) / rgb.width() as u64).max(1) as u32;
                resize(&rgb, limit_w, new_h, FilterType::Triangle)
            } else {
                rgb.clone()
            }
        } else {
            rgb.clone()
        };

        let bytes = encode_rgb_jpeg(&candidate, quality)?;
        if bytes.len() <= max_bytes {
            return Ok(CapturedImageResult {
                image_base64: B64.encode(&bytes),
                image_mime_type: "image/jpeg".to_string(),
                width: candidate.width(),
                height: candidate.height(),
                byte_count: bytes.len(),
                source_label,
            });
        }
    }

    Err("Снимок экрана оказался слишком большим даже после сжатия (> 1.4 МБ).".to_string())
}

fn encode_rgb_jpeg(rgb: &RgbImage, quality: u8) -> Result<Vec<u8>, String> {
    let mut out = Cursor::new(Vec::new());
    let mut encoder = JpegEncoder::new_with_quality(&mut out, quality);
    encoder
        .encode(
            rgb.as_raw(),
            rgb.width(),
            rgb.height(),
            ExtendedColorType::Rgb8,
        )
        .map_err(|e| format!("Ошибка кодирования JPEG: {e}"))?;
    Ok(out.into_inner())
}

#[cfg(test)]
mod tests {
    use super::*;
    use image::Rgba;

    #[test]
    fn encode_jpeg_under_limit_produces_valid_jpeg_magic_and_respects_cap() {
        let mut img = RgbaImage::new(2200, 1200);
        for (x, y, pixel) in img.enumerate_pixels_mut() {
            let r = ((x * 13 + y * 7) % 255) as u8;
            let g = ((x * 5 + y * 19) % 255) as u8;
            let b = ((x * 23 + y * 3) % 255) as u8;
            *pixel = Rgba([r, g, b, 255]);
        }

        let res = encode_rgba_under_limit(&img, "test".to_string(), MAX_DESKTOP_IMAGE_BYTES)
            .expect("synthetic image should encode under 1.4MB");

        assert!(res.width <= 1920);
        assert!(res.byte_count <= MAX_DESKTOP_IMAGE_BYTES);
        assert_eq!(res.image_mime_type, "image/jpeg");

        let decoded = B64.decode(&res.image_base64).unwrap();
        assert!(decoded.starts_with(&[0xff, 0xd8, 0xff]));
        assert_eq!(decoded.len(), res.byte_count);
    }
}
