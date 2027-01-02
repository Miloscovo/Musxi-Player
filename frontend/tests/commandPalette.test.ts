import assert from 'node:assert/strict';
import test from 'node:test';
import { filterCommandItems, type CommandItem } from '../src/composables/commandPalette.ts';

const noop = () => {};
const sample: CommandItem[] = [
  { id: 'play', group: '播放', title: '播放 / 暂停', keywords: ['play', 'pause', 'space'], run: noop },
  { id: 'lyrics', group: '导航', title: '展开 / 收起沉浸歌词', keywords: ['gc', 'lyrics'], run: noop },
  { id: 'dark', group: '外观', title: '切换为深色主题', keywords: ['dark', 'theme'], run: noop },
  { id: 'pl-1', group: '歌单', title: '深夜写代码歌单', subtitle: '42 首', run: noop },
];

test('filterCommandItems ranks exact/prefix/keyword matches and appends search fallback', () => {
  assert.equal(filterCommandItems(sample, '').length, 4);

  const byKeyword = filterCommandItems(sample, 'lyrics');
  assert.equal(byKeyword[0].id, 'lyrics');

  const byTitle = filterCommandItems(sample, '深夜');
  assert.equal(byTitle[0].id, 'pl-1');

  const withFallback = filterCommandItems(sample, '周杰伦', () => {});
  assert.equal(withFallback.at(-1)?.group, '搜索');
  assert.match(withFallback.at(-1)?.title || '', /周杰伦/);
});
