import { useState, type CSSProperties, type SyntheticEvent } from 'react';
import { Button } from './ui/button';
import { SettingsCard } from './ui/settings-card';
import { Slider } from './ui/slider';
import { Switch } from './ui/switch';
import CoverImage from './CoverImage';
import { sampleCoverColor } from '../composables/vinylColor';
import { useLyricsDisplay } from '../composables/useLyricsDisplay';
import { useLyricsLayout } from '../composables/useLyricsLayout';
import { useWordLyrics } from '../composables/useWordLyrics';

export default function LyricsSettings({ coverUrl = '' }: { coverUrl?: string }) {
  const [settings, setSettings] = useLyricsDisplay();
  const [lyricsLayout, setLyricsLayout] = useLyricsLayout();
  const [wordLyrics, setWordLyrics] = useWordLyrics();
  const [sample, setSample] = useState({ url: '', color: '' });
  function sampleCover(event: SyntheticEvent<HTMLDivElement>) {
    if (event.target instanceof HTMLImageElement) setSample({ url: coverUrl, color: sampleCoverColor(event.target) });
  }
  const color = settings.colorMode === 'cover' && sample.url === coverUrl ? sample.color : '';
  return <section className="settings-content lyrics-settings" aria-label="歌词设置">
    <SettingsCard title="显示与排版">
      <div className="appearance-mode"><h3 id="lyrics-layout-label">沉浸歌词排版</h3>
        <div className="appearance-segments" role="group" aria-labelledby="lyrics-layout-label">
          {(['split', 'centered'] as const).map(layout => <Button key={layout} variant="unstyled" className="appearance-segment" aria-pressed={lyricsLayout === layout}
            onClick={() => setLyricsLayout(layout)}>{layout === 'split' ? '双栏沉浸' : '居中纯享'}</Button>)}
        </div>
      </div>
      <div className="appearance-mode"><h3 id="lyrics-alignment-label">歌词对齐方式</h3>
        <div className="appearance-segments" role="group" aria-labelledby="lyrics-alignment-label">
          {(['left', 'center'] as const).map(alignment => <Button key={alignment} variant="unstyled" className="appearance-segment" aria-pressed={settings.alignment === alignment}
            onClick={() => setSettings({ ...settings, alignment })}>{alignment === 'left' ? '左对齐' : '居中对齐'}</Button>)}
        </div>
      </div>
      <div className="appearance-mode"><h3 id="lyrics-color-label">歌词字体颜色</h3>
        <div className="appearance-segments" role="group" aria-labelledby="lyrics-color-label">
          {(['theme', 'cover'] as const).map(colorMode => <Button key={colorMode} variant="unstyled" className="appearance-segment" aria-pressed={settings.colorMode === colorMode}
            onClick={() => setSettings({ ...settings, colorMode })}>{colorMode === 'theme' ? '跟随主题色调' : '跟随歌曲封面'}</Button>)}
        </div>
      </div>
      <div className="appearance-level">
        <div className="appearance-setting-row"><label htmlFor="lyrics-font-size">歌词字体大小</label><output htmlFor="lyrics-font-size">{settings.fontSize}px</output></div>
        <Slider id="lyrics-font-size" className="appearance-slider" min={16} max={32} step={1} value={settings.fontSize}
          aria-valuetext={`${settings.fontSize}像素`}
          onChange={e => setSettings({ ...settings, fontSize: Number(e.currentTarget.value) })}/>
      </div>
      <div className="appearance-setting-row">
        <div>
          <h3 id="word-lyrics-label">逐字扫光效果</h3>
          <p id="word-lyrics-description">对包含逐字时间轴的歌词（KRC / QRC / YRC / 增强 LRC）渲染柔和扫光；开启低功耗或减少动态效果时自动降级为整行高亮。</p>
        </div>
        <Switch className="appearance-switch" checked={wordLyrics}
          aria-labelledby="word-lyrics-label" aria-describedby="word-lyrics-description"
          onCheckedChange={setWordLyrics}/>
      </div>
    </SettingsCard>
    <SettingsCard title="实时预览">
      <div className={`lyrics-preview${wordLyrics ? ' word-preview' : ''}`} aria-label="歌词预览" style={{ textAlign: settings.alignment, fontSize: settings.fontSize,
        ...(color ? { '--vinyl-color': color, '--lyrics-color': 'var(--lyric-vinyl)' } : {}) } as CSSProperties}>
        <p>晚风轻轻吹过耳边</p><p className="current">{wordLyrics ? <span className="lyric-word-preview">让音乐陪你走远</span> : '让音乐陪你走远'}</p><p>每段旋律都值得留恋</p>
      </div>
    </SettingsCard>
    {settings.colorMode === 'cover' && coverUrl && <div hidden aria-hidden="true" onLoadCapture={sampleCover}><CoverImage url={coverUrl}/></div>}
  </section>;
}
