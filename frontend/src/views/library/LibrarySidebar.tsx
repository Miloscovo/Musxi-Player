import { Fragment, useEffect, useId, useRef, useState } from 'react';
import { ExtensionIcon } from '../../components/ExtensionIcon';
import LiquidGlassSurface from '../../components/LiquidGlassSurface';
import UpdateNotice from '../../components/UpdateNotice';
import { Button } from '../../components/ui/button';
import { Popover, PopoverAnchor, PopoverContent, PopoverTrigger } from '../../components/ui/popover';
import { Sidebar, SidebarRail } from '../../components/ui/sidebar';
import type { AppUpdates } from '../../composables/useAppUpdates';
import {
  safeImage,
  type BuiltinMusicPlatform as MusicPlatform,
  type LibraryState,
} from '../../native/library';
import {
  readSidebarSublistOpen,
  writeSidebarSublistOpen,
  type SidebarChildItem,
  type SidebarGroupSection,
  type SidebarPrimaryId,
} from '../../viewmodels/sidebarNavigation';

export interface LibrarySidebarProps {
  groups: SidebarGroupSection[];
  state: LibraryState | null;
  accountStatus?: string;
  liquidGlass?: boolean;
  updates?: AppUpdates;
  hideUpdateDot?: boolean;
  onOpenUpdates?: () => void;
  onOpenAccountManager: () => void;
  onSelectPrimary: (id: SidebarPrimaryId) => void;
  onSelectChild: (item: SidebarChildItem) => void;
}

const SIDEBAR_PLATFORMS: MusicPlatform[] = ['netease', 'qq', 'kugou'];

function PrimaryIcon({ id }: { id: SidebarPrimaryId }) {
  switch (id) {
    case 'discovery':
      return (
        <svg className="icon" viewBox="0 0 24 24" aria-hidden="true">
          <circle cx="10" cy="10" r="6.5" fill="none" stroke="currentColor" strokeWidth="1.8" />
          <path d="m15 15 6 6" stroke="currentColor" strokeWidth="1.8" />
        </svg>
      );
    case 'library':
      return (
        <svg className="icon" viewBox="0 0 24 24" aria-hidden="true">
          <path
            d="M10 18V5l10-2v13"
            fill="none"
            stroke="currentColor"
            strokeWidth="1.8"
            strokeLinejoin="round"
          />
          <circle cx="7" cy="18" r="3" fill="currentColor" />
          <circle cx="17" cy="16" r="3" fill="currentColor" />
        </svg>
      );
    case 'recent':
      return (
        <svg
          className="icon"
          viewBox="0 0 24 24"
          aria-hidden="true"
          fill="none"
          stroke="currentColor"
          strokeWidth="1.8"
          strokeLinecap="round"
          strokeLinejoin="round"
        >
          <circle cx="12" cy="12" r="9" />
          <path d="M12 7v5l4 2" />
        </svg>
      );
    case 'extensions':
      return <ExtensionIcon className="icon" />;
    case 'settings':
      return (
        <svg
          className="icon"
          viewBox="0 0 24 24"
          aria-hidden="true"
          fill="none"
          stroke="currentColor"
          strokeWidth="1.65"
          strokeLinecap="round"
          strokeLinejoin="round"
        >
          <path d="M12.22 2h-.44a2 2 0 0 0-2 2v.18a2 2 0 0 1-1 1.73l-.43.25a2 2 0 0 1-2 0l-.15-.08a2 2 0 0 0-2.73.73l-.22.38a2 2 0 0 0 .73 2.73l.15.09a2 2 0 0 1 1 1.73v.5a2 2 0 0 1-1 1.73l-.15.09a2 2 0 0 0-.73 2.73l.22.38a2 2 0 0 0 2.73.73l.15-.08a2 2 0 0 1 2 0l.43.25a2 2 0 0 1 1 1.73V20a2 2 0 0 0 2 2h.44a2 2 0 0 0 2-2v-.18a2 2 0 0 1 1-1.73l.43-.25a2 2 0 0 1 2 0l.15.08a2 2 0 0 0 2.73-.73l.22-.38a2 2 0 0 0-.73-2.73l-.15-.09a2 2 0 0 1-1-1.73v-.5a2 2 0 0 1 1-1.73l.15-.09a2 2 0 0 0 .73-2.73l-.22-.38a2 2 0 0 0-2.73-.73l-.15.08a2 2 0 0 1-2 0l-.43-.25a2 2 0 0 1-1-1.73V4a2 2 0 0 0-2-2z" />
          <circle cx="12" cy="12" r="3" />
        </svg>
      );
  }
}

function ChildIcon({ item }: { item: SidebarChildItem }) {
  if (item.kind === 'library-section') {
    const path =
      item.section === 'created'
        ? 'M12 8v8M8 12h8M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0Z'
        : item.section === 'saved'
          ? 'm12 3 2.8 5.7 6.3.9-4.6 4.5 1.1 6.3-5.6-3-5.6 3 1.1-6.3L3 9.6l6.3-.9L12 3Z'
          : 'M3 7V5a2 2 0 0 1 2-2h5l2 3h7a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7Z';
    return (
      <svg className="sidebar-subitem-icon" viewBox="0 0 24 24" aria-hidden="true">
        <path d={path} />
      </svg>
    );
  }

  if (item.playlistId === 'musxi:cloud-favorites') {
    return (
      <svg className="sidebar-subitem-icon" viewBox="0 0 24 24" aria-hidden="true">
        <path d="M20.8 4.6a5.5 5.5 0 0 0-7.8 0L12 5.7l-1.1-1.1a5.5 5.5 0 0 0-7.8 7.8L12 21l8.8-8.6a5.5 5.5 0 0 0 0-7.8Z" />
      </svg>
    );
  }

  return (
    <svg className="sidebar-subitem-icon" viewBox="0 0 24 24" aria-hidden="true">
      <path d="M9 18V6l11-2v12" />
      <circle cx="6.5" cy="18" r="2.5" />
      <circle cx="17.5" cy="16" r="2.5" />
    </svg>
  );
}

function getLocalStorage(): Storage | null {
  try {
    return typeof localStorage !== 'undefined' ? localStorage : null;
  } catch {
    return null;
  }
}

export default function LibrarySidebar({
  groups,
  state,
  liquidGlass,
  updates,
  hideUpdateDot = false,
  onOpenUpdates,
  onOpenAccountManager,
  accountStatus,
  onSelectPrimary,
  onSelectChild,
}: LibrarySidebarProps) {
  const [sublistOpen, setSublistOpen] = useState<boolean>(() =>
    readSidebarSublistOpen(getLocalStorage(), true),
  );
  const [updatePopoverOpen, setUpdatePopoverOpen] = useState(false);
  const updateAvailable = !hideUpdateDot && !!updates?.notify && !!updates.state?.latest;
  const lastReleaseId = useRef<string>('');
  const settingsNavRef = useRef<HTMLButtonElement>(null);
  const restoreSettingsFocusRef = useRef(false);
  useEffect(() => {
    const releaseId = updates?.state?.latest?.releaseId ?? '';
    if (!updateAvailable) {
      setUpdatePopoverOpen(false);
      lastReleaseId.current = '';
      if (restoreSettingsFocusRef.current) {
        restoreSettingsFocusRef.current = false;
        const frame = requestAnimationFrame(() => settingsNavRef.current?.focus({ preventScroll: true }));
        return () => cancelAnimationFrame(frame);
      }
      return;
    }
    if (lastReleaseId.current && lastReleaseId.current !== releaseId) {
      setUpdatePopoverOpen(false);
    }
    lastReleaseId.current = releaseId;
  }, [updateAvailable, updates?.state?.latest?.releaseId]);

  const toggleSublist = () => {
    const next = !sublistOpen;
    setSublistOpen(next);
    writeSidebarSublistOpen(getLocalStorage(), next);
  };

  const accountDescriptionId = useId();
  const accountStates = SIDEBAR_PLATFORMS.map(platform => {
    const entry = state?.accounts?.find(a => a.platform === platform);
    const connected = entry?.connected ?? (platform === 'kugou' && !!state?.connected);
    const avatar = connected
      ? safeImage(entry?.avatar || (platform === 'kugou' ? state?.avatar || '' : ''))
      : '';
    return { platform, connected, avatar, user: entry?.user || '' };
  });
  const connectedAccounts = accountStates.filter(item => item.connected);
  const primaryAccount = connectedAccounts[0] ?? null;
  const pillAvatar = primaryAccount?.avatar || '';
  const pillTitle = primaryAccount?.user || (connectedAccounts.length ? '已登录账号' : '登录音乐平台');
  const pillSubtitle = accountStatus || (connectedAccounts.length
    ? `${connectedAccounts.length} 个平台已连接`
    : '网易云 · QQ · 酷狗');

  return (
    <>
      <Sidebar asChild>
        <aside className="sidebar" aria-label="主导航">
          {liquidGlass && <LiquidGlassSurface />}
          {groups.map(group => (
            <Fragment key={group.id}>
              {group.pushToBottom && <div className="sidebar-spacer" aria-hidden="true" />}
              <div className="sidebar-group-label" data-sidebar-group={group.id}>
                {group.label}
              </div>
              {group.items.map(item => (
                <Fragment key={item.id}>
                  {/* Level-1 nav buttons remain direct children of .sidebar for smoke.ts compatibility. */}
                  {item.id === 'settings' && updateAvailable && updates ? (
                    <Popover open={updatePopoverOpen} onOpenChange={setUpdatePopoverOpen}>
                      <PopoverAnchor asChild>
                        <div className="sidebar-settings-row">
                          <Button
                            ref={settingsNavRef}
                            variant="unstyled"
                            data-sidebar-item={item.id}
                            data-level="1"
                            className={[item.className, item.active ? 'selected' : '']
                              .filter(Boolean)
                              .join(' ')}
                            aria-label={item.ariaLabel}
                            aria-pressed={item.ariaPressed}
                            aria-current={item.active ? 'page' : undefined}
                            onClick={() => onSelectPrimary(item.id)}
                          >
                            <PrimaryIcon id={item.id} />
                            <span className="sidebar-item-label">{item.label}</span>
                          </Button>
                          <PopoverTrigger asChild>
                            <Button
                              variant="unstyled"
                              type="button"
                              className="sidebar-update-dot"
                              aria-label={`发现新版本 ${updates.state?.latest?.version ?? ''}，点击查看`}
                              title={`发现新版本 ${updates.state?.latest?.version ?? ''}`}
                            >
                              <span aria-hidden="true" />
                            </Button>
                          </PopoverTrigger>
                        </div>
                      </PopoverAnchor>
                      <PopoverContent
                        side="right"
                        align="end"
                        sideOffset={10}
                        className="update-notice-popover"
                      >
                        <UpdateNotice
                          updates={updates}
                          onDetails={() => onOpenUpdates?.()}
                          onClosePopover={() => setUpdatePopoverOpen(false)}
                          onDismiss={() => {
                            restoreSettingsFocusRef.current = true;
                            setUpdatePopoverOpen(false);
                          }}
                        />
                      </PopoverContent>
                    </Popover>
                  ) : (
                    <Button
                      ref={item.id === 'settings' ? settingsNavRef : undefined}
                      variant="unstyled"
                      data-sidebar-item={item.id}
                      data-level="1"
                      className={[item.className, item.active ? 'selected' : '']
                        .filter(Boolean)
                        .join(' ')}
                      aria-label={item.ariaLabel}
                      aria-pressed={item.ariaPressed}
                      aria-current={item.active ? 'page' : undefined}
                      onClick={() => onSelectPrimary(item.id)}
                    >
                      <PrimaryIcon id={item.id} /> {item.label}
                    </Button>
                  )}
                  {item.collapsibleChildren && (
                    <div
                      className="sidebar-sublist-wrap"
                      data-expanded={sublistOpen ? 'true' : 'false'}
                    >
                      <Button
                        variant="unstyled"
                        className="sidebar-sublist-toggle"
                        aria-expanded={sublistOpen}
                        aria-controls={item.collapsibleChildren.id}
                        onClick={toggleSublist}
                      >
                        <span>{item.collapsibleChildren.toggleLabel}</span>
                        <svg
                          className="sidebar-chevron"
                          viewBox="0 0 24 24"
                          aria-hidden="true"
                          fill="none"
                          stroke="currentColor"
                          strokeWidth="2"
                          strokeLinecap="round"
                          strokeLinejoin="round"
                        >
                          <path d="m9 6 6 6-6 6" />
                        </svg>
                      </Button>
                      {sublistOpen && (
                        <div
                          id={item.collapsibleChildren.id}
                          className="sidebar-sublist"
                          role="group"
                          aria-label={item.collapsibleChildren.ariaLabel}
                        >
                          {item.collapsibleChildren.items.map(child => (
                            <Button
                              key={child.id}
                              variant="unstyled"
                              className={`sidebar-subitem${child.active ? ' selected' : ''}`}
                              data-level="2"
                              data-child-kind={child.kind}
                              disabled={child.disabled}
                              title={child.kind === 'playlist' ? child.title ?? child.label : child.label}
                              aria-current={child.active ? 'page' : undefined}
                              onClick={() => onSelectChild(child)}
                            >
                              <ChildIcon item={child} />
                              <span className="sidebar-subitem-label">{child.label}</span>
                            </Button>
                          ))}
                        </div>
                      )}
                    </div>
                  )}
                </Fragment>
              ))}
            </Fragment>
          ))}
          <div className="sidebar-account-footer">
            <Button
              variant="unstyled"
              className="sidebar-account-pill"
              aria-label="账号管理"
              aria-describedby={accountDescriptionId}
              title="管理音乐平台账号"
              onClick={onOpenAccountManager}
            >
              <span className="sidebar-account-avatar" aria-hidden="true">
                {pillAvatar ? (
                  <img src={pillAvatar} alt="" />
                ) : (
                  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round">
                    <circle cx="12" cy="8.5" r="3.5" />
                    <path d="M5 19.5c1.4-3.3 4-5 7-5s5.6 1.7 7 5" />
                  </svg>
                )}
              </span>
              <span className="sidebar-account-meta" id={accountDescriptionId}>
                <strong>{pillTitle}</strong>
                <small>{pillSubtitle}</small>
              </span>
              <span className="sidebar-account-dots" aria-hidden="true">
                {accountStates.map(item => (
                  <i key={item.platform} data-connected={item.connected ? 'true' : undefined} />
                ))}
              </span>
            </Button>
          </div>
        </aside>
      </Sidebar>
      <SidebarRail />
    </>
  );
}
