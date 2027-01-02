import { useEffect, useMemo, useRef, useState, type KeyboardEvent } from 'react';
import { filterCommandItems, type CommandItem } from '../composables/commandPalette';
import { Dialog, DialogContent, DialogDescription, DialogTitle } from './ui/dialog';

export interface CommandPaletteProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  items: readonly CommandItem[];
  onFallbackSearch?: (query: string) => void;
}

export default function CommandPalette({
  open,
  onOpenChange,
  items,
  onFallbackSearch,
}: CommandPaletteProps) {
  const [query, setQuery] = useState('');
  const [activeIndex, setActiveIndex] = useState(0);
  const inputRef = useRef<HTMLInputElement>(null);
  const listRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return;
    setQuery('');
    setActiveIndex(0);
    const frame = requestAnimationFrame(() => inputRef.current?.focus({ preventScroll: true }));
    return () => cancelAnimationFrame(frame);
  }, [open]);

  const filtered = useMemo(
    () => filterCommandItems(items, query, onFallbackSearch),
    [items, query, onFallbackSearch],
  );

  useEffect(() => {
    setActiveIndex(prev => (filtered.length ? Math.min(prev, filtered.length - 1) : 0));
  }, [filtered.length]);

  useEffect(() => {
    if (!open) return;
    const row = listRef.current?.querySelector<HTMLElement>(`[data-cmd-index="${activeIndex}"]`);
    row?.scrollIntoView({ block: 'nearest' });
  }, [activeIndex, open, filtered]);

  const runItem = (item?: CommandItem) => {
    if (!item) return;
    onOpenChange(false);
    item.run();
  };

  const handleKeyDown = (event: KeyboardEvent<HTMLInputElement>) => {
    if (!filtered.length) return;
    if (event.key === 'ArrowDown') {
      event.preventDefault();
      setActiveIndex(prev => (prev + 1) % filtered.length);
    } else if (event.key === 'ArrowUp') {
      event.preventDefault();
      setActiveIndex(prev => (prev - 1 + filtered.length) % filtered.length);
    } else if (event.key === 'Home') {
      event.preventDefault();
      setActiveIndex(0);
    } else if (event.key === 'End') {
      event.preventDefault();
      setActiveIndex(filtered.length - 1);
    } else if (event.key === 'Enter') {
      event.preventDefault();
      runItem(filtered[activeIndex]);
    }
  };

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="command-palette-dialog" aria-label="全局命令面板">
        <DialogTitle className="tw:sr-only">全局命令面板</DialogTitle>
        <DialogDescription className="tw:sr-only">输入关键词跳转页面、打开歌单或切换外观设置</DialogDescription>
        <div className="command-palette-input-wrap">
          <svg className="command-palette-search-icon" viewBox="0 0 24 24" aria-hidden="true">
            <circle cx="10.8" cy="10.8" r="6.6" fill="none" stroke="currentColor" strokeWidth="2" />
            <path d="m16 16 5 5" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" />
          </svg>
          <input
            ref={inputRef}
            id="command-palette-input"
            name="commandQuery"
            type="text"
            className="command-palette-input"
            value={query}
            placeholder="跳转歌单、切换主题、控制播放，或直接搜索歌曲…"
            aria-label="命令或搜索关键词"
            onChange={event => {
              setQuery(event.currentTarget.value);
              setActiveIndex(0);
            }}
            onKeyDown={handleKeyDown}
          />
          <kbd className="command-palette-kbd">Esc</kbd>
        </div>
        <div ref={listRef} className="command-palette-list" role="listbox" aria-label="命令列表">
          {filtered.map((item, idx) => {
            const selected = idx === activeIndex;
            const prevGroup = idx > 0 ? filtered[idx - 1].group : null;
            return (
              <div key={item.id}>
                {prevGroup !== item.group && (
                  <div className="command-palette-group">{item.group}</div>
                )}
                <button
                  type="button"
                  role="option"
                  aria-selected={selected}
                  data-cmd-index={idx}
                  className={`command-palette-item${selected ? ' active' : ''}`}
                  onMouseEnter={() => setActiveIndex(idx)}
                  onClick={() => runItem(item)}
                >
                  <span className="command-palette-item-main">
                    <strong>{item.title}</strong>
                    {item.subtitle && <small>{item.subtitle}</small>}
                  </span>
                  {item.shortcut && <kbd className="command-palette-kbd">{item.shortcut}</kbd>}
                </button>
              </div>
            );
          })}
          {!filtered.length && (
            <div className="command-palette-empty" role="status">没有找到匹配的命令</div>
          )}
        </div>
      </DialogContent>
    </Dialog>
  );
}
