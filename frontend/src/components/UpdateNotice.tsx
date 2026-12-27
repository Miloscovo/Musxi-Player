import type { AppUpdates } from '../composables/useAppUpdates';
import { Button } from './ui/button';

// Compact update popover card anchored beside the sidebar Settings item.
export default function UpdateNotice({
  updates,
  onDetails,
  onClosePopover,
  onDismiss,
}: {
  updates: AppUpdates;
  onDetails: () => void;
  onClosePopover?: () => void;
  onDismiss?: () => void;
}) {
  const latest = updates.state?.latest;
  const download = updates.state?.download;
  const hasInAppDownload = updates.state?.capabilities?.installerDownload && latest?.inAppDownloadAvailable;

  if (!updates.notify || !latest) return null;

  // Determine button action based on download state
  const isDownloading = download && (download.status === 'preparing' || download.status === 'downloading' || download.status === 'verifying');
  const isReady = download?.status === 'ready' && !download.superseded;
  const canStartDownload = hasInAppDownload && (!download || download.status === 'idle' || download.status === 'cancelled' || download.status === 'failed');

  let primaryLabel = '查看更新';
  let primaryAction: () => void = () => {
    onClosePopover?.();
    onDetails();
  };
  let showSecondaryDetails = false;

  if (isReady) {
    primaryLabel = '查看安装';
  } else if (isDownloading) {
    primaryLabel = '查看进度';
  } else if (canStartDownload) {
    primaryLabel = '下载';
    showSecondaryDetails = true;
    primaryAction = () => void updates.startDownload(latest.releaseId, latest.assetId);
  } else if (!hasInAppDownload && latest.downloadAvailable) {
    primaryLabel = '下载';
    showSecondaryDetails = true;
    primaryAction = () => void updates.openDownload(latest.releaseId, latest.assetId);
  }

  return <div className="update-notice" role="status" aria-label="新版本提醒">
    <div className="update-notice-head">
      <div className="update-notice-text">
        <span className="update-notice-dot" aria-hidden="true" />
        <strong>新版本 {latest.version}</strong>
        {latest.prerelease && <span className="update-badge">预发布</span>}
      </div>
      <Button variant="unstyled" className="update-notice-close" aria-label="关闭新版本提醒" title="不再提醒此版本"
        onClick={() => {
          if (onDismiss) onDismiss();
          else onClosePopover?.();
          updates.dismiss(latest.releaseId);
        }}>×</Button>
    </div>
    <p className="update-notice-desc">可直接下载，或前往设置查看详情。</p>
    <div className="update-notice-actions">
      {showSecondaryDetails && (
        <Button variant="unstyled" onClick={() => {
          onClosePopover?.();
          onDetails();
        }}>详情</Button>
      )}
      <Button variant="unstyled" className="update-notice-primary" disabled={!!updates.busy}
        onClick={primaryAction}>
        {primaryLabel}</Button>
    </div>
  </div>;
}
