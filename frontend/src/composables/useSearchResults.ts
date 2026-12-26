import { useLayoutEffect, useRef, useState } from 'react';
import type { LibraryState, Track } from '../native/library.ts';
import type { useLibrary } from './useLibrary.ts';

export interface Search {
  query: string;
  source: string;
  page: number;
  rows: Track[];
  more: boolean;
  operation: string | null;
  before: string;
  status?: 'pending' | 'completed' | 'failed' | 'cancelled';
}

export function mergeSearchPage(previous: Track[], incoming: Track[]) {
  const rows = new Map(previous.map(track => [track.id, track]));
  for (const track of incoming) rows.set(track.id, track);
  return [...rows.values()];
}

// The host retains the previous page during a search and even after failure.
// Only consume a page once, after the command has returned its operation id.
export function settleSearch(search: Search, state: LibraryState): Search {
  const op = state.operation;
  if (!search.operation || op.id === search.before) return search;
  const matching = op.id === search.operation && (op.kind === 'search' || op.kind === 'library.search');
  if (matching && op.status === 'pending') return search;
  const settled: Search = { ...search, operation: null, more: false };
  if (!matching) {
    // Playback can own the operation slot while the search finishes in the background.
    if (state.busy) return search;
    if (op.kind !== 'audio') return { ...settled, status: 'failed' };
  } else if (op.status !== 'completed') {
    return { ...settled, status: op.status === 'cancelled' ? 'cancelled' : 'failed' };
  }
  if (state.keywords.trim() !== search.query || state.searchPage !== search.page ||
      state.search.some(row => search.source ? !row.id.startsWith(`ext:${search.source}:`) : row.id.startsWith('ext:')))
    return { ...settled, status: 'failed' };
  const rows = mergeSearchPage(search.rows, state.search);
  return { ...settled, status: 'completed', rows, more: state.searchMore && rows.length > search.rows.length };
}

export function resolveSearchRequest(next: Search, operation: string | null, before: string): Search {
  if (!operation) {
    return { ...next, operation: null, before, more: false, status: 'failed' };
  }
  return { ...next, operation, before, status: 'pending' };
}

export function useSearchResults({ state, search }: ReturnType<typeof useLibrary>) {
  const [result, setResult] = useState<Search | null>(null);
  const generation = useRef(0);
  useLayoutEffect(() => {
    if (state && result?.operation) setResult(current => current && settleSearch(current, state));
  }, [state, result?.operation]);

  async function request(next: Search) {
    const ticket = ++generation.current;
    setResult(next);
    const operation = await search(next.query, next.page, next.source);
    if (ticket === generation.current) {
      setResult(resolveSearchRequest(next, operation, state?.operation.id ?? ''));
    }
  }
  return {
    rows: result?.rows ?? [],
    query: result?.query ?? '',
    status: (result?.status ?? 'idle') as 'idle' | 'pending' | 'completed' | 'failed' | 'cancelled',
    pending: !!result && result.operation !== null,
    clear() { ++generation.current; setResult(null); },
    submit(query: string, source: string) {
      return request({ query: query.trim(), source, rows: [], before: '', page: 1, more: false, operation: '', status: 'pending' });
    },
    loadMore() {
      if (result?.more) return request({ ...result, page: result.page + 1, more: false, operation: '', status: 'pending' });
    },
  };
}
