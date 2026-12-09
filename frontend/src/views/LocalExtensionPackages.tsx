import { useEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { ExtensionIcon } from '../components/ExtensionIcon';
import { Button } from '../components/ui/button';
import { Dialog, DialogContent, DialogDescription, DialogTitle } from '../components/ui/dialog';
import { isDemoMode } from '../demo/context';
import { native } from '../native/client';
import type { ExtensionPackage, InstalledPackage, PackagePreview } from '../native/extensions';
import { prepareLocalExtension } from './localExtensionImport';

const client = native.extensions.packages;
type Confirmation =
  | { kind: 'install'; preview: PackagePreview }
  | { kind: 'rollback'; entry: ExtensionPackage; previous: string }
  | { kind: 'remove'; entry: ExtensionPackage };

function sourceText(entry: ExtensionPackage) {
  return entry.source === 'verified' ? `已验证发布者 · ${entry.publisher}` : '未验证来源';
}

function errorText(error: unknown) {
  return error instanceof Error ? error.message : '无法处理扩展包';
}

export default function LocalExtensionPackages({ headerActions }: { headerActions: HTMLDivElement | null }) {
  const demo = isDemoMode();
  const [installed, setInstalled] = useState<InstalledPackage[] | null>(null);
  const [busy, setBusy] = useState(true);
  const [error, setError] = useState('');
  const [confirmation, setConfirmation] = useState<Confirmation | null>(null);
  const [keepData, setKeepData] = useState(true);
  const scope = useRef<AbortController | null>(null);
  const working = useRef(true);
  const stagedTicket = useRef<string | null>(null);
  const returnFocus = useRef<HTMLButtonElement | null>(null);

  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;
    scope.current = controller;
    void client.list({ signal }).then(rows => {
      if (!signal.aborted) setInstalled(rows);
    }).catch(error => {
      if (!signal.aborted) setError(errorText(error));
    }).finally(() => {
      if (!signal.aborted) {
        working.current = false;
        setBusy(false);
      }
    });
    return () => {
      scope.current = null;
      controller.abort();
      const ticket = stagedTicket.current;
      stagedTicket.current = null;
      if (ticket) void client.cancel(ticket).catch(() => {});
    };
  }, []);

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
        const rows = action.kind === 'install' ? await client.install(action.preview.ticket)
          : action.kind === 'rollback' ? await client.rollback(action.entry.id)
          : await client.remove(action.entry.id, keepData);
        if (!signal.aborted) setInstalled(rows);
      } catch (error) {
        if (action.kind === 'install') await client.cancel(action.preview.ticket).catch(() => {});
        // A reply can fail after the host commits a change. Recover the current list.
        if (!signal.aborted) await read(signal).catch(() => {});
        throw error;
      }
    });
  }

  const preview = confirmation?.kind === 'install' ? confirmation.preview : null;
  const entry = confirmation?.kind === 'install' ? confirmation.preview.package : confirmation?.entry;
  return <>
    {headerActions && createPortal(
      <Button className="local-extension-import" variant="secondary" disabled={busy || demo}
        title={demo ? '请在 Windows 播放器中导入扩展包' : undefined}
        onClick={event => { returnFocus.current = event.currentTarget; prepare(); }}>导入本地扩展包</Button>,
      headerActions,
    )}
    {installed?.map(({ package: item, previous }) => <article className="local-extension-card" key={item.id}>
        <span className="extension-icon"><ExtensionIcon /></span>
        <div className="local-extension-info">
          <h2>{item.name}</h2><span>{item.id} · {item.version}</span>
          <span>{sourceText(item)}</span>
          <span>声明权限：{item.permissions.length ? item.permissions.join('、') : '无'}</span>
        </div>
        <div className="local-extension-actions">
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
    </article>)}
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
        <DialogTitle>{preview ? '确认安装扩展包' : confirmation.kind === 'rollback' ? '确认回滚扩展包' : '确认卸载扩展包'}</DialogTitle>
        <DialogDescription>{preview ? '第三方扩展包当前仅用于安装与版本管理，不会自动执行代码。'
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
        {confirmation.kind === 'remove' && <label className="local-extension-keep-data">
          <input type="checkbox" checked={keepData} onChange={event => setKeepData(event.target.checked)} />保留扩展数据
        </label>}
        <div className="close-dialog-actions">
          <Button variant="secondary" disabled={busy} onClick={dismiss}>取消</Button>
          <Button variant={confirmation.kind === 'remove' ? 'destructive' : 'default'} disabled={busy} onClick={confirm}>
            {preview ? '确认安装' : confirmation.kind === 'rollback' ? '确认回滚' : '确认卸载'}
          </Button>
        </div>
      </DialogContent>}
    </Dialog>
  </>;
}
