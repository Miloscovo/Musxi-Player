import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { Button } from './ui/button';
import { Dialog, DialogContent, DialogTitle, DialogDescription } from './ui/dialog';
import { SettingsCard } from './ui/settings-card';
import { Switch } from './ui/switch';
import { emptyShortcuts, shortcutActions, type KeyBinding } from '../native/shortcuts';
import { bindingLabel, recordedKey, sameBinding } from '../composables/shortcutKeys';
import { shouldPassThroughRecordingKey, type ShortcutsController } from '../composables/useShortcuts';

export { shouldPassThroughRecordingKey };

export default function ShortcutSettings({ shortcuts: keys, overlayEnabled = false }: { shortcuts: ShortcutsController; overlayEnabled?: boolean }) {
  const [confirm, setConfirm] = useState(false);
  const pending = useRef<KeyBinding | null>(null);
  const triggerButtonRef = useRef<HTMLButtonElement | null>(null);
  const cancelButtonRef = useRef<HTMLButtonElement | null>(null);
  const cancel = useRef(keys.cancel); cancel.current = keys.cancel;
  const cancelRecording = async (restoreFocus: boolean) => {
    const trigger = triggerButtonRef.current;
    await keys.cancel();
    if (restoreFocus && trigger && trigger.isConnected) {
      trigger.focus();
    }
  };
  useEffect(() => () => { void cancel.current(); }, []);
  // Focus updates can refresh settings between keydown and keyup.
  useLayoutEffect(() => { pending.current = null; }, [keys.recording, keys.ready]);
  // Receive the first keystroke as soon as the recording prompt is visible.
  useLayoutEffect(() => {
    if (!keys.recording) return;
    const isCancelButtonActivation = (event: KeyboardEvent) => {
      const button = cancelButtonRef.current;
      if (!button) return false;
      const target = event.target;
      const onButton = target === button || (target instanceof Node && button.contains(target));
      return onButton && (event.key === 'Enter' || event.key === ' ');
    };
    function down(event: KeyboardEvent) {
      if (shouldPassThroughRecordingKey(event) || isCancelButtonActivation(event)) return;
      event.preventDefault(); event.stopImmediatePropagation();
      if (event.key === 'Escape') { void cancelRecording(true); return; }
      if (!keys.ready || event.repeat || pending.current) return;
      const binding = recordedKey(event);
      if (binding) pending.current = binding;
    }
    async function up(event: KeyboardEvent) {
      if (shouldPassThroughRecordingKey(event) || isCancelButtonActivation(event)) return;
      event.preventDefault(); event.stopImmediatePropagation();
      const value = pending.current;
      if (!value || recordedKey(event)?.key !== value.key || !keys.recording) return;
      pending.current = null;
      const conflict = shortcutActions.find(([id]) => id !== keys.recording && sameBinding(keys.state.bindings[id], value));
      if (conflict) { keys.setError(`此快捷键已用于“${conflict[1]}”，请重新设置。`); await keys.cancel(); return; }
      await keys.save({ ...keys.state, bindings: { ...keys.state.bindings, [keys.recording]: value } });
      await keys.cancel();
    }
    const blur = () => { void keys.cancel(); };
    window.addEventListener('keydown', down, true); window.addEventListener('keyup', up, true); window.addEventListener('blur', blur);
    return () => { window.removeEventListener('keydown', down, true); window.removeEventListener('keyup', up, true); window.removeEventListener('blur', blur); };
  }, [keys.recording, keys.ready, keys.state]);
  const actions = shortcutActions.filter(([id]) => overlayEnabled || !id.startsWith('overlay'));
  const failed = keys.state.failed.filter(id => overlayEnabled || !id.startsWith('overlay'));
  return <section className="settings-content shortcut-settings" aria-label="快捷键设置">
    <SettingsCard title="全局快捷键">
      <div className="appearance-setting-row">
        <h3 id="global-shortcuts-label">启用全局快捷键</h3>
        <Switch className="appearance-switch" checked={keys.state.global} aria-labelledby="global-shortcuts-label"
          disabled={!keys.loaded || keys.busy || !!keys.recording} onCheckedChange={global => void keys.save({ ...keys.state, global })} />
      </div>
    </SettingsCard>
    {keys.error && <p className="playback-settings-error" role="alert">{keys.error}</p>}
    {!!failed.length && <p className="playback-settings-error" role="status">以下全局快捷键不可用，可能被其他程序占用或无法启动监听：{failed.map(id => shortcutActions.find(([action]) => action === id)?.[1]).join('、')}。可重新绑定，窗口内仍可使用。</p>}
    {!keys.loaded && !keys.error && <p className="playback-settings-loading">正在读取快捷键…</p>}
    <SettingsCard title="快捷键绑定">
      <div className="shortcut-groups">
        {[actions.slice(0,5), actions.slice(5,8), actions.slice(8,10), actions.slice(10)].filter(group => group.length).map((group, index) => <div className="shortcut-group" id={group[0][0].startsWith('overlay') ? 'fullscreen-app-overlay-shortcuts' : undefined} key={index}>
          {group.map(([id, label]) => <div className="shortcut-row" key={id}>
            <span id={`shortcut-${id}`}>{label}</span>
            <div className="shortcut-binding-actions">
              <Button variant="secondary" className="shortcut-binding tw:h-auto tw:whitespace-normal" aria-labelledby={`shortcut-${id} shortcut-value-${id}`} aria-pressed={keys.recording === id}
                disabled={!keys.loaded || keys.busy || (!!keys.recording && keys.recording !== id)} onClick={event => { triggerButtonRef.current = event.currentTarget; void keys.begin(id); }}>
                <span id={`shortcut-value-${id}`}>{keys.recording === id ? keys.ready ? '请按下要绑定快捷键' : '正在准备录制…' : bindingLabel(keys.state.bindings[id])}</span>
              </Button>
              <Button variant="secondary" size="sm" disabled={keys.busy || !!keys.recording || !keys.state.bindings[id]} aria-label={`清除${label}快捷键`}
                onClick={() => void keys.save({ ...keys.state, bindings: { ...keys.state.bindings, [id]: null } })}>清除</Button>
            </div>
          </div>)}
        </div>)}
      </div>
      {keys.recording && <p className="shortcut-hint" role="status">按下组合键并松开完成录制，按 Escape 取消。<Button ref={cancelButtonRef} variant="secondary" size="sm" onClick={() => void cancelRecording(true)}>取消录制</Button></p>}
      <div><Button variant="secondary" disabled={!keys.loaded || keys.busy || !!keys.recording} onClick={() => setConfirm(true)}>恢复默认</Button></div>
    </SettingsCard>
    <Dialog open={confirm} onOpenChange={setConfirm}><DialogContent>
      <DialogTitle>恢复默认快捷键？</DialogTitle><DialogDescription>将清空所有绑定并关闭全局快捷键。</DialogDescription>
      {keys.error && <p className="playback-settings-error" role="alert">{keys.error}</p>}
      <div className="close-dialog-actions"><Button variant="secondary" onClick={() => setConfirm(false)}>取消</Button>
        <Button variant="secondary" disabled={keys.busy} onClick={async () => { if (await keys.save(emptyShortcuts())) setConfirm(false); }}>确认恢复</Button></div>
    </DialogContent></Dialog>
  </section>;
}
