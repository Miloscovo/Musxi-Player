import { useCallback, useEffect, useRef } from 'react';
import type { useLibrary } from '../composables/useLibrary.ts';
import { useSearchResults } from '../composables/useSearchResults.ts';
import type { Track } from '../native/library.ts';

export type LibraryShellView = 'library' | 'search' | 'settings' | 'recent' | 'extensions';

export interface OperationGate {
  next(): number;
  isCurrent(token: number): boolean;
  invalidate(): void;
}

export function createOperationGate(): OperationGate {
  let current = 0;
  return {
    next() {
      current += 1;
      return current;
    },
    isCurrent(token: number) {
      return token > 0 && token === current;
    },
    invalidate() {
      current += 1;
    },
  };
}

export interface SearchVmOptions {
  library: ReturnType<typeof useLibrary>;
  view: LibraryShellView;
  showTracks: boolean;
}

export interface SearchVm {
  rows: Track[];
  query: string;
  status: 'idle' | 'pending' | 'completed' | 'failed' | 'cancelled';
  pending: boolean;
  clear: () => void;
  submit: (query: string, source: string) => Promise<void>;
  loadMore: () => Promise<void>;
}

export function useSearchVm({ library, view, showTracks }: SearchVmOptions): SearchVm {
  const search = useSearchResults(library);
  const gateRef = useRef<OperationGate | null>(null);
  if (!gateRef.current) gateRef.current = createOperationGate();
  const gate = gateRef.current;

  const searchRef = useRef(search);
  searchRef.current = search;

  const previousActiveRef = useRef(view === 'search');
  useEffect(() => {
    const active = view === 'search';
    // Invalidate pending operation gate when leaving search view or returning from search results to discovery home.
    if ((previousActiveRef.current && !active) || (active && !showTracks && searchRef.current.rows.length === 0 && searchRef.current.pending)) {
      gate.invalidate();
      searchRef.current.clear();
    }
    previousActiveRef.current = active;
  }, [gate, view, showTracks]);

  const clear = useCallback(() => {
    gate.invalidate();
    searchRef.current.clear();
  }, [gate]);

  const submit = useCallback(async (query: string, source: string) => {
    gate.next();
    await searchRef.current.submit(query, source);
  }, [gate]);

  const loadMore = useCallback(async () => {
    gate.next();
    await searchRef.current.loadMore();
  }, [gate]);

  return {
    rows: search.rows,
    query: search.query,
    status: search.status,
    pending: search.pending,
    clear,
    submit,
    loadMore,
  };
}
