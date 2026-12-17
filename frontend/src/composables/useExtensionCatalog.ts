import { useCallback, useEffect, useEffectEvent, useMemo, useRef, useState } from 'react';
import { native } from '../native/client.ts';
import { isMusicSource, wallpaperExtensionId, type ExtensionSnapshot, type InstalledPackage } from '../native/extensions.ts';
import type { DynamicWallpaperController } from './useDynamicWallpaper';

export type ExtensionCatalog = ReturnType<typeof useExtensionCatalog>;

export function catalogMode(view: 'library' | 'search' | 'extensions' | 'recent' | 'settings') {
  if (view === 'library' || view === 'search') return 'sources';
  return view === 'extensions' ? 'packages' : null;
}

export function newerSnapshot(current: ExtensionSnapshot | null, next: ExtensionSnapshot) {
  // Progress updates can share the same revision.
  return current && current.revision > next.revision ? current : next;
}

export function catalogDelay(snapshot: ExtensionSnapshot, packages: boolean, downloading: boolean, connected: boolean) {
  if (!packages) return connected ? undefined : 1500;
  const wallpaper = snapshot.extensions.find(entry => entry.id === wallpaperExtensionId);
  if (downloading || wallpaper?.downloadProgress || wallpaper?.state === 'starting' || wallpaper?.state === 'stopping')
    return connected ? 1500 : 500;
  return connected ? 10000 : 1500;
}

export function useExtensionCatalog(view: Parameters<typeof catalogMode>[0],
  { extensionChange, downloading }: Pick<DynamicWallpaperController, 'extensionChange' | 'downloading'>) {
  const mode = catalogMode(view);
  const [snapshot, setSnapshot] = useState(extensionChange);
  const [packages, setPackages] = useState<InstalledPackage[] | null>(null);
  const [readError, setReadError] = useState(false);
  const [selected, setSearchSource] = useState('');
  const observer = useRef<ReturnType<typeof native.observeChanges> | null>(null);
  const refresh = useCallback(() => { void observer.current?.refresh(); }, []);
  const apply = useCallback((next: ExtensionSnapshot) => {
    setSnapshot(current => newerSnapshot(current, next));
  }, []);
  const delay = useEffectEvent((value: ExtensionSnapshot, connected: boolean) =>
    catalogDelay(value, mode === 'packages', downloading, connected));

  useEffect(() => {
    if (!mode) return;
    const stop = native.observeChanges('extensions', async (signal, connected) => {
      try {
        const value = await native.extensions.list({ signal });
        if (signal.aborted) return;
        setReadError(false);
        apply(value);
        return delay(value, connected);
      } catch {
        if (!signal.aborted) setReadError(true);
        return 1500;
      }
    });
    observer.current = stop;
    return () => { observer.current = null; stop(); };
  }, [mode, apply]);

  useEffect(() => { if (extensionChange) apply(extensionChange); }, [extensionChange, apply]);
  useEffect(() => { if (downloading) refresh(); }, [downloading, refresh]);
  useEffect(() => { if (mode !== 'packages') setPackages(null); }, [mode]);

  const musicSources = useMemo(() => snapshot?.extensions.filter(isMusicSource).filter(source => source.enabled) ?? [], [snapshot]);
  const searchSource = musicSources.some(source => source.id === selected) ? selected : '';
  useEffect(() => { if (selected && !searchSource) setSearchSource(''); }, [selected, searchSource]);
  return { snapshot, apply, readError, refresh, musicSources, searchSource, setSearchSource, packages, setPackages };
}
