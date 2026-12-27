import type { CSSProperties } from 'react';
import { Button } from '../ui/button';
import DynamicWallpaperLayer, { WallpaperRendererCheck } from '../DynamicWallpaperLayer';
import type { AuroraPalette } from '../../composables/ambientAurora';
import type { WallpaperController } from '../../composables/useWallpaper';
import type { DynamicWallpaperController } from '../../composables/useDynamicWallpaper';

export interface WallpaperStageProps {
  showWallpaper: boolean;
  showAmbientAurora?: boolean;
  ambientPlaying?: boolean;
  ambientPalette?: AuroraPalette | null;
  wallpaper: WallpaperController;
  dynamicWallpaper: DynamicWallpaperController;
  compact: boolean;
  lowPowerMode?: boolean;
}

export default function WallpaperStage({
  showWallpaper,
  showAmbientAurora = false,
  ambientPlaying = false,
  ambientPalette = null,
  wallpaper,
  dynamicWallpaper,
  compact,
  lowPowerMode = false,
}: WallpaperStageProps) {
  const ambientStyle = ambientPalette
    ? ({
      '--ambient-primary': ambientPalette.primary,
      '--ambient-secondary': ambientPalette.secondary,
      '--ambient-tertiary': ambientPalette.tertiary,
    } as CSSProperties)
    : undefined;
  return <>
    {showAmbientAurora && (
      <div className="app-ambient-layer" data-playing={ambientPlaying} aria-hidden="true" style={ambientStyle}>
        <span className="app-ambient-blob blob-1" />
        <span className="app-ambient-blob blob-2" />
        <span className="app-ambient-blob blob-3" />
      </div>
    )}
    {showWallpaper && <div className="app-wallpaper-layer" aria-hidden="true"><img src={wallpaper.image!.url} alt="" onError={wallpaper.imageFailed}/></div>}
    {dynamicWallpaper.settings.rendererCheck && <WallpaperRendererCheck key={dynamicWallpaper.settings.rendererCheck}
      url={dynamicWallpaper.settings.rendererCheck} onCheck={dynamicWallpaper.rendererChecked}/>}
    {dynamicWallpaper.settings.enabled && <DynamicWallpaperLayer wallpaper={dynamicWallpaper} compact={compact} paused={lowPowerMode}/>}
  </>;
}

export interface WallpaperPreviewBarProps {
  shellPreview: boolean;
  wallpaper: WallpaperController;
  dynamicWallpaper: DynamicWallpaperController;
}

export function WallpaperPreviewBar({
  shellPreview,
  wallpaper,
  dynamicWallpaper,
}: WallpaperPreviewBarProps) {
  return <>
    {dynamicWallpaper.preview && <div className="player-floating-actions"><div className="wallpaper-preview-bar" role="status">
      <span>{dynamicWallpaper.preview.ready ? '正在预览：' : '正在加载：'}{dynamicWallpaper.preview.project.title}{dynamicWallpaper.preview.warning ? '（部分特效可能缺失）' : ''}</span>
      <Button variant="secondary" disabled={dynamicWallpaper.busy} onClick={() => { dynamicWallpaper.cancel(); dynamicWallpaper.setManager(true); }}>取消</Button>
      <Button disabled={dynamicWallpaper.busy || !dynamicWallpaper.preview.ready} onClick={() => void dynamicWallpaper.apply()}>应用壁纸</Button>
    </div></div>}
    {shellPreview && <div className="player-floating-actions">
      <div className="wallpaper-preview-bar" role="status"><span>正在预览壁纸</span>
        <Button variant="secondary" disabled={wallpaper.busy} onClick={wallpaper.cancel}>取消预览</Button>
        <Button disabled={wallpaper.busy} onClick={() => void wallpaper.apply()}>应用壁纸</Button>
      </div>
    </div>}
  </>;
}
