export type CommandGroup = '播放' | '定时关闭' | '导航' | '歌单' | '外观' | '搜索';

export interface CommandItem {
  readonly id: string;
  readonly group: CommandGroup;
  readonly title: string;
  readonly subtitle?: string;
  readonly keywords?: readonly string[];
  readonly shortcut?: string;
  readonly run: () => void;
}

function scoreField(text: string, query: string): number {
  const hay = text.toLowerCase();
  if (hay === query) return 120;
  if (hay.startsWith(query)) return 90;
  const idx = hay.indexOf(query);
  if (idx >= 0) return Math.max(40, 75 - idx);
  // Ordered subsequence fuzzy match
  let qi = 0;
  let score = 0;
  let streak = 0;
  for (let i = 0; i < hay.length && qi < query.length; i++) {
    if (hay[i] === query[qi]) {
      qi++;
      streak++;
      score += 6 + streak * 3;
    } else {
      streak = 0;
    }
  }
  return qi === query.length ? score : 0;
}

export function filterCommandItems(
  items: readonly CommandItem[],
  rawQuery: string,
  fallbackSearch?: (query: string) => void,
): CommandItem[] {
  const query = rawQuery.trim().toLowerCase();
  if (!query) return items.slice(0, 40);

  const scored: Array<{ item: CommandItem; score: number }> = [];
  for (const item of items) {
    let best = scoreField(item.title, query);
    if (item.subtitle) best = Math.max(best, scoreField(item.subtitle, query) - 10);
    if (item.group) best = Math.max(best, scoreField(item.group, query) - 20);
    if (item.keywords) {
      for (const kw of item.keywords) {
        best = Math.max(best, scoreField(kw, query) - 5);
      }
    }
    if (best > 0) scored.push({ item, score: best });
  }

  scored.sort((a, b) => b.score - a.score || a.item.title.localeCompare(b.item.title, 'zh-CN'));
  const results = scored.slice(0, 30).map(entry => entry.item);

  if (fallbackSearch) {
    const trimmed = rawQuery.trim();
    results.push({
      id: `search:${trimmed}`,
      group: '搜索',
      title: `搜索 “${trimmed}”`,
      subtitle: '跳转到发现页执行音乐搜索',
      run: () => fallbackSearch(trimmed),
    });
  }
  return results;
}
