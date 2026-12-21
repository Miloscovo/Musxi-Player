import { Fragment, useState } from 'react';
import { PlatformIcon } from '../../components/AccountDialog';
import { ExtensionIcon } from '../../components/ExtensionIcon';
import LiquidGlassSurface from '../../components/LiquidGlassSurface';
import { Button } from '../../components/ui/button';
import { Sidebar, SidebarRail } from '../../components/ui/sidebar';
import {
  platformNames,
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
  liquidGlass?: boolean;
  onAccountClick: (platform: MusicPlatform, connected: boolean) => void;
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
  onAccountClick,
  onSelectPrimary,
  onSelectChild,
}: LibrarySidebarProps) {
  const [sublistOpen, setSublistOpen] = useState<boolean>(() =>
    readSidebarSublistOpen(getLocalStorage(), true),
  );

  const toggleSublist = () => {
    const next = !sublistOpen;
    setSublistOpen(next);
    writeSidebarSublistOpen(getLocalStorage(), next);
  };

  return (
    <>
      <Sidebar asChild>
        <aside className="sidebar" aria-label="主导航">
          {liquidGlass && <LiquidGlassSurface />}
          <div className="sidebar-accounts">
            {SIDEBAR_PLATFORMS.map(platform => {
              const entry = state?.accounts?.find(a => a.platform === platform);
              const connected = entry?.connected ?? (platform === 'kugou' && !!state?.connected);
              const avatar = connected
                ? safeImage(entry?.avatar || (platform === 'kugou' ? state?.avatar || '' : ''))
                : '';
              const label = platform === 'qq' ? 'QQ音乐' : platformNames[platform];
              return (
                <div className="sidebar-account" key={platform}>
                  <PlatformIcon platform={platform} />
                  <strong>{label}</strong>
                  <Button
                    variant="unstyled"
                    className="platform-avatar"
                    aria-label={`${label}账号管理`}
                    title={connected ? entry?.user || '已登录' : '未登录'}
                    onClick={() => onAccountClick(platform, connected)}
                  >
                    {avatar ? (
                      <img src={avatar} alt={`${label}用户头像`} />
                    ) : (
                      <span aria-hidden="true" />
                    )}
                  </Button>
                </div>
              );
            })}
          </div>
          {groups.map(group => (
            <Fragment key={group.id}>
              {group.pushToBottom && <div className="sidebar-spacer" aria-hidden="true" />}
              <div className="sidebar-group-label" data-sidebar-group={group.id}>
                {group.label}
              </div>
              {group.items.map(item => (
                <Fragment key={item.id}>
                  {/* Level-1 nav buttons remain direct children of .sidebar for smoke.ts compatibility. */}
                  <Button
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
        </aside>
      </Sidebar>
      <SidebarRail />
    </>
  );
}
