import type { LyricsLine } from '../native/library.ts';

export type ShareCardStyle = 'aurora' | 'dark' | 'paper';

export const SHARE_CARD_MAX_LINES = 4;

export interface ShareCardLine {
  readonly index: number;
  readonly text: string;
  readonly translation?: string;
}

export function defaultShareSelection(lines: readonly LyricsLine[], activeIndex: number): number[] {
  if (!lines.length) return [];
  const start = Math.max(0, Math.min(lines.length - 1, activeIndex >= 0 ? activeIndex : 0));
  const selected: number[] = [];
  for (let i = start; i < lines.length && selected.length < 3; i++) {
    if (lines[i].text.trim()) selected.push(i);
  }
  if (!selected.length) selected.push(start);
  return selected;
}

export function toggleShareLineSelection(
  current: readonly number[],
  index: number,
  maxLines = SHARE_CARD_MAX_LINES,
): number[] {
  if (current.includes(index)) {
    return current.length <= 1 ? [...current] : current.filter(i => i !== index);
  }
  if (current.length >= maxLines) return [...current];
  return [...current, index].sort((a, b) => a - b);
}

export function wrapCanvasText(
  ctx: Pick<CanvasRenderingContext2D, 'measureText'>,
  text: string,
  maxWidth: number,
): string[] {
  const input = text.trim();
  if (!input) return [];
  const rows: string[] = [];
  let line = '';
  for (const char of Array.from(input)) {
    const candidate = line + char;
    if (line && ctx.measureText(candidate).width > maxWidth) {
      rows.push(line);
      line = char;
    } else {
      line = candidate;
    }
  }
  if (line) rows.push(line);
  return rows;
}

export interface RenderShareCardOptions {
  readonly style: ShareCardStyle;
  readonly title: string;
  readonly artist: string;
  readonly lines: readonly ShareCardLine[];
  readonly showTranslation: boolean;
  readonly coverImage?: HTMLImageElement | null;
  readonly accentPrimary?: string;
  readonly accentSecondary?: string;
}

const FONT_STACK = '"Segoe UI Variable Text", "Segoe UI", "Microsoft YaHei UI", "Microsoft YaHei", system-ui, sans-serif';

function drawRoundedRect(
  ctx: CanvasRenderingContext2D,
  x: number,
  y: number,
  w: number,
  h: number,
  r: number,
) {
  ctx.beginPath();
  ctx.roundRect(x, y, w, h, r);
  ctx.closePath();
}

/**
 * Pure Canvas 2D renderer producing a crisp data:image/png URL (strict CSP compliant, zero blob: URLs).
 */
export function renderLyricsShareCard(options: RenderShareCardOptions): string {
  const width = 960;
  const padX = 76;
  const padTop = 76;
  const padBottom = 68;
  const contentWidth = width - padX * 2;
  const scale = 2;

  const measureCanvas = document.createElement('canvas');
  const mctx = measureCanvas.getContext('2d');
  if (!mctx) return '';

  const lyricFontSize = options.lines.length <= 2 ? 42 : 36;
  const lyricLineHeight = Math.round(lyricFontSize * 1.48);
  const transFontSize = Math.round(lyricFontSize * 0.56);
  const transLineHeight = Math.round(transFontSize * 1.45);

  const measuredBlocks = options.lines.map(item => {
    mctx.font = `700 ${lyricFontSize}px ${FONT_STACK}`;
    const mainRows = wrapCanvasText(mctx, item.text, contentWidth);
    mctx.font = `500 ${transFontSize}px ${FONT_STACK}`;
    const transRows = options.showTranslation && item.translation
      ? wrapCanvasText(mctx, item.translation, contentWidth)
      : [];
    return { mainRows, transRows };
  });

  const lyricsHeight = measuredBlocks.reduce((sum, block, idx) => {
    const mainH = block.mainRows.length * lyricLineHeight;
    const transH = block.transRows.length ? 8 + block.transRows.length * transLineHeight : 0;
    const gap = idx < measuredBlocks.length - 1 ? 30 : 0;
    return sum + mainH + transH + gap;
  }, 0);

  const headerHeight = 96;
  const dividerGap = 44;
  const footerHeight = 40;
  const height = Math.max(540, padTop + headerHeight + 48 + lyricsHeight + dividerGap + footerHeight + padBottom);

  const canvas = document.createElement('canvas');
  canvas.width = width * scale;
  canvas.height = height * scale;
  const ctx = canvas.getContext('2d');
  if (!ctx) return '';
  ctx.scale(scale, scale);

  const isPaper = options.style === 'paper';
  const primary = options.accentPrimary || '#2563eb';
  const secondary = options.accentSecondary || '#0d9488';

  // Background
  if (isPaper) {
    const grad = ctx.createLinearGradient(0, 0, width, height);
    grad.addColorStop(0, '#faf8f4');
    grad.addColorStop(1, '#f0eee9');
    ctx.fillStyle = grad;
    ctx.fillRect(0, 0, width, height);
  } else if (options.style === 'dark') {
    const grad = ctx.createLinearGradient(0, 0, width, height);
    grad.addColorStop(0, '#13161d');
    grad.addColorStop(1, '#0b0d12');
    ctx.fillStyle = grad;
    ctx.fillRect(0, 0, width, height);
  } else {
    ctx.fillStyle = '#090f1d';
    ctx.fillRect(0, 0, width, height);
    const glow1 = ctx.createRadialGradient(width * 0.18, height * 0.16, 40, width * 0.18, height * 0.16, width * 0.85);
    glow1.addColorStop(0, primary);
    glow1.addColorStop(1, 'rgba(9, 15, 29, 0)');
    ctx.globalAlpha = 0.62;
    ctx.fillStyle = glow1;
    ctx.fillRect(0, 0, width, height);

    const glow2 = ctx.createRadialGradient(width * 0.85, height * 0.82, 40, width * 0.85, height * 0.82, width * 0.82);
    glow2.addColorStop(0, secondary);
    glow2.addColorStop(1, 'rgba(9, 15, 29, 0)');
    ctx.globalAlpha = 0.56;
    ctx.fillStyle = glow2;
    ctx.fillRect(0, 0, width, height);
    ctx.globalAlpha = 1;

    ctx.fillStyle = 'rgba(8, 12, 22, 0.34)';
    ctx.fillRect(0, 0, width, height);
  }

  // Subtle inner card border
  ctx.strokeStyle = isPaper ? 'rgba(15, 23, 42, 0.08)' : 'rgba(255, 255, 255, 0.12)';
  ctx.lineWidth = 2;
  drawRoundedRect(ctx, 24, 24, width - 48, height - 48, 28);
  ctx.stroke();

  // Header: cover + track title & artist
  const coverSize = 84;
  const coverX = padX;
  const coverY = padTop;
  ctx.save();
  drawRoundedRect(ctx, coverX, coverY, coverSize, coverSize, 16);
  ctx.clip();
  if (options.coverImage && options.coverImage.naturalWidth > 0) {
    ctx.drawImage(options.coverImage, coverX, coverY, coverSize, coverSize);
  } else {
    ctx.fillStyle = isPaper ? 'rgba(15, 23, 42, 0.08)' : 'rgba(255, 255, 255, 0.12)';
    ctx.fillRect(coverX, coverY, coverSize, coverSize);
    ctx.save();
    ctx.translate(coverX + coverSize / 2, coverY + coverSize / 2);
    const noteColor = isPaper ? 'rgba(24, 26, 31, 0.48)' : 'rgba(248, 250, 252, 0.68)';
    ctx.strokeStyle = noteColor;
    ctx.fillStyle = noteColor;
    ctx.lineWidth = 3.2;
    ctx.lineCap = 'round';
    ctx.lineJoin = 'round';
    ctx.beginPath();
    ctx.moveTo(-4, 10);
    ctx.lineTo(-4, -14);
    ctx.lineTo(14, -18);
    ctx.lineTo(14, 6);
    ctx.stroke();
    ctx.beginPath();
    ctx.ellipse(-9, 10, 6, 4.5, -0.3, 0, Math.PI * 2);
    ctx.fill();
    ctx.beginPath();
    ctx.ellipse(9, 6, 6, 4.5, -0.3, 0, Math.PI * 2);
    ctx.fill();
    ctx.restore();
  }
  ctx.restore();

  const textX = coverX + coverSize + 24;
  const textMaxW = contentWidth - coverSize - 24;
  ctx.textBaseline = 'top';
  ctx.fillStyle = isPaper ? '#181a1f' : '#f8fafc';
  ctx.font = `700 28px ${FONT_STACK}`;
  const titleRows = wrapCanvasText(ctx, options.title || '未知曲目', textMaxW);
  ctx.fillText(titleRows[0] || '未知曲目', textX, coverY + 12);

  ctx.fillStyle = isPaper ? 'rgba(24, 26, 31, 0.62)' : 'rgba(248, 250, 252, 0.68)';
  ctx.font = `500 20px ${FONT_STACK}`;
  const artistRows = wrapCanvasText(ctx, options.artist || '未知歌手', textMaxW);
  ctx.fillText(artistRows[0] || '未知歌手', textX, coverY + 50);

  // Lyrics body
  let cursorY = padTop + headerHeight + 48;
  for (let i = 0; i < measuredBlocks.length; i++) {
    const block = measuredBlocks[i];
    ctx.fillStyle = isPaper ? '#15181e' : '#ffffff';
    ctx.font = `700 ${lyricFontSize}px ${FONT_STACK}`;
    for (const row of block.mainRows) {
      ctx.fillText(row, padX, cursorY);
      cursorY += lyricLineHeight;
    }
    if (block.transRows.length) {
      cursorY += 8;
      ctx.fillStyle = isPaper ? 'rgba(21, 24, 30, 0.62)' : 'rgba(255, 255, 255, 0.72)';
      ctx.font = `500 ${transFontSize}px ${FONT_STACK}`;
      for (const row of block.transRows) {
        ctx.fillText(row, padX, cursorY);
        cursorY += transLineHeight;
      }
    }
    if (i < measuredBlocks.length - 1) cursorY += 30;
  }

  // Footer
  const footerY = height - padBottom - 26;
  ctx.strokeStyle = isPaper ? 'rgba(15, 23, 42, 0.08)' : 'rgba(255, 255, 255, 0.14)';
  ctx.lineWidth = 1.5;
  ctx.beginPath();
  ctx.moveTo(padX, footerY - 22);
  ctx.lineTo(width - padX, footerY - 22);
  ctx.stroke();

  ctx.fillStyle = isPaper ? 'rgba(21, 24, 30, 0.45)' : 'rgba(255, 255, 255, 0.5)';
  ctx.font = `600 18px ${FONT_STACK}`;
  ctx.fillText('Musxi Player', padX, footerY);

  return canvas.toDataURL('image/png');
}
