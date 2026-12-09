import { formatBytes } from '../composables/appUpdates.ts';
import type { WallpaperDownloadProgress } from '../native/extensions.ts';

const labels: Record<WallpaperDownloadProgress['phase'], string> = {
  checking: '正在检查扩展版本…',
  downloading: '正在下载扩展包…',
  verifying: '正在解包并验证签名…',
  installing: '正在安装扩展包…',
};

export function wallpaperDownloadFeedback(progress: WallpaperDownloadProgress | undefined, pending: boolean) {
  if (!progress) return pending ? { label: '正在准备下载…', percentage: null, detail: '' } : null;
  const { phase, receivedBytes, totalBytes } = progress;
  const percentage = totalBytes === null ? null : Math.floor(receivedBytes * 100 / totalBytes);
  const bytes = receivedBytes < 1024 ? `${receivedBytes} B` : formatBytes(receivedBytes);
  const detail = percentage !== null ? `${percentage}%` : receivedBytes > 0 ? `已下载 ${bytes}` : '';
  return { label: labels[phase], percentage, detail };
}
