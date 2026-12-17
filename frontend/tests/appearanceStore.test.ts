import { test } from 'node:test';
import assert from 'node:assert/strict';
import { applyAppearanceToDocument, createAppearanceStore } from '../src/stores/appearanceStore.ts';
import { createWindowShellService, type WindowApi } from '../src/stores/windowShellService.ts';
import { formatUserError } from '../src/lib/formatUserError.ts';
import type { Theme, WindowState } from '../src/native/window.ts';

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

function mockDocument() {
  const dataset: Record<string, string> = {};
  const properties = new Map<string, string>();
  const doc = {
    documentElement: {
      dataset,
      style: {
        setProperty(name: string, value: string) {
          properties.set(name, value);
        },
      },
    },
  } as unknown as Document;
  return { doc, dataset, properties };
}

test('windowShellService.syncTheme discards late out-of-order responses and errors', async () => {
  const pending = new Map<Theme, ReturnType<typeof deferred<WindowState>>>();
  const baseState: WindowState = { enabled: true, maximized: false };
  const api: WindowApi = {
    getState: async () => baseState,
    minimize: async () => baseState,
    maximize: async () => baseState,
    minimizeToTray: async () => baseState,
    setCompact: async () => baseState,
    close: async () => baseState,
    setTheme: (theme: Theme) => {
      const d = deferred<WindowState>();
      pending.set(theme, d);
      return d.promise;
    },
  };

  const shell = createWindowShellService(api);
  const pLight = shell.syncTheme('light');
  const pGlass = shell.syncTheme('glass');
  const pDark = shell.syncTheme('dark');

  pending.get('dark')!.resolve({ enabled: true, maximized: true, compact: false });
  assert.equal(await pDark, true);
  assert.deepEqual(shell.getState().state, { enabled: true, maximized: true, compact: false });
  assert.equal(shell.getState().error, '');

  pending.get('glass')!.resolve({ enabled: true, maximized: false, compact: true });
  assert.equal(await pGlass, false);
  assert.deepEqual(shell.getState().state, { enabled: true, maximized: true, compact: false });
  assert.equal(shell.getState().error, '');

  pending.get('light')!.reject(new Error('late light failure'));
  assert.equal(await pLight, false);
  assert.deepEqual(shell.getState().state, { enabled: true, maximized: true, compact: false });
  assert.equal(shell.getState().error, '');
});

test('applyAppearanceToDocument writes exact attributes and CSS variables for main, overlay, and tray', () => {
  const main = mockDocument();
  applyAppearanceToDocument(main.doc, { theme: 'glass', tone: 'blue', transparency: 40, playerTransparent: true }, 'main');
  assert.equal(main.dataset.theme, 'glass');
  assert.equal(main.dataset.tone, 'blue');
  assert.equal(main.properties.get('--background-opacity'), '0.6');
  assert.equal(main.properties.get('--player-background-opacity'), '0.6');

  const overlay = mockDocument();
  applyAppearanceToDocument(overlay.doc, { theme: 'glass-light', tone: 'pink', transparency: 25, playerTransparent: true }, 'overlay');
  assert.equal(overlay.dataset.theme, 'glass-light');
  assert.equal(overlay.dataset.tone, 'pink');
  assert.equal(overlay.properties.get('--background-opacity'), '0.75');
  assert.equal(overlay.properties.has('--player-background-opacity'), false);

  const trayCases: Array<[Theme, 'light' | 'dark']> = [
    ['glass-light', 'light'],
    ['glass', 'dark'],
    ['light', 'light'],
    ['dark', 'dark'],
  ];
  for (const [theme, expected] of trayCases) {
    const tray = mockDocument();
    applyAppearanceToDocument(tray.doc, { theme, tone: 'red', transparency: 60, playerTransparent: true }, 'tray');
    assert.equal(tray.dataset.theme, expected);
    assert.equal(tray.dataset.tone, 'red');
    assert.equal(tray.properties.get('--background-opacity'), '1');
    assert.equal(tray.properties.has('--player-background-opacity'), false);
  }
});

test('appearanceStore never writes localStorage while in preview state', () => {
  const values = new Map<string, string>();
  let writes = 0;
  const storage = {
    getItem: (key: string) => values.get(key) ?? null,
    setItem: (key: string, value: string) => {
      writes += 1;
      values.set(key, value);
    },
  };
  const store = createAppearanceStore(storage, false);
  store.dispatch({ type: 'begin' });
  store.dispatch({ type: 'transparency', value: 20 });
  assert.equal(writes, 0);
  assert.equal(store.getState().active.transparency, 20);
  store.dispatch({ type: 'apply' });
  assert.ok(writes > 0);
  assert.equal(values.get('musxi-transparency'), '20');
});

test('formatUserError strips paths, tokens, bearer headers, and truncates long text', () => {
  const winErr = formatUserError(
    new Error('无法打开 C:\\Users\\alice\\AppData\\Local\\musxi\\secret.db\n    at load (/Users/alice/app.ts:10:2)'),
    '操作失败',
  );
  assert.equal(winErr.includes('C:\\'), false);
  assert.equal(winErr.includes('/Users/'), false);
  assert.equal(winErr.includes('at load'), false);
  assert.equal(winErr, '无法打开');

  const tokenErr = formatUserError(
    '同步失败 https://api.example.com/v1?token=abc123&access_token=xyz789 Bearer super_secret_jwt cookie=sid=999 /home/bob/key.pem',
    '同步失败',
    120,
  );
  assert.equal(tokenErr.includes('abc123'), false);
  assert.equal(tokenErr.includes('xyz789'), false);
  assert.equal(tokenErr.includes('super_secret_jwt'), false);
  assert.equal(tokenErr.includes('sid=999'), false);
  assert.equal(tokenErr.includes('/home/bob'), false);

  assert.equal(formatUserError(new Error('ETIMEDOUT while fetching'), '默认错误'), '请求超时，请稍后重试');
  assert.equal(formatUserError('   ', '默认错误'), '默认错误');

  const longText = '这是一段非常长的错误信息用来验证截断逻辑是否能够准确按照字符数进行截断并且附带省略号输出';
  const truncated = formatUserError(longText, '默认错误', 20);
  assert.equal(Array.from(truncated).length, 20);
  assert.equal(truncated.endsWith('…'), true);
});
