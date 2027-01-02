import { useEffect, useMemo, useRef, useState } from 'react';
import type { LyricsLine } from '../../native/library';
import {
  defaultShareSelection,
  renderLyricsShareCard,
  SHARE_CARD_MAX_LINES,
  toggleShareLineSelection,
  type ShareCardStyle,
} from '../../composables/lyricsShareCard';
import { Button } from '../ui/button';
import { Dialog, DialogContent, DialogDescription, DialogTitle } from '../ui/dialog';
import { SegmentedControl } from '../ui/segmented-control';

export interface LyricsShareDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  title: string;
  artist: string;
  lines: readonly LyricsLine[];
  activeIndex: number;
  hasTranslation: boolean;
  defaultShowTranslation: boolean;
  coverDataUrl?: string;
  accentPrimary?: string;
  accentSecondary?: string;
}

function dataUrlToBlob(dataUrl: string): Blob | null {
  try {
    const comma = dataUrl.indexOf(',');
    if (comma < 0) return null;
    const header = dataUrl.slice(0, comma);
    const mimeMatch = /data:([^;]+)/.exec(header);
    const binary = atob(dataUrl.slice(comma + 1));
    const bytes = new Uint8Array(binary.length);
    for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
    return new Blob([bytes], { type: mimeMatch?.[1] || 'image/png' });
  } catch {
    return null;
  }
}

export default function LyricsShareDialog({
  open,
  onOpenChange,
  title,
  artist,
  lines,
  activeIndex,
  hasTranslation,
  defaultShowTranslation,
  coverDataUrl = '',
  accentPrimary,
  accentSecondary,
}: LyricsShareDialogProps) {
  const [selected, setSelected] = useState<number[]>(() => defaultShareSelection(lines, activeIndex));
  const [style, setStyle] = useState<ShareCardStyle>('aurora');
  const [showTranslation, setShowTranslation] = useState(defaultShowTranslation);
  const [coverImg, setCoverImg] = useState<HTMLImageElement | null>(null);
  const [previewUrl, setPreviewUrl] = useState('');
  const [feedback, setFeedback] = useState('');
  const listRef = useRef<HTMLDivElement>(null);
  const activeIndexRef = useRef(activeIndex);
  activeIndexRef.current = activeIndex;
  const defaultShowTranslationRef = useRef(defaultShowTranslation);
  defaultShowTranslationRef.current = defaultShowTranslation;

  useEffect(() => {
    if (!open) return;
    setSelected(defaultShareSelection(lines, activeIndexRef.current));
    setShowTranslation(defaultShowTranslationRef.current);
    setFeedback('');
    const raf = requestAnimationFrame(() => {
      const selectedItem = listRef.current?.querySelector<HTMLElement>('.lyrics-share-line-item[aria-pressed="true"]');
      selectedItem?.scrollIntoView({ block: 'center' });
    });
    return () => cancelAnimationFrame(raf);
  }, [open, lines]);

  useEffect(() => {
    if (!open || !coverDataUrl) {
      setCoverImg(null);
      return;
    }
    let alive = true;
    const img = new Image();
    img.onload = () => { if (alive) setCoverImg(img); };
    img.onerror = () => { if (alive) setCoverImg(null); };
    img.src = coverDataUrl;
    return () => { alive = false; };
  }, [open, coverDataUrl]);

  const pickedLines = useMemo(
    () =>
      selected
        .filter(i => i >= 0 && i < lines.length)
        .map(i => ({ index: i, text: lines[i].text, translation: lines[i].translation })),
    [selected, lines],
  );

  useEffect(() => {
    if (!open || !pickedLines.length) {
      setPreviewUrl('');
      return;
    }
    const url = renderLyricsShareCard({
      style,
      title,
      artist,
      lines: pickedLines,
      showTranslation: hasTranslation && showTranslation,
      coverImage: coverImg,
      accentPrimary,
      accentSecondary,
    });
    setPreviewUrl(url);
  }, [open, style, title, artist, pickedLines, hasTranslation, showTranslation, coverImg, accentPrimary, accentSecondary]);

  const handleSave = () => {
    if (!previewUrl) return;
    const safeName = (title || 'musxi-lyrics').replace(/[\\/:*?"<>|]+/g, '_').slice(0, 60);
    const link = document.createElement('a');
    link.href = previewUrl;
    link.download = `${safeName}.png`;
    document.body.appendChild(link);
    link.click();
    link.remove();
    setFeedback('已导出 PNG 卡片');
  };

  const handleCopy = async () => {
    if (!previewUrl) return;
    const blob = dataUrlToBlob(previewUrl);
    try {
      if (blob && typeof ClipboardItem !== 'undefined' && navigator.clipboard?.write) {
        await navigator.clipboard.write([new ClipboardItem({ 'image/png': blob })]);
        setFeedback('已复制图片到剪贴板');
        return;
      }
    } catch {
      // Fall through to honest guidance.
    }
    setFeedback('当前环境不支持直接复制图片，请点击“保存 PNG”');
  };

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="lyrics-share-dialog" aria-label="生成歌词分享卡片">
        <div className="lyrics-share-head">
          <div>
            <DialogTitle>歌词分享卡片</DialogTitle>
            <DialogDescription>选择 1～{SHARE_CARD_MAX_LINES} 句歌词生成高清图片，纯本地渲染。</DialogDescription>
          </div>
          <Button variant="ghost" size="icon-sm" className="lyrics-share-close" aria-label="关闭" title="关闭" onClick={() => onOpenChange(false)}>
            <svg viewBox="0 0 24 24" aria-hidden="true" width="16" height="16" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round">
              <path d="m6 6 12 12M18 6 6 18" />
            </svg>
          </Button>
        </div>
        <div className="lyrics-share-body">
          <div className="lyrics-share-controls">
            <div className="appearance-mode">
              <h3 id="share-style-label">卡片风格</h3>
              <SegmentedControl
                ariaLabelledBy="share-style-label"
                value={style}
                onChange={setStyle}
                options={[
                  { id: 'aurora', label: '封面流光' },
                  { id: 'dark', label: '深色典雅' },
                  { id: 'paper', label: '浅色纸感' },
                ]}
              />
            </div>
            {hasTranslation && (
              <label className="lyrics-share-trans">
                <input
                  type="checkbox"
                  checked={showTranslation}
                  onChange={event => setShowTranslation(event.currentTarget.checked)}
                />
                <span>同时显示译文</span>
              </label>
            )}
            <div ref={listRef} className="lyrics-share-lines" role="group" aria-label="选择歌词行">
              {lines.map((line, index) => {
                const text = line.text.trim();
                if (!text) return null;
                const checked = selected.includes(index);
                const disabled = !checked && selected.length >= SHARE_CARD_MAX_LINES;
                return (
                  <Button
                    key={index}
                    variant="unstyled"
                    type="button"
                    className="lyrics-share-line-item"
                    aria-pressed={checked}
                    disabled={disabled}
                    onClick={() => setSelected(prev => toggleShareLineSelection(prev, index))}
                  >
                    <span className="lyrics-share-check" aria-hidden="true">{checked ? '✓' : ''}</span>
                    <span className="lyrics-share-line-text">
                      <strong>{text}</strong>
                      {hasTranslation && line.translation && <small>{line.translation}</small>}
                    </span>
                  </Button>
                );
              })}
            </div>
          </div>
          <div className="lyrics-share-preview-col">
            <div className="lyrics-share-preview-frame">
              {previewUrl ? (
                <img src={previewUrl} alt="歌词分享卡片预览" />
              ) : (
                <p>正在生成预览…</p>
              )}
            </div>
            <div className="lyrics-share-actions">
              {feedback && <span className="lyrics-share-feedback" role="status">{feedback}</span>}
              <Button variant="secondary" disabled={!previewUrl} onClick={() => void handleCopy()}>复制图片</Button>
              <Button disabled={!previewUrl} onClick={handleSave}>保存 PNG</Button>
            </div>
          </div>
        </div>
      </DialogContent>
    </Dialog>
  );
}
