export interface AuroraPalette {
  readonly primary: string;
  readonly secondary: string;
  readonly tertiary: string;
}

interface ColorAccumulator {
  r: number;
  g: number;
  b: number;
  weight: number;
}

function createAccumulator(): ColorAccumulator {
  return { r: 0, g: 0, b: 0, weight: 0 };
}

function addSample(acc: ColorAccumulator, r: number, g: number, b: number, weight: number): void {
  acc.r += r * weight;
  acc.g += g * weight;
  acc.b += b * weight;
  acc.weight += weight;
}

function normalizeRgb(r: number, g: number, b: number): [number, number, number] {
  const luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b;
  const boost = 1.32;
  const sr = luminance + (r - luminance) * boost;
  const sg = luminance + (g - luminance) * boost;
  const sb = luminance + (b - luminance) * boost;
  const satLum = 0.2126 * sr + 0.7152 * sg + 0.0722 * sb;
  const minLum = 78;
  const maxLum = 200;
  let scale = 1;
  if (satLum > 0 && satLum < minLum) {
    scale = minLum / satLum;
  } else if (satLum > maxLum) {
    scale = maxLum / satLum;
  }
  const clamp = (value: number) => Math.max(0, Math.min(255, Math.round(value)));
  return [clamp(sr * scale), clamp(sg * scale), clamp(sb * scale)];
}

function formatRgb(rgb: [number, number, number]): string {
  return `rgb(${rgb[0]}, ${rgb[1]}, ${rgb[2]})`;
}

function averageRgb(acc: ColorAccumulator): [number, number, number] | null {
  if (acc.weight <= 0) return null;
  return normalizeRgb(acc.r / acc.weight, acc.g / acc.weight, acc.b / acc.weight);
}

function shiftRgb(rgb: [number, number, number], dr: number, dg: number, db: number): [number, number, number] {
  const clamp = (value: number) => Math.max(0, Math.min(255, Math.round(value)));
  return normalizeRgb(clamp(rgb[0] + dr), clamp(rgb[1] + dg), clamp(rgb[2] + db));
}

function sameColor(a: [number, number, number], b: [number, number, number]): boolean {
  return Math.abs(a[0] - b[0]) + Math.abs(a[1] - b[1]) + Math.abs(a[2] - b[2]) < 12;
}

export function extractAuroraPalette(
  pixels: Uint8ClampedArray,
  width: number,
  height: number,
): AuroraPalette | null {
  if (
    !Number.isInteger(width) ||
    !Number.isInteger(height) ||
    width <= 0 ||
    height <= 0 ||
    pixels.length < width * height * 4
  ) {
    return null;
  }

  const midX = width / 2;
  const midY = height / 2;
  const overall = createAccumulator();
  const topLeft = createAccumulator();
  const bottomRight = createAccumulator();
  const opposite = createAccumulator();

  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const idx = (y * width + x) * 4;
      const r = pixels[idx];
      const g = pixels[idx + 1];
      const b = pixels[idx + 2];
      const alpha = pixels[idx + 3] / 255;
      const high = Math.max(r, g, b);
      const low = Math.min(r, g, b);
      if (!alpha || high < 28 || low > 245) continue;
      const weight = alpha * (1 + (high - low) / 28);
      addSample(overall, r, g, b, weight);
      if (x < midX && y < midY) {
        addSample(topLeft, r, g, b, weight);
      } else if (x >= midX && y >= midY) {
        addSample(bottomRight, r, g, b, weight);
      } else {
        addSample(opposite, r, g, b, weight);
      }
    }
  }

  const base = averageRgb(overall);
  if (!base) return null;

  const primary = averageRgb(topLeft) ?? base;
  let secondary = averageRgb(bottomRight) ?? base;
  let tertiary = averageRgb(opposite) ?? base;

  if (sameColor(primary, secondary) && sameColor(primary, tertiary)) {
    secondary = shiftRgb(primary, -28, 22, 44);
    tertiary = shiftRgb(primary, 34, -22, 32);
  }

  return Object.freeze({
    primary: formatRgb(primary),
    secondary: formatRgb(secondary),
    tertiary: formatRgb(tertiary),
  });
}

export function sampleAuroraPalette(image: HTMLImageElement): AuroraPalette | null {
  try {
    const canvas = document.createElement('canvas');
    canvas.width = canvas.height = 32;
    const context = canvas.getContext('2d');
    if (!context) return null;
    context.drawImage(image, 0, 0, 32, 32);
    return extractAuroraPalette(context.getImageData(0, 0, 32, 32).data, 32, 32);
  } catch {
    return null;
  }
}
