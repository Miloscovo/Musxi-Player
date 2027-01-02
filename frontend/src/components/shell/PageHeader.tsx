import type { FormEvent } from 'react';
import { Button } from '../ui/button';
import { Select } from '../ui/select';
import type { PageHeaderSpec } from '../../viewmodels/shellNavigation';
import { PageToolbar } from '../../views/PageSession';

export interface PageHeaderProps {
  spec: PageHeaderSpec;
  compactNavOnly?: boolean;
  onBack: () => void;
  onClearRecent: () => void;
  clearRecentDisabled: boolean;
  onPlayPlaylist: () => void;
  playPlaylistDisabled: boolean;
  onRescanLocal: () => void;
  rescanLocalDisabled: boolean;
  rescanningLabel: string;
  onSyncLibrary?: () => void;
  syncLibraryVisible?: boolean;
  syncLibraryDisabled?: boolean;
  extensionHeaderActionsRef?: (node: HTMLDivElement | null) => void;
  searchValue: string;
  onSearchChange: (value: string) => void;
  onSearchSubmit: () => void;
  onSearchClear: () => void;
  searchDisabled: boolean;
  musicSources: { id: string; name: string }[];
  searchSource: string;
  onSearchSourceChange: (source: string) => void;
}

export default function PageHeader({
  spec,
  compactNavOnly = false,
  onBack,
  onClearRecent,
  clearRecentDisabled,
  onPlayPlaylist,
  playPlaylistDisabled,
  onRescanLocal,
  rescanLocalDisabled,
  rescanningLabel,
  onSyncLibrary,
  syncLibraryVisible = false,
  syncLibraryDisabled = false,
  extensionHeaderActionsRef,
  searchValue,
  onSearchChange,
  onSearchSubmit,
  onSearchClear,
  searchDisabled,
  musicSources,
  searchSource,
  onSearchSourceChange,
}: PageHeaderProps) {
  if (!spec.visible) return null;

  if (compactNavOnly) {
    return (
      <header className="playlist-header playlist-nav-bar">
        <div className="page-heading">
          {spec.backButton && (
            <Button
              variant="unstyled"
              className="back-button"
              aria-label={spec.backButton.ariaLabel}
              onClick={onBack}
            >
              <svg className="icon" viewBox="0 0 24 24" aria-hidden="true">
                <path
                  d="m15 5-7 7 7 7"
                  fill="none"
                  stroke="currentColor"
                  strokeWidth="2"
                  strokeLinecap="round"
                  strokeLinejoin="round"
                />
              </svg>
            </Button>
          )}
          <span className="playlist-nav-label">返回</span>
        </div>
      </header>
    );
  }

  const isDiscoverySearch = spec.searchMode === 'discovery';

  const handleSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (searchDisabled) return;
    onSearchSubmit();
  };

  return (
    <header className={spec.headerClassName || undefined}>
      <div className="page-heading">
        {spec.backButton && (
          <Button
            variant="unstyled"
            className="back-button"
            aria-label={spec.backButton.ariaLabel}
            onClick={onBack}
          >
            <svg className="icon" viewBox="0 0 24 24" aria-hidden="true">
              <path
                d="m15 5-7 7 7 7"
                fill="none"
                stroke="currentColor"
                strokeWidth="2"
                strokeLinecap="round"
                strokeLinejoin="round"
              />
            </svg>
          </Button>
        )}
        <h1 tabIndex={spec.titleTabIndex} className={spec.titleClassName || undefined}>
          {spec.title}
        </h1>
      </div>
      <div
        className="header-actions"
        ref={spec.attachExtensionActionsRef ? extensionHeaderActionsRef : undefined}
      >
        {spec.showPageToolbar && <PageToolbar />}
        {spec.showSyncLibrary && syncLibraryVisible && onSyncLibrary && (
          <Button
            variant="unstyled"
            className="playlist-play-button"
            disabled={syncLibraryDisabled}
            aria-label="同步歌单"
            onClick={onSyncLibrary}
          >
            {syncLibraryDisabled ? '同步中…' : '同步歌单'}
          </Button>
        )}
        {spec.showClearRecent && (
          <Button
            variant="unstyled"
            className="playlist-play-button"
            disabled={clearRecentDisabled}
            onClick={onClearRecent}
          >
            清空记录
          </Button>
        )}
        {spec.showPlayPlaylist && (
          <Button
            variant="unstyled"
            className="playlist-play-button"
            aria-label="播放歌单"
            title="播放歌单"
            disabled={playPlaylistDisabled}
            onClick={onPlayPlaylist}
          >
            <svg viewBox="0 0 24 24" aria-hidden="true">
              <path d="M8.5 5.5v13L19 12z" />
            </svg>
            <span>播放</span>
          </Button>
        )}
        {spec.showRescanLocal && (
          <Button
            variant="unstyled"
            className="playlist-play-button"
            disabled={rescanLocalDisabled}
            aria-live="polite"
            onClick={onRescanLocal}
          >
            {rescanningLabel}
          </Button>
        )}
        {spec.searchMode !== 'none' && (
          <form className="collection-search" onSubmit={handleSubmit}>
            {isDiscoverySearch && musicSources.length > 0 && (
              <Select
                aria-label="搜索音源"
                className="collection-search-source tw:h-[26px] tw:min-w-[88px] tw:max-w-[128px] tw:rounded-none tw:border-0 tw:border-r tw:border-[var(--border-subtle)] tw:bg-transparent tw:pr-2 tw:pl-0.5 tw:text-[12.5px]"
                value={searchSource}
                options={[
                  { value: '', label: '内置音源' },
                  ...musicSources.map(source => ({ value: source.id, label: source.name })),
                ]}
                onValueChange={onSearchSourceChange}
              />
            )}
            <Button
              variant="unstyled"
              type="submit"
              disabled={searchDisabled}
              aria-label="搜索"
            >
              <svg className="icon" viewBox="0 0 24 24" aria-hidden="true">
                <circle
                  cx="10.8"
                  cy="10.8"
                  r="6.6"
                  fill="none"
                  stroke="currentColor"
                  strokeWidth="2"
                />
                <path
                  d="m16 16 5 5"
                  fill="none"
                  stroke="currentColor"
                  strokeWidth="2"
                  strokeLinecap="round"
                />
              </svg>
            </Button>
            <input
              id="collection-search-input"
              name="q"
              value={searchValue}
              onChange={event => onSearchChange(event.currentTarget.value)}
              maxLength={120}
              placeholder={
                isDiscoverySearch
                  ? '搜索歌曲、歌手或专辑…'
                  : '搜索此列表中的歌曲、歌手或专辑…'
              }
              aria-label="搜索歌曲、歌手或专辑"
            />
            {searchValue && (
              <Button
                variant="unstyled"
                type="button"
                className="search-clear"
                aria-label="清除搜索内容"
                title="清除搜索内容"
                onClick={event => {
                  onSearchClear();
                  event.currentTarget.form?.querySelector('input')?.focus();
                }}
              >
                <svg viewBox="0 0 24 24" aria-hidden="true">
                  <path
                    d="m6 6 12 12M18 6 6 18"
                    fill="none"
                    stroke="currentColor"
                    strokeWidth="2"
                    strokeLinecap="round"
                  />
                </svg>
              </Button>
            )}
          </form>
        )}
      </div>
    </header>
  );
}
