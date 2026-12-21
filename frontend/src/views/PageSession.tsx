import { createContext, useContext, useEffect, useRef, useState, type ReactNode } from 'react';
import { native } from '../native/client';
import type { ExtensionPackage, ExtensionPage, InstalledPackage, PageFeature } from '../native/extensions';
import type { PlayerState } from '../native/types';
import { usePlayerPosition, type PlayerMetaSnapshot } from '../stores/playerStore';
import { grantPage, permits, type PageGrant } from '../composables/pageAccess';
import { Button } from '../components/ui/button';
import { Checkbox } from '../components/ui/checkbox';
import { Popover, PopoverContent, PopoverTrigger } from '../components/ui/popover';
import { ContextMenuItem, ContextMenuSub, ContextMenuSubContent, ContextMenuSubTrigger } from '../components/ui/context-menu';
import ExtensionPageDialog from './ExtensionPageDialog';

interface OpenPage { item: ExtensionPackage; page: ExtensionPage; query: string; events: boolean }
interface Session {
  grants: PageGrant[];
  replace(id: string, grant?: PageGrant): void;
  reconcile(rows: InstalledPackage[]): void;
  open(item: ExtensionPackage, via?: 'ui.menu' | 'ui.toolbar', query?: string): void;
}
const Context = createContext<Session | null>(null);
export function usePageSession() {
  const value = useContext(Context);
  if (!value) throw new Error('Missing extension page session');
  return value;
}

export function PageSession({ children, playback }: { children: ReactNode; playback?: PlayerMetaSnapshot | PlayerState | null }) {
  const [grants, setGrants] = useState<PageGrant[]>([]);
  const [visible, setVisible] = useState<OpenPage>();
  const positionMs = usePlayerPosition(Boolean(visible?.events));
  const dialogPlayback: PlayerState | null = playback ? ('positionMs' in playback ? playback : { ...playback, positionMs }) : null;
  const [notice, setNotice] = useState('');
  const pending = useRef<AbortController | null>(null);
  useEffect(() => () => pending.current?.abort(), []);
  useEffect(() => {
    if (!notice) return;
    const timer = setTimeout(() => setNotice(''), 4000);
    return () => clearTimeout(timer);
  }, [notice]);
  function replace(id: string, grant?: PageGrant) {
    pending.current?.abort();
    setVisible(current => current?.item.id === id ? undefined : current);
    setGrants(old => [...old.filter(g => g.item.id !== id), ...(grant ? [grant] : [])]);
  }
  function reconcile(rows: InstalledPackage[]) {
    setGrants(old => old.filter(grant => rows.some(row => grant.features.every(feature => permits(grant, row, feature)))));
  }
  async function open(item: ExtensionPackage, via?: 'ui.menu' | 'ui.toolbar', query = '') {
    pending.current?.abort();
    const request = new AbortController();
    pending.current = request;
    setNotice('');
    try {
      const rows = await native.extensions.packages.list({ signal: request.signal });
      if (request.signal.aborted) return;
      reconcile(rows);
      const row = rows.find(entry => entry.package.id === item.id && entry.package.version === item.version);
      const grant = grants.find(entry => entry.item.id === item.id);
      if (!row?.page || (via && !permits(grant, row, via))) {
        setNotice('扩展页面或授权已变化，请在扩展页重新确认');
        return;
      }
      setVisible({ item: row.package, page: row.page, query: query.slice(0, 80), events: permits(grant, row, 'playback.events') });
    } catch {
      if (!request.signal.aborted) setNotice('无法读取扩展页面，请稍后重试');
    }
  }
  return <Context.Provider value={{ grants, replace, reconcile, open }}>
    {children}
    {notice && <div className="extension-page-notice" role="status">{notice}</div>}
    {visible && <ExtensionPageDialog {...visible} playback={visible.events ? dialogPlayback : undefined}
      close={() => setVisible(undefined)}/>}
  </Context.Provider>;
}

const labels: Record<PageFeature, string> = {
  'ui.menu': '歌曲菜单中按歌名筛选', 'ui.toolbar': '音乐库工具栏入口', 'playback.events': '页面打开时显示播放状态与进度',
};

export function PageControls({ item, page, disabled }: { item: ExtensionPackage; page: ExtensionPage; disabled: boolean }) {
  const { grants, open, replace } = usePageSession();
  const grant = grants.find(g => g.item.id === item.id && g.identity === page.access?.identity);
  return <>
    <Button variant="secondary" disabled={disabled} onClick={() => open(item)}>查看扩展页面</Button>
    {page.access && <Popover>
      <PopoverTrigger asChild><Button variant="secondary" disabled={disabled}>本次授权</Button></PopoverTrigger>
      <PopoverContent className="player-action-menu page-grants" aria-label="本次授权">
        <strong>{item.name} · 退出后失效</strong>
        {page.access.features.map(feature => {
          const selected = grant?.features ?? [];
          const checked = selected.includes(feature);
          return <label key={feature}><Checkbox checked={checked} disabled={disabled}
            onChange={() => replace(item.id, grantPage(item, page, checked
              ? selected.filter(key => key !== feature) : [...selected, feature]))}/>{labels[feature]}</label>;
        })}
        <Button variant="ghost" disabled={!grant || disabled} onClick={() => replace(item.id)}>撤销此扩展的全部授权</Button>
      </PopoverContent>
    </Popover>}
  </>;
}

export function PageToolbar() {
  const { grants, open } = usePageSession();
  const [shown, setShown] = useState(false);
  const choices = grants.filter(g => g.features.includes('ui.toolbar'));
  if (!choices.length) return null;
  return <Popover open={shown} onOpenChange={setShown}>
    <PopoverTrigger asChild><Button variant="secondary">扩展工具</Button></PopoverTrigger>
    <PopoverContent className="player-action-menu" aria-label="扩展工具">
      {choices.map(({ item }) => <Button key={item.id} variant="ghost" onClick={() => {
        setShown(false); open(item, 'ui.toolbar');
      }}>{item.name}</Button>)}
    </PopoverContent>
  </Popover>;
}

export function PageSongMenu({ name }: { name: string }) {
  const { grants, open } = usePageSession();
  const choices = grants.filter(g => g.features.includes('ui.menu'));
  if (!choices.length) return null;
  return <ContextMenuSub>
    <ContextMenuSubTrigger>在扩展页中查找</ContextMenuSubTrigger>
    <ContextMenuSubContent>
      {choices.map(({ item }) => <ContextMenuItem key={item.id}
        onSelect={() => open(item, 'ui.menu', name)}>{item.name}</ContextMenuItem>)}
    </ContextMenuSubContent>
  </ContextMenuSub>;
}
