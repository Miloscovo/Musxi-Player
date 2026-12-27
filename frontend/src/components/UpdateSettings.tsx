import { useEffect, useRef, useState } from 'react';
import type { AppUpdates } from '../composables/useAppUpdates';
import { downloadReasonText, formatBytes, formatDate, formatTime, noteLines, shortCommit, updateSummary } from '../composables/appUpdates';
import { scheduleUpdateFocusEffect } from '../composables/updateFocusRequest';
import { isDemoMode } from '../demo/context';
import { demoUpdateScenarios, type DemoUpdateScenario } from '../demo/updates';
import { native } from '../native/client';
import { formatUserError } from '../lib/formatUserError';
import { Button } from './ui/button';
import { Progress } from './ui/progress';
import { Select, type SelectOption } from './ui/select';
import { SettingsCard } from './ui/settings-card';
import { StatusBanner } from './ui/status-banner';
import { Switch } from './ui/switch';

const DEMO_SCENARIO_OPTIONS: readonly SelectOption[] = Object.entries(demoUpdateScenarios).map(([value, label]) => ({ value, label }));

export function ReleaseNotes({ notes }: { notes: string }) {
  const lines = noteLines(notes);
  if (!lines.length) return <p className="update-notes-empty">此版本没有填写发布说明。</p>;
  return <div className="update-notes">{lines.map((line, index) => line.kind === 'gap' ? <div key={index} className="update-notes-gap" /> :
    line.kind === 'heading' ? <h4 key={index}>{line.text}</h4> :
      <p key={index} className={line.kind === 'item' ? 'update-notes-item' : undefined}>{line.text}</p>)}</div>;
}

function DownloadProgress({ updates, onDismiss }: { updates: AppUpdates; onDismiss: () => void }) {
  const download = updates.state?.download;
  if (!download) return null;

  const percentage = download.totalBytes > 0
    ? Math.min(100, Math.max(0, Math.round((download.receivedBytes / download.totalBytes) * 100)))
    : 0;
  const isActive = download.status === 'preparing' || download.status === 'downloading' || download.status === 'verifying';
  const isFailed = download.status === 'failed';
  const isReady = download.status === 'ready';

  let statusText = '';
  if (download.status === 'preparing') statusText = '准备下载…';
  else if (download.status === 'downloading') statusText = `下载中 ${percentage}%`;
  else if (download.status === 'verifying') statusText = '校验中…';
  else if (download.status === 'ready') statusText = '安装包已就绪';
  else if (download.status === 'installing') statusText = '正在启动安装程序…';
  else if (download.status === 'failed') statusText = `下载失败：${downloadReasonText(download.reason)}`;

  const showProgress = download.status === 'downloading' && download.totalBytes > 0;
  const supersededWarning = download.superseded && '版本信息已变化，当前安装包已失效，请下载最新版本。';

  return <div className="update-download-progress" data-status={download.status}>
    <div className="update-download-status">
      <strong>{statusText}</strong>
      {supersededWarning && <p className="update-download-warning">{supersededWarning}</p>}
    </div>
    {isActive && <Progress className="update-progress-bar tw:h-1.5" indicatorClassName="update-progress-fill"
      value={showProgress ? percentage : undefined} max={100} indeterminate={!showProgress} aria-label={statusText} />}
    <div className="update-download-actions">
      {download.canCancel && <Button variant="secondary" disabled={!!updates.busy} onClick={() => void updates.cancelDownload()}>取消下载</Button>}
      {isFailed && !download.superseded && <Button variant="secondary" disabled={!!updates.busy}
        onClick={() => void updates.startDownload(download.releaseId, download.assetId)}>重试</Button>}
      {isReady && !download.superseded && <>
        <Button className="update-primary" disabled={!!updates.busy || !download.canInstall}
          onClick={() => void updates.install(download.releaseId, download.assetId)}>退出并安装</Button>
        <Button variant="secondary" disabled={!!updates.busy} onClick={onDismiss}>稍后</Button>
      </>}
      {download.superseded && <Button variant="secondary" disabled={!!updates.busy} onClick={() => void updates.cancelDownload()}>清除</Button>}
    </div>
    {isReady && !download.superseded && <p className="update-hint">“退出并安装”将关闭播放器并启动安装向导；稍后可在这里继续安装。</p>}
  </div>;
}

export default function UpdateSettings({
  updates,
  focusRequest,
  onConsumeFocusRequest,
}: {
  updates: AppUpdates;
  focusRequest?: number;
  onConsumeFocusRequest?: (requestId: number) => void;
}) {
  const { state, busy } = updates;
  const [notesOpen, setNotesOpen] = useState(false);
  const [deferredPackage, setDeferredPackage] = useState('');
  const [scenario, setScenario] = useState<DemoUpdateScenario>('available');
  const hasState = !!state;
  const download = state?.download;
  const isDownloading = !!download && download.status !== 'idle' && download.status !== 'cancelled';
  const packageKey = download ? `${download.releaseId}/${download.assetId}` : '';
  const progressDismissed = !!download && download.status === 'ready' && !download.superseded && deferredPackage === packageKey;
  const completedFocusRequest = useRef(0);
  useEffect(() => scheduleUpdateFocusEffect({
    focusRequest: focusRequest ?? 0,
    completedRef: completedFocusRequest,
    unsupported: !!updates.unsupported,
    hasState,
    isDownloading,
    progressDismissed,
    clearDeferred: () => setDeferredPackage(''),
    findTarget: () => document.querySelector<HTMLElement>('.update-download-progress'),
    onConsume: onConsumeFocusRequest,
  }), [focusRequest, updates.unsupported, hasState, isDownloading, progressDismissed, onConsumeFocusRequest]);

  const demo = isDemoMode() && <div className="playback-setting update-demo">
    <label id="update-demo-scenario-label" htmlFor="update-demo-scenario">演示状态</label>
    <Select id="update-demo-scenario" aria-labelledby="update-demo-scenario-label" value={scenario} options={DEMO_SCENARIO_OPTIONS} onValueChange={async nextValue => {
      const next = nextValue as DemoUpdateScenario; setScenario(next);
      try { await native.updates.demoScenario(next); await updates.refresh(); } catch { /* Refresh surfaces failure state in updates store. */ }
    }} />
  </div>;
  if (updates.unsupported) return <section className="settings-content" aria-label="关于与更新">
    <p className="update-unsupported">当前播放器版本不支持检查更新。</p>{demo}</section>;
  if (!state) return <section className="settings-content" aria-label="关于与更新">
    {updates.loadError ? <StatusBanner variant="danger" className="playback-settings-error" title={`读取更新状态失败：${formatUserError(updates.loadError, '请稍后重试', 96)}`} /> :
      <p className="playback-settings-loading">正在读取版本信息…</p>}{demo}</section>;
  const summary = updateSummary(state), latest = state.latest, checking = state.checkStatus === 'checking';
  const throttled = !checking && !state.canCheck && state.retryAt > 0;
  const ignored = !!latest && state.preferences.ignoredReleaseId === latest.releaseId;
  const hasInAppDownload = state.capabilities?.installerDownload && latest?.inAppDownloadAvailable;

  return <section className="settings-content update-settings" aria-label="关于与更新" aria-busy={checking || !!busy}>
    <SettingsCard title="版本信息">
      <div className="update-current">
        <h3>Musxi Player {state.current.version}</h3>
        <p>{state.current.releaseBuild ? '正式构建' : '开发构建'} · Windows {state.current.architecture} · 源码 {shortCommit(state.current.commit)}</p>
      </div>
      <div className="update-status" data-tone={summary.tone} role="status" aria-live="polite">
        <div><strong>{summary.title}</strong>{summary.detail && <p>{summary.detail}</p>}</div>
        <Button variant="secondary" disabled={checking || throttled || !!busy} onClick={() => void updates.check()}
          title={throttled ? `可在 ${formatTime(state.retryAt)} 后再次检查` : undefined}>
          {checking ? '检查中…' : state.checkStatus === 'failed' ? '重试' : '检查更新'}</Button>
      </div>
      {isDownloading && !progressDismissed && <DownloadProgress updates={updates} onDismiss={() => setDeferredPackage(packageKey)} />}
      {progressDismissed && <div className="update-download-deferred" role="status">
        <p>安装包已保留，可在本次运行中稍后安装。</p>
        <Button variant="secondary" onClick={() => setDeferredPackage('')}>查看安装</Button>
      </div>}
    </SettingsCard>
    {latest && <SettingsCard title="可用更新">
      <div className="update-release">
        <div className="update-release-head">
          <div><h3>{latest.version}{latest.prerelease && <span className="update-badge">预发布</span>}</h3>
            <p>{[formatDate(latest.publishedAt) && `发布于 ${formatDate(latest.publishedAt)}`, latest.assetName && `${latest.assetName} · ${formatBytes(latest.bytes)}`].filter(Boolean).join(' · ')}</p></div>
        </div>
        <div className="update-actions">
          {hasInAppDownload && !isDownloading && <Button className="update-primary" disabled={!!busy}
            onClick={() => void updates.startDownload(latest.releaseId, latest.assetId)}>下载安装包</Button>}
          {(!hasInAppDownload || download?.status === 'failed') && latest.downloadAvailable && <Button className={!hasInAppDownload ? 'update-primary' : undefined} variant={!hasInAppDownload ? 'default' : 'secondary'} disabled={!!busy}
            onClick={() => void updates.openDownload(latest.releaseId, latest.assetId)}>在浏览器下载</Button>}
          <Button variant="secondary" disabled={!!busy} onClick={() => void updates.openNotes(latest.releaseId)}>在浏览器查看发布说明</Button>
          <Button variant="secondary" aria-expanded={notesOpen} onClick={() => setNotesOpen(open => !open)}>{notesOpen ? '收起说明' : '展开说明'}</Button>
        </div>
        {!hasInAppDownload && latest.downloadAvailable && <p className="update-hint">安装包会在浏览器中下载，请退出播放器后再运行安装程序。</p>}
        {notesOpen && <ReleaseNotes notes={latest.notes} />}
        {updates.canIgnore && latest.downloadAvailable && <p className="update-ignore">{ignored ? <>已设置不再提醒此版本。
          <Button variant="unstyled" className="update-link" disabled={!!busy} onClick={() => void updates.ignore('')}>恢复提醒</Button></> :
          <Button variant="unstyled" className="update-link" disabled={!!busy} onClick={() => void updates.ignore(latest.releaseId)}>不再提醒此版本</Button>}</p>}
      </div>
    </SettingsCard>}
    <SettingsCard title="更新偏好">
      <div className="appearance-setting-row update-auto">
        <div><h3 id="update-auto-label">启动时自动检查更新</h3>
          <p id="update-auto-description">{state.current.releaseBuild ? '每天最多检查一次 GitHub 官方发布，包含预发布版本' : '开发构建不会自动检查'}</p></div>
        <Switch className="appearance-switch" checked={state.current.releaseBuild && state.preferences.autoCheck}
          aria-labelledby="update-auto-label" aria-describedby="update-auto-description" disabled={!state.current.releaseBuild || !!busy}
          onCheckedChange={next => void updates.setAutoCheck(next)} />
      </div>
      <p className="update-source">更新来源：GitHub {state.source}{state.includesPrereleases ? '（含预发布）' : ''}</p>
    </SettingsCard>
    {demo}
  </section>;
}
