import fs from "node:fs";
import path from "node:path";
import zlib from "node:zlib";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const iconsDir = path.resolve(__dirname, "..", "src-tauri", "icons");
fs.mkdirSync(iconsDir, { recursive: true });

// CRC32 table for valid PNG chunks
const crcTable = new Uint32Array(256);
for (let n = 0; n < 256; n++) {
  let c = n;
  for (let k = 0; k < 8; k++) {
    c = (c & 1) !== 0 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
  }
  crcTable[n] = c >>> 0;
}

function crc32(buf) {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) {
    c = crcTable[(c ^ buf[i]) & 0xff] ^ (c >>> 8);
  }
  return (c ^ 0xffffffff) >>> 0;
}

function pngChunk(type, data) {
  const typeBuf = Buffer.from(type, "ascii");
  const lenBuf = Buffer.alloc(4);
  lenBuf.writeUInt32BE(data.length, 0);
  const crcInput = Buffer.concat([typeBuf, data]);
  const crcBuf = Buffer.alloc(4);
  crcBuf.writeUInt32BE(crc32(crcInput), 0);
  return Buffer.concat([lenBuf, typeBuf, data, crcBuf]);
}

function renderRgbaIcon(size) {
  const rgba = Buffer.alloc(size * size * 4);
  const cx = (size - 1) / 2;
  const cy = (size - 1) / 2;
  const rOuter = size * 0.45;
  const rRing = size * 0.30;
  const rInner = size * 0.14;

  for (let y = 0; y < size; y++) {
    for (let x = 0; x < size; x++) {
      const idx = (y * size + x) * 4;
      const dx = x - cx;
      const dy = y - cy;
      const dist = Math.hypot(dx, dy);

      // Rounded-square dark Obsidian background (#07080B -> #161922)
      const normX = Math.abs(dx) / (size * 0.46);
      const normY = Math.abs(dy) / (size * 0.46);
      const squircle = Math.pow(normX, 4) + Math.pow(normY, 4);

      if (squircle > 1.0) {
        rgba[idx] = 0;
        rgba[idx + 1] = 0;
        rgba[idx + 2] = 0;
        rgba[idx + 3] = 0;
        continue;
      }

      // Base dark obsidian surface
      let r = 16;
      let g = 18;
      let b = 26;
      const a = 255;

      // Spectrum diagonal gradient glow across the center ring
      const t = Math.max(0, Math.min(1, (x + y) / (2 * size)));
      const specR = Math.round(96 * (1 - t) + 192 * t);
      const specG = Math.round(165 * (1 - t) + 132 * t);
      const specB = Math.round(250 * (1 - t) + 252 * t);

      if (dist <= rOuter && dist >= rRing) {
        const ringMix = Math.max(0, 1 - Math.abs(dist - (rOuter + rRing) * 0.5) / ((rOuter - rRing) * 0.7));
        r = Math.round(r * (1 - ringMix * 0.85) + specR * (ringMix * 0.85));
        g = Math.round(g * (1 - ringMix * 0.85) + specG * (ringMix * 0.85));
        b = Math.round(b * (1 - ringMix * 0.85) + specB * (ringMix * 0.85));
      }

      // Bright inner core dot (Amber/Sky signal spark)
      if (dist <= rInner) {
        r = 243;
        g = 245;
        b = 250;
      }

      rgba[idx] = r;
      rgba[idx + 1] = g;
      rgba[idx + 2] = b;
      rgba[idx + 3] = a;
    }
  }
  return rgba;
}

function encodePng(size, rgba) {
  const signature = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(size, 0);
  ihdr.writeUInt32BE(size, 4);
  ihdr[8] = 8; // bit depth
  ihdr[9] = 6; // RGBA
  ihdr[10] = 0;
  ihdr[11] = 0;
  ihdr[12] = 0;

  const stride = size * 4 + 1;
  const raw = Buffer.alloc(stride * size);
  for (let y = 0; y < size; y++) {
    raw[y * stride] = 0; // filter None
    rgba.copy(raw, y * stride + 1, y * size * 4, (y + 1) * size * 4);
  }
  const idat = zlib.deflateSync(raw, { level: 9 });
  return Buffer.concat([
    signature,
    pngChunk("IHDR", ihdr),
    pngChunk("IDAT", idat),
    pngChunk("IEND", Buffer.alloc(0)),
  ]);
}

function encodeIco(pngBuffersWithSizes) {
  const count = pngBuffersWithSizes.length;
  const header = Buffer.alloc(6);
  header.writeUInt16LE(0, 0); // reserved
  header.writeUInt16LE(1, 2); // type 1 = ICO
  header.writeUInt16LE(count, 4);

  const dirEntries = [];
  let offset = 6 + count * 16;
  for (const { size, png } of pngBuffersWithSizes) {
    const entry = Buffer.alloc(16);
    entry[0] = size >= 256 ? 0 : size;
    entry[1] = size >= 256 ? 0 : size;
    entry[2] = 0;
    entry[3] = 0;
    entry.writeUInt16LE(1, 4); // planes
    entry.writeUInt16LE(32, 6); // bpp
    entry.writeUInt32LE(png.length, 8);
    entry.writeUInt32LE(offset, 12);
    dirEntries.push(entry);
    offset += png.length;
  }

  return Buffer.concat([header, ...dirEntries, ...pngBuffersWithSizes.map((x) => x.png)]);
}

const p16 = encodePng(16, renderRgbaIcon(16));
const p32 = encodePng(32, renderRgbaIcon(32));
const p128 = encodePng(128, renderRgbaIcon(128));
const p256 = encodePng(256, renderRgbaIcon(256));

fs.writeFileSync(path.join(iconsDir, "32x32.png"), p32);
fs.writeFileSync(path.join(iconsDir, "128x128.png"), p128);
fs.writeFileSync(path.join(iconsDir, "128x128@2x.png"), p256);
fs.writeFileSync(path.join(iconsDir, "icon.png"), p256);
fs.writeFileSync(
  path.join(iconsDir, "icon.ico"),
  encodeIco([
    { size: 16, png: p16 },
    { size: 32, png: p32 },
    { size: 128, png: p128 },
    { size: 256, png: p256 },
  ])
);

console.log("Generated Tauri icons in", iconsDir);
