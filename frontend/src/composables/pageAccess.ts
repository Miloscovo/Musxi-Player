import type { ExtensionPackage, ExtensionPage, InstalledPackage, PageFeature } from '../native/extensions.ts';
import type { PlayerState } from '../native/types.ts';

export interface PageGrant {
  item: ExtensionPackage;
  identity: string;
  features: PageFeature[];
}

export function permits(grant: PageGrant | undefined, row: InstalledPackage, feature: PageFeature) {
  const access = row.page?.access;
  return !!grant && grant.item.id === row.package.id && grant.item.version === row.package.version &&
    grant.identity === access?.identity && grant.features.includes(feature) && access.features.includes(feature)
    && row.package.permissions.includes(feature) && row.package.permissions.includes('ui.page');
}

export function grantPage(item: ExtensionPackage, page: ExtensionPage, features: PageFeature[]): PageGrant | undefined {
  const access = page.access;
  if (!access || !item.permissions.includes('ui.page')) return;
  const allowed = access.features.filter(feature => item.permissions.includes(feature) && features.includes(feature));
  if (allowed.length) return { item, identity: access.identity, features: allowed };
}

export interface PlaybackSample {
  session: number;
  state: 'idle' | 'playing' | 'paused' | 'ended';
  seconds: number;
  reached30: boolean;
}

// One pending sample per open page. A slow consumer never accumulates a queue.
export function playbackFeed(deliver: (sample: PlaybackSample) => void | Promise<void>, failed: () => void) {
  let timer: ReturnType<typeof setTimeout> | undefined;
  let stopped = false, track = '', session = 0;
  let latest: PlaybackSample | undefined;
  let last: PlaybackSample | undefined;
  function stop() {
    stopped = true;
    clearTimeout(timer);
    latest = undefined;
  }
  let sending = false;
  async function flush() {
    timer = undefined;
    const sample = latest;
    if (stopped || !sample || (last && last.session === sample.session && last.state === sample.state &&
      last.seconds === sample.seconds && last.reached30 === sample.reached30)) return;
    last = sample;
    sending = true;
    try { await deliver(sample); }
    catch { if (!stopped) { stop(); failed(); } }
    finally {
      sending = false;
      if (!stopped && latest !== sample) timer = setTimeout(flush, 1000);
    }
  }
  function update(player: PlayerState | null) {
    if (stopped) return;
    const id = player?.opened ? player.trackId : '';
    const seconds = id && player ? Math.floor(player.positionMs / 1000) : 0;
    if (id !== track) { track = id; session++; }
    const state = !id ? 'idle' : player?.phase === 'ended' ? 'ended' : player?.playing ? 'playing' : 'paused';
    latest = { session, state, seconds, reached30: seconds >= 30 || (latest?.session === session && latest.reached30) };
    if (timer === undefined && !sending) timer = setTimeout(flush, last ? 1000 : 0);
  }
  return { update, stop };
}
