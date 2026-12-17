import { createDemoTransport, isDemoMode } from '../demo/context.ts';
import { request, type CefTransport } from './transport.ts';
import { parsePlayerState, type RequestOptions, type NativeCommands } from './types.ts';
import { subscribe, watchChanges, observeChanges, type ChangeDomain, type PlayerEvent } from './events.ts';
import type { NativeError } from './types.ts';
import { createLibraryClient } from './library.ts';
import { createWindowClient } from './window.ts';
import { createLyricsMatchClient } from './lyricsMatch.ts';
import { createDesktopLyricsClient } from './desktopLyrics.ts';
import { createUpdatesClient } from './updates.ts';
import { createShortcutsClient } from './shortcuts.ts';
import { createWallpaperClient } from './wallpaper.ts';
import { createFullscreenAppOverlayClient } from './fullscreenAppOverlay.ts';
import { createDynamicWallpaperClient } from './dynamicWallpaper.ts';
import { createExtensionsClient } from './extensions.ts';
import { createCapabilityNegotiator } from './capabilities.ts';

export function createNativeClient(host: CefTransport) {
  if (isDemoMode(host)) host = createDemoTransport();
  const capabilities = createCapabilityNegotiator(host);
  async function command<K extends keyof NativeCommands>(name: K, params: NativeCommands[K]['params'], options?: RequestOptions) {
    return parsePlayerState(await request(host, name, params, options));
  }
  return Object.freeze({
    getCapabilities: () => capabilities.get(),
    observeChanges: (domain: ChangeDomain, read: Parameters<typeof observeChanges>[2]) => observeChanges(host, domain, read),
    watchChanges: (domain: ChangeDomain, invalidate: (connected: boolean) => void) => watchChanges(host, domain, invalidate),
    extensions: createExtensionsClient(host), dynamicWallpaper:createDynamicWallpaperClient(host), fullscreenAppOverlay: createFullscreenAppOverlayClient(host), wallpaper:createWallpaperClient(host), shortcuts: createShortcutsClient(host), desktopLyrics: createDesktopLyricsClient(host), lyricsMatch: createLyricsMatchClient(host), window: createWindowClient(host), library: createLibraryClient(host), updates: createUpdatesClient(host), player: Object.freeze({
    pause: (options?: RequestOptions) => command('player.pause', {}, options),
    resume: (options?: RequestOptions) => command('player.resume', {}, options),
    seek: (positionMs: number, options?: RequestOptions) => command('player.seek', { positionMs }, options),
    setVolume: (volumePercent: number, options?: RequestOptions) => command('player.setVolume', { volumePercent }, options),
    subscribe: (listener: (event: PlayerEvent) => void, onError: (error: NativeError) => void) => subscribe(host, listener, onError),
    async getState(options?: RequestOptions) {
      const command: keyof NativeCommands = 'player.getState';
      return parsePlayerState(await request(host, command, {}, options));
    }
  }) });
}
export const native = createNativeClient(globalThis as CefTransport);
