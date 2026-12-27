import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import {
  DESKTOP_BREAKPOINTS,
  TRACK_ROW_COMPACT_BREAKPOINT,
  TRACK_ROW_HEIGHT,
  desktopBreakpointForWidth,
  trackRowHeightForWidth,
} from '../src/styles/breakpoints.ts';

const srcDir = path.resolve(import.meta.dirname, '../src');

test('desktop breakpoints and track row height helpers match the locked 4-tier thresholds', () => {
  assert.deepEqual(DESKTOP_BREAKPOINTS, {
    compact: 680,
    narrow: 860,
    standard: 1100,
  });
  assert.equal(TRACK_ROW_COMPACT_BREAKPOINT, 1100);
  assert.deepEqual(TRACK_ROW_HEIGHT, { compact: 70, wide: 61 });

  assert.equal(trackRowHeightForWidth(680), 70);
  assert.equal(trackRowHeightForWidth(860), 70);
  assert.equal(trackRowHeightForWidth(1100), 70);
  assert.equal(trackRowHeightForWidth(1101), 61);
  assert.equal(trackRowHeightForWidth(1440), 61);

  assert.equal(desktopBreakpointForWidth(680), 'compact');
  assert.equal(desktopBreakpointForWidth(681), 'narrow');
  assert.equal(desktopBreakpointForWidth(860), 'narrow');
  assert.equal(desktopBreakpointForWidth(861), 'standard');
  assert.equal(desktopBreakpointForWidth(1100), 'standard');
  assert.equal(desktopBreakpointForWidth(1101), 'wide');
});

test('tokens.css defines the unified token layer, z-index ladder, accent split, and legacy aliases', () => {
  const tokensCss = readFileSync(path.join(srcDir, 'styles/tokens.css'), 'utf8');

  assert.match(tokensCss, /@layer\s+tokens\s*\{/);
  assert.match(tokensCss, /--z-page-header:\s*20\s*;/);
  assert.match(tokensCss, /--z-shell:\s*30\s*;/);
  assert.match(tokensCss, /--z-player:\s*40\s*;/);
  assert.match(tokensCss, /--accent-fill:\s*#0a7c67\s*;/);
  assert.match(tokensCss, /--accent-text:\s*#0a7c67\s*;/);
  assert.match(tokensCss, /--accent-text:\s*#2459a3\s*;/);
  assert.match(tokensCss, /--accent-text:\s*#c23379\s*;/);
  assert.match(tokensCss, /--accent-text:\s*#b32d33\s*;/);
  assert.match(tokensCss, /--opaque-side:/);
  assert.match(tokensCss, /--opaque-dock:/);
  assert.match(tokensCss, /--hover-surface:\s*rgba\(255,\s*255,\s*255,\s*0\.08\)\s*;/);
  assert.match(tokensCss, /--hover-surface:\s*rgba\(21,\s*29,\s*34,\s*0\.07\)\s*;/);
  assert.match(tokensCss, /--state-danger:/);
  assert.match(tokensCss, /--state-warning:/);
  assert.match(tokensCss, /--state-info:/);
  assert.match(tokensCss, /--ease-standard:\s*cubic-bezier\(0\.22,\s*1,\s*0\.36,\s*1\)\s*;/);
  assert.match(tokensCss, /@media\s*\(prefers-reduced-motion:\s*reduce\)/);
});

test('shadcn.css, style.css, and main.tsx preserve layer ordering and remove global button variant hover hijacks', () => {
  const mainTsx = readFileSync(path.join(srcDir, 'main.tsx'), 'utf8');
  const shadcnCss = readFileSync(path.join(srcDir, 'shadcn.css'), 'utf8');
  const styleCss = readFileSync(path.join(srcDir, 'style.css'), 'utf8');

  const tokensImportIdx = mainTsx.indexOf("import './styles/tokens.css';");
  const styleImportIdx = mainTsx.indexOf("import './style.css';");
  assert.ok(tokensImportIdx >= 0 && styleImportIdx > tokensImportIdx);

  assert.match(shadcnCss, /@import\s+"tailwindcss\/theme\.css"\s+layer\(theme\)\s+prefix\(tw\);/);
  assert.match(shadcnCss, /--color-accent-text:\s*var\(--accent-text\)\s*;/);
  assert.match(shadcnCss, /--color-destructive:\s*var\(--state-danger\)\s*;/);

  assert.match(styleCss, /^@layer\s+theme,\s*tokens,\s*legacy,\s*components,\s*utilities;/);
  assert.doesNotMatch(styleCss, /:root\s+\[data-variant=default\]/);
  assert.doesNotMatch(styleCss, /\[data-variant=default\],\[data-variant=secondary\]/);
  assert.match(styleCss, /\.player\s*\{\s*z-index:\s*var\(--z-player\)/);
  assert.match(styleCss, /\.library-content>header\s*\{[^}]*z-index:\s*var\(--z-page-header\)/);
  assert.match(styleCss, /\.sidebar-rail\s*\{[^}]*z-index:\s*var\(--z-shell\)/);
  assert.match(styleCss, /\.library-shell\[data-theme=glass-light\]\s*:is\(\.welcome,\.collection-search\)/);
  assert.match(styleCss, /\.library-shell\[data-theme=glass\]\s*:is\(\.welcome,\.collection-search\)/);
});

test('Tailwind @source, standalone CSS layers, error tokens, and glass-light hover overrides stay clean', () => {
  const shadcnCss = readFileSync(path.join(srcDir, 'shadcn.css'), 'utf8');
  const liquidGlassCss = readFileSync(path.join(srcDir, 'liquid-glass.css'), 'utf8');
  const overlayCss = readFileSync(path.join(srcDir, 'fullscreen-app-overlay.css'), 'utf8');
  const styleCss = readFileSync(path.join(srcDir, 'style.css'), 'utf8');

  assert.match(shadcnCss, /@source\s+"\.\/components";/);
  assert.match(shadcnCss, /@source\s+"\.\/views";/);
  assert.match(shadcnCss, /@source\s+"\.\/App\.tsx";/);
  assert.match(shadcnCss, /@layer\s+tokens\s*\{[\s\S]*--tw-primary-contrast:/);

  assert.match(liquidGlassCss, /^@layer\s+theme,\s*tokens,\s*legacy,\s*components,\s*utilities;/);
  assert.match(liquidGlassCss, /@layer\s+legacy\s*\{/);

  assert.match(overlayCss, /^@layer\s+theme,\s*tokens,\s*legacy,\s*components,\s*utilities;/);
  assert.match(overlayCss, /@layer\s+legacy\s*\{/);

  const errorRules = styleCss.match(/\.playback-settings-error[^{]*\{[^}]*\}/g) ?? [];
  assert.ok(errorRules.length > 0, 'expected .playback-settings-error rules in style.css');
  for (const rule of errorRules) {
    assert.doesNotMatch(rule, /!important/);
  }
  assert.ok(
    errorRules.some(rule => /color:\s*var\(--state-danger\)/.test(rule)),
    'expected .playback-settings-error to use var(--state-danger)',
  );

  assert.doesNotMatch(styleCss, /\[data-theme=glass-light\][^{]*\{\s*--hover-surface:\s*#ffffff26/);
  assert.doesNotMatch(styleCss, /zoom\s*:\s*\.?82/);
  assert.match(styleCss, /main\.app-shell\[data-player-layout="topbar"\]\s+\.floating-notice-layer\s*\{\s*bottom:\s*16px/);
  assert.match(styleCss, /@container\s+library-content\s*\(max-width:\s*780px\)/);

  const appTsx = readFileSync(path.join(srcDir, 'App.tsx'), 'utf8');
  const lyricsViewTsx = readFileSync(path.join(srcDir, 'views/LyricsView.tsx'), 'utf8');
  assert.doesNotMatch(appTsx, /clipLyricsPlayer|onPlayerCover|\.style\.clipPath/);
  assert.doesNotMatch(lyricsViewTsx, /onUpdate\s*=/);
  assert.match(appTsx, /'--lyrics-cover-height': playerCollapsed \? .*playerHeight.* : undefined/);
  assert.match(appTsx, /'--preview-space': .*previewSpace/);
  assert.match(appTsx, /'--notice-height': .*noticeHeight/);
  assert.doesNotMatch(appTsx, /style\.setProperty\('--(?:preview-space|notice-height)'/);
  assert.match(styleCss, /@property --lyrics-cover-height\s*\{[^}]*inherits:\s*true/);
  assert.match(styleCss, /transition:\s*--lyrics-cover-height\s/);
  assert.match(styleCss, /\.player\[data-lyrics-mode\]\s*\{[^}]*clip-path:\s*inset\(var\(--lyrics-cover-height\)/);
  assert.match(styleCss, /\.lyrics-page\s*\{[^}]*bottom:\s*calc\(-1 \* var\(--lyrics-cover-height\)/);

  for (const deadSelector of [
    /\.brand\b/,
    /\.hero\b/,
    /\.art\b/,
    /\.now-playing\b/,
    /\.modal-backdrop\b/,
    /\.pagination\b/,
    /\.search-form\b/,
    /\.track-id\b/,
    /\.note\b/,
    /\.eyebrow\b/,
    /\.extension-card\s*\{/,
    /\.connection\b/,
  ]) {
    assert.doesNotMatch(styleCss, deadSelector, `dead legacy selector ${deadSelector} should stay removed`);
  }
  assert.match(styleCss, /\.settings-card\s*\{/);
  assert.match(styleCss, /\.ui-skeleton\s*\{/);
  assert.match(styleCss, /\.lyrics-preview\s*\{[^}]*width:\s*min\(560px,\s*100%\)/);
  assert.match(styleCss, /\.playlist-hero\s*\{/);
  assert.match(styleCss, /\.queue-source-badge\[data-borrowed="true"\]/);
  assert.match(styleCss, /\.playback-platform\[data-borrowed-source="true"\]/);
  assert.match(styleCss, /\.lyrics-aurora-background\s*\{/);
  assert.match(styleCss, /\.lyrics-aurora-blob\s*\{/);
  assert.match(styleCss, /\.lyrics-page:is\(\[data-cover-background\],\[data-aurora-background\]\)\s*\{[^}]*--accent-soft:/);
  assert.match(styleCss, /@media\s*\(prefers-reduced-motion:\s*reduce\)\s*\{[\s\S]*?\.lyrics-aurora-blob\s*\{\s*animation:\s*none/);
  assert.match(styleCss, /\.player-surface\s*\{[^}]*border-radius:\s*18px/);
  assert.match(styleCss, /\.play-controls\s+\.play-button\s*\{[^}]*background:\s*var\(--accent-fill\)/);
  assert.match(styleCss, /\.player\[data-player-layout="topbar"\]\s+\.player-now-capsule\s*\{/);
  assert.match(styleCss, /\.playlist-hero-primary[^{]*\{[^}]*background:\s*var\(--accent-fill\)/);
  assert.match(styleCss, /\.lyrics-lines\s+li\[aria-current=true\]\s+button\s*\{[^}]*transform:\s*scale\(1\)/);
  assert.match(liquidGlassCss, /\.liquid-glass-warp\s*\{\s*display:\s*none/);
  assert.match(styleCss, /\.sidebar-update-dot\s*\{/);
  assert.match(styleCss, /--scrollbar-thumb/);
  assert.doesNotMatch(styleCss, /\.app-ambient-blob:where\(\.blob-1\)[^{]*\{[^}]*animation:/);
  assert.match(styleCss, /\.app-ambient-layer\s*\{/);
  assert.match(styleCss, /\.sidebar-account-pill\s*\{/);
  assert.match(styleCss, /\.queue-song-cover\s*\{/);
  assert.match(styleCss, /\.song\.track-row\.active\s*\{/);
  assert.match(styleCss, /\.lyrics-toggle\s*>\s*svg\s*\{/);
  assert.match(styleCss, /@keyframes\s+track-loading\s*\{/);
  assert.doesNotMatch(styleCss, /62%,\s*transparent/);

  assert.doesNotMatch(styleCss, /aurora-drift-/);
  assert.doesNotMatch(styleCss, /vinyl-flow/);
  assert.match(styleCss, /\.queue-pages input\s*\{[^}]*appearance:\s*textfield/);
  assert.match(styleCss, /\.queue-pages input::-webkit-inner-spin-button/);
  assert.match(styleCss, /button\{border:0;background:transparent;color:inherit;cursor:pointer\}/);
  assert.doesNotMatch(styleCss, /\.play-button\[aria-label="播放"\]\s+svg\s*\{[^}]*translateX\(1px\)/);
  assert.doesNotMatch(styleCss, /\.lyrics-inline-play\[aria-label="播放"\]\s+svg\s*\{[^}]*translateX\(1px\)/);
  assert.match(styleCss, /\.player\[data-player-layout="topbar"\]\s+\.lyrics-toggle\s*>\s*svg\s*\{[^}]*width:\s*20px;[^}]*height:\s*20px/);
  assert.match(styleCss, /main\.app-shell\[data-player-layout="floating"\]:not\(\.compact-player\):has\(\.lyrics-page\)\s*>\s*\.player:not\(\[data-lyrics-collapsed\]\)\s*\{\s*background:\s*var\(--surface\)\s*\}/);
  assert.match(styleCss, /main\.app-shell\[data-player-layout="floating"\]:not\(\.compact-player\):has\(\.lyrics-page\)\s+\.app-body\[data-queue-overlay\]\s+\.queue-panel\.queue-drawer\s*\{[^}]*top:\s*44px;[^}]*right:\s*14px;[^}]*border-radius:\s*14px/);
  assert.match(styleCss, /\.lyrics-cover-background::after\s*\{[^}]*#080d1a 100%/);
  assert.match(styleCss, /\.lyrics-aurora-background::after\s*\{[^}]*#080d1a 100%/);
  assert.match(styleCss, /\.library-shell\[data-theme=glass-light\]\s*:is\(\.settings-card,\.wallpaper-extension-card,\.local-extension-card,\.wallpaper-project\)\s*\{\s*background:\s*color-mix\([^}]*var\(--background-opacity,1\)(?![^}]*backdrop-filter)/);
  assert.match(styleCss, /\.library-shell\[data-theme=glass\]\s*:is\(\.settings-card,\.wallpaper-extension-card,\.local-extension-card,\.wallpaper-project\)\s*\{\s*background:\s*color-mix\([^}]*var\(--background-opacity,1\)(?![^}]*backdrop-filter)/);
  assert.match(styleCss, /\.library-shell\[data-theme=glass-light\]\s+\.sidebar-account-pill\s*\{[^}]*var\(--background-opacity,1\)[^}]*transition:\s*none/);
  assert.match(styleCss, /\.library-shell\[data-theme=glass\]\s+\.sidebar-account-pill\s*\{[^}]*var\(--background-opacity,1\)[^}]*transition:\s*none/);
  assert.match(styleCss, /\.library-shell\[data-theme=glass-light\]\s*:is\(\.update-status,\.update-download-progress,\.lyrics-preview,\.extension-page input\)\s*\{[^}]*var\(--background-opacity,1\)[^}]*transition:\s*none/);
  assert.match(styleCss, /\.library-shell\[data-theme=glass\]\s*:is\(\.update-status,\.update-download-progress,\.lyrics-preview,\.extension-page input\)\s*\{[^}]*var\(--background-opacity,1\)[^}]*transition:\s*none/);
  assert.match(styleCss, /\.library-shell\[data-theme=glass-light\]\s*:is\(\.wallpaper-selection,\.wallpaper-preview-bar\)\s*\{[^}]*var\(--background-opacity,1\)[^}]*transition:\s*none/);
  assert.match(styleCss, /\.library-shell\[data-theme=glass\]\s*:is\(\.wallpaper-selection,\.wallpaper-preview-bar\)\s*\{[^}]*var\(--background-opacity,1\)[^}]*transition:\s*none/);
});

test('Wave 5 low-power CSS contracts disable blur, decorative layers, and continuous animations without breaking smoke selector order', () => {
  const tokensCss = readFileSync(path.join(srcDir, 'styles/tokens.css'), 'utf8');
  const liquidGlassCss = readFileSync(path.join(srcDir, 'liquid-glass.css'), 'utf8');
  const shadcnCss = readFileSync(path.join(srcDir, 'shadcn.css'), 'utf8');
  const overlayCss = readFileSync(path.join(srcDir, 'fullscreen-app-overlay.css'), 'utf8');
  const styleCss = readFileSync(path.join(srcDir, 'style.css'), 'utf8');
  const appearanceSettingsTsx = readFileSync(path.join(srcDir, 'components/AppearanceSettings.tsx'), 'utf8');

  assert.match(tokensCss, /:root\[data-low-power="true"\]\s*\{[^}]*--dur-fast:\s*0ms/);
  assert.match(liquidGlassCss, /:root\[data-low-power="true"\]\s+\.liquid-glass-surface\s*\{\s*display:\s*none/);
  assert.match(liquidGlassCss, /:root\[data-low-power="true"\]\s+\.liquid-glass-blur\s*\{[^}]*backdrop-filter:\s*none/);
  assert.match(shadcnCss, /:root\[data-low-power="true"\]\s+\[data-slot="progress-indicator"\]\[data-state="indeterminate"\]\s*\{[^}]*animation:\s*none/);
  assert.match(overlayCss, /:root\[data-low-power="true"\][^{]*\.dl-capsule\s*\{[^}]*backdrop-filter:\s*none/);
  assert.match(styleCss, /:root\[data-low-power="true"\],:root\[data-low-power="true"\]\s+\*\s*\{\s*scroll-behavior:\s*auto/);
  assert.match(styleCss, /:root\[data-low-power="true"\]\s+:is\(\.app-ambient-layer,\.lyrics-aurora-background,\.lyrics-cover-background\)\s*\{\s*display:\s*none/);
  assert.match(styleCss, /:root\[data-low-power="true"\]\s+:is\([^\n]*\.player-surface[^\n]*\)/);
  assert.match(styleCss, /:root\[data-low-power="true"\]\s+\.library-shell\[data-theme\]\s+:is\(\.welcome,\.collection-search\)\s*\{\s*backdrop-filter:\s*none;\s*-webkit-backdrop-filter:\s*none/);
  assert.match(styleCss, /:root\[data-low-power="true"\]\s+:is\([^)]*\.vinyl-disc[^)]*\.queue-cover-eq i[^)]*\.ui-skeleton[^)]*\)\s*\{\s*animation:\s*none/);

  // smoke.ts grabs the first .appearance-switch as the transparency toggle.
  const transparencyIdx = appearanceSettingsTsx.indexOf('id="transparency-label"');
  const lowPowerIdx = appearanceSettingsTsx.indexOf('id="low-power-mode-label"');
  assert.ok(transparencyIdx >= 0 && lowPowerIdx > transparencyIdx, 'low-power switch must stay after transparency switch');
});
