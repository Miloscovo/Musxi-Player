import { useEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { ExtensionIcon } from '../components/ExtensionIcon';
import { Button } from '../components/ui/button';
import { Checkbox } from '../components/ui/checkbox';
import { Dialog, DialogContent, DialogDescription, DialogTitle } from '../components/ui/dialog';
import { Switch } from '../components/ui/switch';
import { isDemoMode } from '../demo/context';
import { native } from '../native/client';
import { isMusicSource, type ExtensionPackage, type ExtensionSnapshot, type InstalledPackage,
  type MusicSourceEntry, type PackagePreview } from '../native/extensions';
import type { ExtensionCatalog } from '../composables/useExtensionCatalog';
import { PageControls, usePageSession } from './PageSession';
import { prepareLocalExtension } from './localExtensionImport';

const client = native.extensions.packages;
type Confirmation =
  | { kind: 'install'; preview: PackagePreview }
  | { kind: 'rollback'; entry: ExtensionPackage; previous: string }
  | { kind: 'enable'; entry: ExtensionPackage; source: MusicSourceEntry }
  | { kind: 'remove'; entry: ExtensionPackage };

function sourceText(entry: Pick<ExtensionPackage, 'source' | 'publisher'>) {
  return entry.source === 'verified' ? `已验证发布者 · ${entry.publisher}` : '未验证来源';
}

function errorText(error: unknown) {
  return error instanceof Error ? error.message : '无法处理扩展包';
}

const musicStates = {
  disabled: '已停用', idle: '已启用，等待调用', starting: '正在启动',
  running: '运行中', stopping: '正在停止', failed: '运行已暂停',
};

export default function LocalExtensionPackages({ headerActions, catalog }: {
  headerActions: HTMLDivElement | null;
  catalog: ExtensionCatalog;
}) {
  const demo = isDemoMode();
  const { replace, reconcile } = usePageSession();
  const { snapshot, apply, refresh, packages: cachedPackages, setPackages } = catalog;
  const [installed, updateInstalled] = useState<InstalledPackage[] | null>(cachedPackages);
  const [busy, setBusy] = useState(cachedPackages === null);
  const [error, setError] = useState('');
  const [confirmation, setConfirmation] = useState<Confirmation | null>(null);
  const [keepData, setKeepData] = useState(true);
  const scope = useRef<AbortController | null>(null);
  const working = useRef(cachedPackages === null);
  const stagedTicket = useRef<string | null>(null);
  const returnFocus = useRef<HTMLButtonElement | null>(null);

  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;
    scope.current = controller;
    if (cachedPackages !== null) {
      reconcile(cachedPackages);
      updateInstalled(cachedPackages);
      working.current = false;
      setBusy(false);
    } else {
      void read(signal).catch(error => {
        if (!signal.aborted) setError(errorText(error));
      }).finally(() => {
        if (!signal.aborted) {
          working.current = false;
          setBusy(false);
        }
      });
    }
    return () => {
      scope.current = null;
      controller.abort();
      const ticket = stagedTicket.current;
      stagedTicket.current = null;
      if (ticket) void client.cancel(ticket).catch(() => {});
    };
  }, []);

  function applySnapshot(next: ExtensionSnapshot, signal: AbortSignal) {
    if (!signal.aborted) apply(next);
  }

  async function run(operation: (signal: AbortSignal) => Promise<void>) {
    const signal = scope.current?.signal;
    if (!signal || working.current) return;
    working.current = true;
    setBusy(true);
    setError('');
    try {
      await operation(signal);
    } catch (error) {
      if (!signal.aborted) setError(errorText(error));
    } finally {
      if (!signal.aborted) {
        working.current = false;
        setBusy(false);
      }
    }
  }

  function setInstalled(rows: InstalledPackage[]) {
    reconcile(rows);
    updateInstalled(rows);
    setPackages(rows);
  }

  async function read(signal: AbortSignal) {
    const rows = await client.list({ signal });
    if (!signal.aborted) setInstalled(rows);
  }

  function prepare() {
    void run(signal => prepareLocalExtension(client, signal, preview => {
      stagedTicket.current = preview.ticket;
      setConfirmation({ kind: 'install', preview });
    }));
  }

  function dismiss() {
    if (working.current) return;
    const ticket = stagedTicket.current;
    stagedTicket.current = null;
    setConfirmation(null);
    if (ticket) void run(async signal => {
      const rows = await client.cancel(ticket);
      if (!signal.aborted) setInstalled(rows);
    });
  }

  function confirm() {
    const action = confirmation;
    if (!action) return;
    void run(async signal => {
      stagedTicket.current = null;
      setConfirmation(null);
      try {
        if (action.kind === 'enable') {
          applySnapshot(await native.extensions.setEnabled(action.source.id, true, action.source.approval), signal);
          return;
        }
        // Invalidate before the host changes the active version, even if its reply is lost.
        replace(action.kind === 'install' ? action.preview.package.id : action.entry.id);
        const rows = action.kind === 'install' ? await client.install(action.preview.ticket)
          : action.kind === 'rollback' ? await client.rollback(action.entry.id)
          : await client.remove(action.entry.id, keepData);
        if (!signal.aborted) setInstalled(rows);
        if (!signal.aborted) refresh();
      } catch (error) {
        if (action.kind === 'install') await client.cancel(action.preview.ticket).catch(() => {});
        // A reply can fail after the host commits a change. Recover the current list.
        if (!signal.aborted) { refresh(); await read(signal).catch(() => {}); }
        throw error;
      }
    });
  }

  const preview = confirmation?.kind === 'install' ? confirmation.preview : null;
  const approval = confirmation?.kind === 'enable' ? confirmation.source : null;
  const entry = confirmation?.kind === 'install' ? confirmation.preview.package : confirmation?.entry;
  return <>
    {headerActions && createPortal(
      <Button className="local-extension-import" variant="secondary" disabled={busy || demo}
        title={demo ? '请在 Windows 播放器中导入扩展包' : undefined}
        onClick={event => { returnFocus.current = event.currentTarget; prepare(); }}>导入本地扩展包</Button>,
      headerActions,
    )}
    {installed?.map(({ package: item, previous, page }) => {
      const source = snapshot?.extensions.filter(isMusicSource).find(source => source.id === item.id && source.version === item.version);
      return <article className="local-extension-card" key={item.id}>
        <span className="extension-icon"><ExtensionIcon /></span>
        <div className="local-extension-info">
          <h2>{item.name}</h2><span>{item.id} · {item.version}</span>
          <span>{sourceText(source ?? item)}</span>
          <span>声明权限：{item.permissions.length ? item.permissions.join('、') : '无'}</span>
          {source && <span className="extension-status-pill" data-state={source.state} role="status">{musicStates[source.state]}
            {source.reason?.code === 'extension_worker_circuit_open' && ' · 连续运行失败'}</span>}
        </div>
        <div className="local-extension-actions">
          {page && <PageControls key={item.version} item={item} page={page} disabled={busy}/>}
          {source && <Switch className="appearance-switch" checked={source.enabled}
            aria-label={source.enabled ? `停用 ${item.name}` : `启用 ${item.name}`} disabled={busy} onClick={event => {
              if (working.current) return;
              if (source.enabled) void run(async signal => applySnapshot(await native.extensions.setEnabled(item.id, false), signal));
              else {
                returnFocus.current = event.currentTarget;
                setConfirmation({ kind: 'enable', entry: item, source });
              }
            }} />}
          {source?.reason?.retryable && <Button variant="secondary" disabled={busy}
            onClick={() => void run(async signal => applySnapshot(await native.extensions.retry(item.id), signal))}>重试音源</Button>}
          {source?.enabled && source.authHost && <Button variant="secondary" disabled={busy}
            onClick={() => void run(async () => { await native.extensions.configureMusicSource(source.id, source.approval); })}>配置凭据</Button>}
          {previous !== null && <Button variant="secondary" disabled={busy}
            onClick={event => {
              if (working.current) return;
              returnFocus.current = event.currentTarget;
              setConfirmation({ kind: 'rollback', entry: item, previous });
            }}>回滚到 {previous}</Button>}
          <Button variant="ghost" disabled={busy} onClick={event => {
            if (working.current) return;
            returnFocus.current = event.currentTarget;
            setKeepData(true);
            setConfirmation({ kind: 'remove', entry: item });
          }}>卸载</Button>
        </div>
    </article>;
    })}
    {busy && <p className="local-extension-status" role="status">{installed === null ? '正在读取本地扩展包…' : '正在处理扩展包…'}</p>}
    {error && <div className="local-extension-status local-extension-error">
      <span className="playback-settings-error" role="alert">{error}</span>
      {installed === null && <Button variant="secondary" disabled={busy} onClick={() => void run(read)}>重试</Button>}
    </div>}
    <Dialog open={confirmation !== null} onOpenChange={open => { if (!open) dismiss(); }}>
      {confirmation && entry && <DialogContent className="local-extension-dialog" onCloseAutoFocus={event => {
        event.preventDefault();
        const trigger = returnFocus.current;
        if (trigger?.isConnected && !trigger.disabled) trigger.focus();
        else headerActions?.closest('header')?.querySelector<HTMLElement>('.extensions-title')?.focus();
      }}>
        <DialogTitle>{approval ? '确认启用外置音源' : preview ? '确认安装扩展包' : confirmation.kind === 'rollback' ? '确认回滚扩展包' : '确认卸载扩展包'}</DialogTitle>
        <DialogDescription>{preview ? '第三方扩展包当前仅用于安装与版本管理，不会自动执行代码。'
          : approval ? `授权 ${entry.name}（${entry.version}）使用以下能力与域名。`
          : confirmation.kind === 'rollback' ? `将 ${entry.name} 从 ${entry.version} 回滚到 ${confirmation.previous}。`
          : `卸载 ${entry.name}（${entry.version}）。`}</DialogDescription>
        {preview && <>
          <dl className="local-extension-details">
            <dt>名称</dt><dd>{entry.name}</dd>
            <dt>ID</dt><dd>{entry.id}</dd>
            <dt>版本</dt><dd>{entry.version}</dd>
            <dt>来源</dt><dd>{sourceText(entry)}</dd>
            {preview.current !== null && <><dt>当前已安装版本</dt><dd>{preview.current}</dd></>}
            <dt>声明权限</dt><dd>{entry.permissions.length ? <ul>{entry.permissions.map(permission => <li key={permission}>
              {permission}{preview.addedPermissions.includes(permission) && <strong>新增</strong>}
            </li>)}</ul> : '无'}</dd>
          </dl>
          {preview.downgrade && <p className="playback-settings-error" role="alert">此次安装将降级到 {entry.version}。</p>}
        </>}
        {approval && <dl className="local-extension-details">
          <dt>来源</dt><dd>{sourceText(approval)}</dd>
          <dt>音源能力</dt><dd>{approval.capabilities.join('、')}</dd>
          <dt>API 域名</dt><dd>{approval.apiHosts.join('、') || '无'}</dd>
          <dt>音频域名</dt><dd>{approval.audioHosts.join('、') || '无'}</dd>
          {approval.authHost && <><dt>凭据发送目标</dt><dd>{approval.authHost}</dd></>}
        </dl>}
        {confirmation.kind === 'remove' && <label className="local-extension-keep-data">
          <Checkbox checked={keepData} onChange={event => setKeepData(event.target.checked)} />保留扩展数据
        </label>}
        <div className="close-dialog-actions">
          <Button variant="secondary" disabled={busy} onClick={dismiss}>取消</Button>
          <Button variant={confirmation.kind === 'remove' ? 'destructive' : 'default'} disabled={busy} onClick={confirm}>
            {approval ? '授权并启用' : preview ? '确认安装' : confirmation.kind === 'rollback' ? '确认回滚' : '确认卸载'}
          </Button>
        </div>
      </DialogContent>}
    </Dialog>
  </>;
}
