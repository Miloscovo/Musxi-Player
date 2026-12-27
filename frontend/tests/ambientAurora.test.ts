import assert from 'node:assert/strict';
import test from 'node:test';
import { extractAuroraPalette } from '../src/composables/ambientAurora.ts';

function fillRect(
  pixels: Uint8ClampedArray,
  width: number,
  x0: number,
  y0: number,
  x1: number,
  y1: number,
  rgba: [number, number, number, number],
) {
  for (let y = y0; y < y1; y++) {
    for (let x = x0; x < x1; x++) {
      const idx = (y * width + x) * 4;
      pixels[idx] = rgba[0];
      pixels[idx + 1] = rgba[1];
      pixels[idx + 2] = rgba[2];
      pixels[idx + 3] = rgba[3];
    }
  }
}

function parseRgb(value: string): [number, number, number] {
  const match = /^rgb\((\d+), (\d+), (\d+)\)$/.exec(value);
  assert.ok(match, `expected rgb string, got: ${value}`);
  return [Number(match[1]), Number(match[2]), Number(match[3])];
}

test('extractAuroraPalette samples distinct hues across quadrants and normalizes luminance', () => {
  const width = 4;
  const height = 4;
  const pixels = new Uint8ClampedArray(width * height * 4);
  fillRect(pixels, width, 0, 0, 2, 2, [220, 40, 40, 255]); // top-left red
  fillRect(pixels, width, 2, 2, 4, 4, [30, 80, 230, 255]); // bottom-right blue
  fillRect(pixels, width, 2, 0, 4, 2, [40, 210, 90, 255]); // top-right green
  fillRect(pixels, width, 0, 2, 2, 4, [40, 210, 90, 255]); // bottom-left green

  const palette = extractAuroraPalette(pixels, width, height);
  assert.ok(palette);
  const [pr, pg, pb] = parseRgb(palette.primary);
  const [sr, sg, sb] = parseRgb(palette.secondary);
  const [tr, tg, tb] = parseRgb(palette.tertiary);

  assert.ok(pr > pg && pr > pb, `primary should be red-dominant: ${palette.primary}`);
  assert.ok(sb > sr && sb > sg, `secondary should be blue-dominant: ${palette.secondary}`);
  assert.ok(tg > tr && tg > tb, `tertiary should be green-dominant: ${palette.tertiary}`);
});

test('extractAuroraPalette returns null for empty, transparent, black, white, or invalid inputs', () => {
  const pixels = new Uint8ClampedArray(4 * 4 * 4);
  assert.equal(extractAuroraPalette(pixels, 4, 4), null);

  fillRect(pixels, 4, 0, 0, 4, 4, [10, 10, 10, 255]);
  assert.equal(extractAuroraPalette(pixels, 4, 4), null);

  fillRect(pixels, 4, 0, 0, 4, 4, [252, 252, 252, 255]);
  assert.equal(extractAuroraPalette(pixels, 4, 4), null);

  assert.equal(extractAuroraPalette(pixels, 0, 4), null);
  assert.equal(extractAuroraPalette(pixels, 4, -1), null);
  assert.equal(extractAuroraPalette(pixels.subarray(0, 8), 4, 4), null);
});

test('extractAuroraPalette falls back cleanly and adds subtle depth for single-quadrant color', () => {
  const pixels = new Uint8ClampedArray(4 * 4 * 4);
  fillRect(pixels, 4, 0, 0, 2, 2, [40, 160, 140, 255]);

  const palette = extractAuroraPalette(pixels, 4, 4);
  assert.ok(palette);
  parseRgb(palette.primary);
  parseRgb(palette.secondary);
  parseRgb(palette.tertiary);
  assert.notEqual(palette.primary, palette.secondary);
  assert.notEqual(palette.primary, palette.tertiary);
});
