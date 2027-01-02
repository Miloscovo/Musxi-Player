import { useState, type CSSProperties, type SyntheticEvent } from 'react';
import { SettingsCard } from './ui/settings-card';
import { SegmentedControl } from './ui/segmented-control';
import { Slider } from './ui/slider';
import { Switch } from './ui/switch';
import CoverImage from './CoverImage';
import { sampleCoverColor } from '../composables/vinylColor';
import { LYRIC_WEIGHT_OPTIONS, lyricFontWeightValue } from '../composables/lyricsDisplay';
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
  const previewStyle = {
    textAlign: settings.alignment,
    fontSize: settings.fontSize,
    '--lyrics-weight': String(lyricFontWeightValue(settings.lyricWeight)),
    '--lyrics-translation-weight': String(lyricFontWeightValue(settings.translationWeight)),
    ...(color ? { '--vinyl-color': color, '--lyrics-color': 'var(--lyric-vinyl)' } : {}),
  } as CSSProperties;

  return <section className="settings-content lyrics-settings" aria-label="歌词设置">
    <SettingsCard title="显示与排版">
      <div className="appearance-mode"><h3 id="lyrics-layout-label">沉浸歌词排版</h3>
        <SegmentedControl
          ariaLabelledBy="lyrics-layout-label"
          value={lyricsLayout}
          onChange={setLyricsLayout}
          options={[
            { id: 'split', label: '双栏沉浸' },
            { id: 'centered', label: '居中纯享' },
          ]}
        />
      </div>
      <div className="appearance-mode"><h3 id="lyrics-alignment-label">歌词对齐方式</h3>
        <SegmentedControl
          ariaLabelledBy="lyrics-alignment-label"
          value={settings.alignment}
          onChange={alignment => setSettings({ ...settings, alignment })}
          options={[
            { id: 'left', label: '左对齐' },
            { id: 'center', label: '居中对齐' },
          ]}
        />
      </div>
      <div className="appearance-mode"><h3 id="lyrics-color-label">歌词字体颜色</h3>
        <SegmentedControl
          ariaLabelledBy="lyrics-color-label"
          value={settings.colorMode}
          onChange={colorMode => setSettings({ ...settings, colorMode })}
          options={[
            { id: 'theme', label: '跟随主题色调' },
            { id: 'cover', label: '跟随歌曲封面' },
          ]}
        />
      </div>
      <div className="appearance-mode"><h3 id="lyrics-weight-label">原文字重</h3>
        <SegmentedControl
          ariaLabelledBy="lyrics-weight-label"
          value={settings.lyricWeight}
          onChange={lyricWeight => setSettings({ ...settings, lyricWeight })}
          options={LYRIC_WEIGHT_OPTIONS.map(opt => ({ id: opt.id, label: opt.label }))}
        />
      </div>
      <div className="appearance-mode"><h3 id="lyrics-translation-weight-label">译文字重</h3>
        <SegmentedControl
          ariaLabelledBy="lyrics-translation-weight-label"
          value={settings.translationWeight}
          onChange={translationWeight => setSettings({ ...settings, translationWeight })}
          options={LYRIC_WEIGHT_OPTIONS.map(opt => ({ id: opt.id, label: opt.label }))}
        />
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
          <p id="word-lyrics-description">对包含逐字时间轴的歌词（KRC / QRC / YRC / 增强 LRC）渲染柔和扫光与轻微浮起；开启低功耗或减少动态效果时自动降级为整行高亮。</p>
        </div>
        <Switch className="appearance-switch" checked={wordLyrics}
          aria-labelledby="word-lyrics-label" aria-describedby="word-lyrics-description"
          onCheckedChange={setWordLyrics}/>
      </div>
      <div className="appearance-setting-row">
        <div>
          <h3 id="blur-inactive-label">非当前行景深模糊</h3>
          <p id="blur-inactive-description">按距离轻度柔化非当前歌词以突出焦点，悬停或滚动浏览时自动恢复清晰；低功耗模式自动关闭。</p>
        </div>
        <Switch className="appearance-switch" checked={settings.blurInactive}
          aria-labelledby="blur-inactive-label" aria-describedby="blur-inactive-description"
          onCheckedChange={blurInactive => setSettings({ ...settings, blurInactive })}/>
      </div>
    </SettingsCard>
    <SettingsCard title="实时预览">
      <div
        className={`lyrics-preview${wordLyrics ? ' word-preview' : ''}${settings.blurInactive ? ' blur-preview' : ''}`}
        aria-label="歌词预览"
        style={previewStyle}
      >
        <p className="preview-near">晚风轻轻吹过耳边</p>
        <p className="current">
          {wordLyrics ? <span className="lyric-word-preview">让音乐陪你走远</span> : '让音乐陪你走远'}
          <small>Let the music carry you away</small>
        </p>
        <p className="preview-near">每段旋律都值得留恋</p>
      </div>
    </SettingsCard>
    {settings.colorMode === 'cover' && coverUrl && <div hidden aria-hidden="true" onLoadCapture={sampleCover}><CoverImage url={coverUrl}/></div>}
  </section>;
}
