import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { registerHooks } from 'node:module';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import ts from 'typescript';

const frontendSrcDir = path.resolve(import.meta.dirname, '../src');

function resolveLocalFile(basePath: string): string | null {
  const candidates = [
    basePath,
    `${basePath}.tsx`,
    `${basePath}.ts`,
    path.join(basePath, 'index.tsx'),
    path.join(basePath, 'index.ts'),
  ];
  for (const candidate of candidates) {
    if (existsSync(candidate)) return candidate;
  }
  return null;
}

registerHooks({
  resolve(specifier, context, nextResolve) {
    if (specifier.startsWith('@/')) {
      const target = resolveLocalFile(path.join(frontendSrcDir, specifier.slice(2)));
      if (target) {
        return { url: pathToFileURL(target).href, shortCircuit: true };
      }
    }
    if (
      (specifier.startsWith('./') || specifier.startsWith('../')) &&
      context.parentURL?.startsWith('file://')
    ) {
      const parentDir = path.dirname(fileURLToPath(context.parentURL));
      if (parentDir.startsWith(frontendSrcDir)) {
        const target = resolveLocalFile(path.resolve(parentDir, specifier));
        if (target) {
          return { url: pathToFileURL(target).href, shortCircuit: true };
        }
      }
    }
    return nextResolve(specifier, context);
  },
  load(url, context, nextLoad) {
    if (url.startsWith('file://') && url.endsWith('.tsx')) {
      const filePath = fileURLToPath(url);
      const source = readFileSync(filePath, 'utf8');
      const { outputText } = ts.transpileModule(source, {
        fileName: filePath,
        compilerOptions: {
          module: ts.ModuleKind.ESNext,
          target: ts.ScriptTarget.ES2022,
          jsx: ts.JsxEmit.ReactJSX,
        },
      });
      return { format: 'module', shortCircuit: true, source: outputText };
    }
    return nextLoad(url, context);
  },
});

const { Switch } = await import('../src/components/ui/switch.tsx');
const { Slider } = await import('../src/components/ui/slider.tsx');
const { Progress } = await import('../src/components/ui/progress.tsx');
const { RadioGroup, RadioGroupItem } = await import('../src/components/ui/radio-group.tsx');
const { Select } = await import('../src/components/ui/select.tsx');
const { StatusBanner } = await import('../src/components/ui/status-banner.tsx');

test('Switch renders role="switch", aria-checked, data-state, and disabled passthrough', () => {
  const checkedHtml = renderToStaticMarkup(
    createElement(Switch, {
      id: 'glass-switch',
      checked: true,
      'aria-labelledby': 'glass-label',
      'aria-describedby': 'glass-desc',
    }),
  );
  assert.match(checkedHtml, /<button[^>]*type="button"/);
  assert.match(checkedHtml, /role="switch"/);
  assert.match(checkedHtml, /aria-checked="true"/);
  assert.match(checkedHtml, /data-slot="switch"/);
  assert.match(checkedHtml, /data-state="checked"/);
  assert.match(checkedHtml, /id="glass-switch"/);
  assert.match(checkedHtml, /aria-labelledby="glass-label"/);
  assert.match(checkedHtml, /aria-describedby="glass-desc"/);

  const uncheckedDisabledHtml = renderToStaticMarkup(
    createElement(Switch, { checked: false, disabled: true }),
  );
  assert.match(uncheckedDisabledHtml, /aria-checked="false"/);
  assert.match(uncheckedDisabledHtml, /data-state="unchecked"/);
  assert.match(uncheckedDisabledHtml, /disabled=""/);
});

test('Slider wraps native input[type=range] with min/max/value/disabled and computed --level', () => {
  const html = renderToStaticMarkup(
    createElement(Slider, {
      id: 'transparency-slider',
      min: 20,
      max: 120,
      value: 70,
      disabled: true,
      onChange: () => {},
    }),
  );
  assert.match(html, /<input[^>]*type="range"/);
  assert.match(html, /id="transparency-slider"/);
  assert.match(html, /class="[^"]*appearance-slider/);
  assert.match(html, /min="20"/);
  assert.match(html, /max="120"/);
  assert.match(html, /value="70"/);
  assert.match(html, /disabled=""/);
  assert.match(html, /--level:50%/);

  const clampedHtml = renderToStaticMarkup(
    createElement(Slider, { min: 0, max: 100, value: 150, onChange: () => {} }),
  );
  assert.match(clampedHtml, /--level:100%/);
});

test('Progress renders role="progressbar", clamps aria-valuenow/aria-valuemax, and supports indeterminate & tone', () => {
  const clampedHigh = renderToStaticMarkup(
    createElement(Progress, { value: 160, max: 120, tone: 'warning' }),
  );
  assert.match(clampedHigh, /data-slot="progress"/);
  assert.match(clampedHigh, /role="progressbar"/);
  assert.match(clampedHigh, /aria-valuemin="0"/);
  assert.match(clampedHigh, /aria-valuemax="120"/);
  assert.match(clampedHigh, /aria-valuenow="120"/);
  assert.match(clampedHigh, /data-tone="warning"/);
  assert.match(clampedHigh, /width:100%/);

  const clampedLow = renderToStaticMarkup(
    createElement(Progress, { value: -15, max: 100, tone: 'danger' }),
  );
  assert.match(clampedLow, /aria-valuenow="0"/);
  assert.match(clampedLow, /data-tone="danger"/);

  const indeterminateHtml = renderToStaticMarkup(
    createElement(Progress, { indeterminate: true, max: 100 }),
  );
  assert.match(indeterminateHtml, /data-state="indeterminate"/);
  assert.doesNotMatch(indeterminateHtml, /aria-valuenow=/);
});

test('RadioGroup and RadioGroupItem render WAI-ARIA radiogroup/radio button semantics', () => {
  const html = renderToStaticMarkup(
    createElement(
      RadioGroup,
      { value: 'dark', 'aria-labelledby': 'mode-label' },
      createElement(RadioGroupItem, { value: 'light' }, '浅色'),
      createElement(RadioGroupItem, { value: 'dark' }, '深色'),
    ),
  );
  assert.match(html, /role="radiogroup"/);
  assert.match(html, /aria-labelledby="mode-label"/);
  assert.match(html, /<button[^>]*role="radio"[^>]*aria-checked="false"[^>]*data-slot="radio-group-item"[^>]*data-state="unchecked"/);
  assert.match(html, /<button[^>]*role="radio"[^>]*aria-checked="true"[^>]*data-slot="radio-group-item"[^>]*data-state="checked"/);
  assert.match(html, />浅色<\/button>/);
  assert.match(html, />深色<\/button>/);
});

test('Select renders combobox trigger with aria-expanded, selected label, and CEF popover no-drag guard', () => {
  const options = [
    { value: 'auto', label: '自动选择' },
    { value: 'flac', label: '无损音质' },
  ] as const;

  const html = renderToStaticMarkup(
    createElement(Select, {
      value: 'flac',
      options,
      'aria-label': '音质选择',
    }),
  );
  assert.match(html, /<button[^>]*role="combobox"/);
  assert.match(html, /aria-expanded="false"/);
  assert.match(html, /aria-haspopup="listbox"/);
  assert.match(html, /aria-label="音质选择"/);
  assert.match(html, />无损音质</);

  const placeholderHtml = renderToStaticMarkup(
    createElement(Select, {
      options,
      placeholder: '选择输出设备',
      disabled: true,
    }),
  );
  assert.match(placeholderHtml, />选择输出设备</);
  assert.match(placeholderHtml, /disabled=""/);

  const selectSource = readFileSync(path.join(frontendSrcDir, 'components/ui/select.tsx'), 'utf8');
  assert.match(selectSource, /tw:z-\[var\(--z-popover\)\]/);
  assert.match(selectSource, /WebkitAppRegion:\s*'no-drag'/);
});

test('StatusBanner sets role="alert" for danger, role="status" for info/empty, and renders title/description/action with SVG icon', () => {
  const dangerHtml = renderToStaticMarkup(
    createElement(StatusBanner, {
      variant: 'danger',
      title: '播放失败',
      description: '音源链接已过期，请刷新后重试。',
      action: createElement('button', { type: 'button' }, '重试'),
    }),
  );
  assert.match(dangerHtml, /role="alert"/);
  assert.match(dangerHtml, /data-variant="danger"/);
  assert.match(dangerHtml, /<svg[^>]*>/);
  assert.match(dangerHtml, />播放失败</);
  assert.match(dangerHtml, />音源链接已过期，请刷新后重试。</);
  assert.match(dangerHtml, />重试<\/button>/);

  const infoHtml = renderToStaticMarkup(
    createElement(StatusBanner, {
      variant: 'info',
      title: '正在同步歌单',
      description: '稍候片刻即可完成。',
    }),
  );
  assert.match(infoHtml, /role="status"/);
  assert.match(infoHtml, /data-variant="info"/);
  assert.match(infoHtml, /<svg[^>]*>/);

  const emptyHtml = renderToStaticMarkup(
    createElement(StatusBanner, {
      variant: 'empty',
      title: '暂无本地歌曲',
    }),
  );
  assert.match(emptyHtml, /role="status"/);
  assert.match(emptyHtml, /data-variant="empty"/);
  assert.match(emptyHtml, /<svg[^>]*>/);
});
