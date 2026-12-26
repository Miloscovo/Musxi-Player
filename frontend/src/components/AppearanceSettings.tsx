import type { Appearance, AppearanceMode, AppearanceTone } from '../composables/appearance';
import { Button } from './ui/button';
import { SettingsCard } from './ui/settings-card';
import { Slider } from './ui/slider';
import { Switch } from './ui/switch';
import WallpaperSettings from './WallpaperSettings';
import type { WallpaperController } from '../composables/useWallpaper';
import { useAmbientBackground } from '../composables/useAmbientBackground';
import { useLowPowerMode } from '../composables/useLowPowerMode';
import { useLyricsBackground } from '../composables/useLyricsBackground';
import { usePlayerLayout } from '../composables/usePlayerLayout';
import { usePlayerStyle } from '../composables/usePlayerStyle';

const modes: { id: AppearanceMode; label: string; path: string }[] = [
  { id: 'light', label: '浅色', path: 'M12 3V1m0 22v-2M3 12H1m22 0h-2M4.2 4.2 2.8 2.8m18.4 18.4-1.4-1.4M4.2 19.8l-1.4 1.4M21.2 2.8l-1.4 1.4M17 12a5 5 0 1 1-10 0 5 5 0 0 1 10 0Z' },
  { id: 'dark', label: '深色', path: 'M20.7 13.5A9 9 0 0 1 10.5 3.3 9 9 0 1 0 20.7 13.5Z' },
  { id: 'system', label: '跟随系统', path: 'M4 3h16a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1Zm8 14v4m-4 0h8' },
];
const tones: { id: AppearanceTone; label: string; color: string }[] = [
  { id: 'green', label: '绿色', color: '#087f6d' },
  { id: 'blue', label: '蓝色', color: '#3171c4' },
  { id: 'pink', label: '粉色', color: '#ff69b4' },
  { id: 'red', label: '红色', color: '#c23e43' },
];

export default function AppearanceSettings({ appearance, onAppearance, transparency, onTransparency,wallpaper,wallpaperEnabled,onWallpaperEnabled,playerTransparent,onPlayerTransparent,liquidGlass,onLiquidGlass,dynamicWallpaperEnabled,onDynamicWallpaper }: {
  appearance: Appearance; onAppearance: (next: Appearance) => void;
  transparency: number; onTransparency: (value: number) => void;
  wallpaper?:WallpaperController;wallpaperEnabled?:boolean;onWallpaperEnabled?:(value:boolean)=>void;
  playerTransparent?:boolean;onPlayerTransparent?:(value:boolean)=>void;
  liquidGlass?:boolean;onLiquidGlass?:(value:boolean)=>void;
  dynamicWallpaperEnabled?:boolean;onDynamicWallpaper?:()=>void;
}) {
  const [ambientBackground, setAmbientBackground] = useAmbientBackground();
  const [lowPowerMode, setLowPowerMode] = useLowPowerMode();
  const [lyricsBackground, setLyricsBackground] = useLyricsBackground();
  const [playerStyle, setPlayerStyle] = usePlayerStyle();
  const [playerLayout, setPlayerLayout] = usePlayerLayout();
  return <section className="settings-content" aria-label="外观设置">
    <SettingsCard title="主题与色调">
      <div className="appearance-mode">
        <h3 id="appearance-mode-label">外观模式</h3>
        <div className="appearance-segments" role="group" aria-labelledby="appearance-mode-label">
          {modes.map(mode => <Button key={mode.id} variant="unstyled" className="appearance-segment"
            disabled={wallpaper?.busy} aria-pressed={appearance.mode === mode.id} onClick={() => onAppearance({ ...appearance, mode: mode.id })}>
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d={mode.path}/></svg>{mode.label}
          </Button>)}
        </div>
      </div>
      <div className="appearance-tone appearance-mode">
        <h3 id="appearance-tone-label">色调</h3>
        <div className="appearance-segments" role="group" aria-labelledby="appearance-tone-label">
          {tones.map(tone => <Button key={tone.id} variant="unstyled" className="appearance-segment"
            disabled={wallpaper?.busy} aria-pressed={appearance.tone === tone.id} onClick={() => onAppearance({ ...appearance, tone: tone.id })}>
            <span className="appearance-tone-dot" style={{ background: tone.color }} aria-hidden="true"/>{tone.label}
          </Button>)}
        </div>
      </div>
    </SettingsCard>
    <SettingsCard title="界面与播控">
      <div className="appearance-tone appearance-mode">
        <h3 id="player-style-label">播放器样式</h3>
        <div className="appearance-segments" role="group" aria-labelledby="player-style-label">
          {(['vinyl', 'square', 'none'] as const).map(value => <Button key={value} variant="unstyled" className="appearance-segment"
            aria-pressed={playerStyle === value} onClick={() => setPlayerStyle(value)}>
            {value === 'vinyl' ? '液体彩胶' : value === 'square' ? '方形封面' : '不显示'}
          </Button>)}
        </div>
      </div>
      <div className="appearance-tone appearance-mode">
        <h3 id="player-layout-label">播控栏形态</h3>
        <div className="appearance-segments" role="group" aria-labelledby="player-layout-label">
          {(['floating', 'topbar'] as const).map(value => <Button key={value} variant="unstyled" className="appearance-segment"
            aria-pressed={playerLayout === value} onClick={() => setPlayerLayout(value)}>
            {value === 'floating' ? '悬浮底栏' : '经典顶栏'}
          </Button>)}
        </div>
      </div>
      <div className="appearance-tone appearance-mode">
        <h3 id="lyrics-background-label">歌词界面背景</h3>
        <div className="appearance-segments" role="group" aria-labelledby="lyrics-background-label">
          {(['main', 'cover', 'aurora'] as const).map(value => <Button key={value} variant="unstyled" className="appearance-segment"
            aria-pressed={lyricsBackground === value} onClick={() => setLyricsBackground(value)}>
            {value === 'main' ? '跟随主界面' : value === 'cover' ? '模糊歌曲封面' : '氛围流光'}
          </Button>)}
        </div>
      </div>
    </SettingsCard>
    <SettingsCard title="透明与玻璃">
      <div className="appearance-transparency">
        <div className="appearance-setting-row">
          <div><h3 id="transparency-label">透明效果</h3><p id="transparency-description">让窗口背景呈现柔和的半透明效果</p></div>
          <Switch className="appearance-switch" checked={appearance.transparent}
            disabled={wallpaper?.busy}
            aria-labelledby="transparency-label" aria-describedby="transparency-description"
            onCheckedChange={transparent => onAppearance({ ...appearance, transparent })}/>
        </div>
        <div className="appearance-level">
          <div className="appearance-setting-row"><label htmlFor="appearance-transparency">透明程度</label><output htmlFor="appearance-transparency">{transparency}%</output></div>
          <Slider id="appearance-transparency" className="appearance-slider" min={0} max={100} step={1}
            disabled={!appearance.transparent || wallpaper?.busy}
            value={transparency} aria-valuetext={`${transparency}%透明`}
            onChange={event => onTransparency(Number(event.currentTarget.value))}/>
          <div className="appearance-slider-labels" aria-hidden="true"><span>不透明</span><span>更透明</span></div>
        </div>
      </div>
      <div className="appearance-wallpaper appearance-setting-row">
        <div><h3 id="liquid-glass-label">液态玻璃</h3><p id="liquid-glass-description">侧边栏和播放栏的底色全透明时仍保留模糊与折射；播放栏底色需开启播放栏透明。歌曲信息仅使用静态玻璃质感。</p></div>
        <Switch className="appearance-switch" checked={!!liquidGlass}
          disabled={wallpaper?.busy || !onLiquidGlass} aria-labelledby="liquid-glass-label" aria-describedby="liquid-glass-description"
          onCheckedChange={next => onLiquidGlass?.(next)}/>
      </div>
      <div className="appearance-wallpaper appearance-setting-row">
        <div><h3 id="ambient-background-label">主界面氛围流光</h3><p id="ambient-background-description">无壁纸时在主界面底层铺设随封面取色的柔和氛围流光，增强液态玻璃质感</p></div>
        <Switch className="appearance-switch" checked={ambientBackground}
          disabled={wallpaper?.busy} aria-labelledby="ambient-background-label" aria-describedby="ambient-background-description"
          onCheckedChange={setAmbientBackground}/>
      </div>
    </SettingsCard>
    {(wallpaper || onDynamicWallpaper) && <SettingsCard title="背景壁纸">
      {wallpaper && <WallpaperSettings wallpaper={wallpaper} transparent={appearance.transparent} enabled={!!wallpaperEnabled} onEnabled={onWallpaperEnabled!}
        playerTransparent={!!playerTransparent} onPlayerTransparent={onPlayerTransparent!} dynamicEnabled={dynamicWallpaperEnabled}/>}
      {onDynamicWallpaper && <div className="appearance-wallpaper appearance-setting-row"><div><h3>动态壁纸</h3>
        <p>{dynamicWallpaperEnabled ? '动态壁纸扩展已启用，关闭后恢复原有背景' : '在扩展中启用 Wallpaper 动态壁纸'}</p></div>
        <Button variant="secondary" onClick={onDynamicWallpaper}>前往扩展 →</Button></div>}
    </SettingsCard>}
    <SettingsCard title="性能与低功耗">
      <div className="appearance-setting-row">
        <div>
          <h3 id="low-power-mode-label">低功耗 / 性能模式</h3>
          <p id="low-power-mode-description">临时关闭液态玻璃模糊、氛围流光、封面模糊底图及常驻与过渡动画（并暂停动态壁纸），降低 CEF 渲染开销。不会修改原有外观与壁纸设置，关闭后原样恢复。</p>
        </div>
        <Switch className="appearance-switch" checked={lowPowerMode}
          disabled={wallpaper?.busy}
          aria-labelledby="low-power-mode-label" aria-describedby="low-power-mode-description"
          onCheckedChange={setLowPowerMode}/>
      </div>
      {lowPowerMode && <p className="wallpaper-hint" role="status">
        {dynamicWallpaperEnabled
          ? '已开启低功耗模式：高耗能装饰层与动态壁纸已临时停用，关闭开关后将自动恢复原有配置。'
          : '已开启低功耗模式：高耗能装饰层与动效已临时停用，关闭开关后将原样恢复。'}
      </p>}
    </SettingsCard>
  </section>;
}
