import type { CapturedImageResult } from "../types/api";

const MAX_BYTES = 1_400_000;

export async function fileToCapturedImage(
  file: File,
  sourceLabel = "Буфер обмена"
): Promise<CapturedImageResult> {
  const allowed = new Set(["image/png", "image/jpeg", "image/webp"]);
  if (allowed.has(file.type) && file.size > 0 && file.size <= MAX_BYTES) {
    const buffer = await file.arrayBuffer();
    const bytes = new Uint8Array(buffer);
    const b64 = uint8ToBase64(bytes);
    const dims = await readImageDimensions(file);
    return {
      image_base64: b64,
      image_mime_type: file.type as CapturedImageResult["image_mime_type"],
      width: dims.width,
      height: dims.height,
      byte_count: bytes.length,
      source_label: sourceLabel,
    };
  }

  // Re-encode oversized/unusual clipboard images to <= 1.4MB JPEG via Canvas
  const bitmap = await loadHtmlImage(file);
  const scale = bitmap.width > 1920 ? 1920 / bitmap.width : 1;
  let w = Math.max(1, Math.round(bitmap.width * scale));
  let h = Math.max(1, Math.round(bitmap.height * scale));

  for (const quality of [0.82, 0.68, 0.52, 0.38]) {
    const canvas = document.createElement("canvas");
    canvas.width = w;
    canvas.height = h;
    const ctx = canvas.getContext("2d");
    if (!ctx) throw new Error("Не удалось создать Canvas для сжатия изображения.");
    ctx.drawImage(bitmap, 0, 0, w, h);
    const dataUrl = canvas.toDataURL("image/jpeg", quality);
    const b64 = dataUrl.split(",")[1] ?? "";
    const byteCount = Math.floor((b64.length * 3) / 4);
    if (byteCount <= MAX_BYTES) {
      return {
        image_base64: b64,
        image_mime_type: "image/jpeg",
        width: w,
        height: h,
        byte_count: byteCount,
        source_label: sourceLabel,
      };
    }
    w = Math.max(640, Math.round(w * 0.78));
    h = Math.max(360, Math.round(h * 0.78));
  }

  throw new Error("Изображение превышает допустимый лимит 1.4 МБ.");
}

function uint8ToBase64(bytes: Uint8Array): string {
  let binary = "";
  const chunk = 0x8000;
  for (let i = 0; i < bytes.length; i += chunk) {
    binary += String.fromCharCode(...bytes.subarray(i, i + chunk));
  }
  return btoa(binary);
}

function loadHtmlImage(blob: Blob): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const url = URL.createObjectURL(blob);
    const img = new Image();
    img.onload = () => {
      URL.revokeObjectURL(url);
      resolve(img);
    };
    img.onerror = () => {
      URL.revokeObjectURL(url);
      reject(new Error("Не удалось декодировать изображение."));
    };
    img.src = url;
  });
}

async function readImageDimensions(blob: Blob): Promise<{ width: number; height: number }> {
  try {
    const img = await loadHtmlImage(blob);
    return { width: img.naturalWidth || 0, height: img.naturalHeight || 0 };
  } catch {
    return { width: 0, height: 0 };
  }
}
