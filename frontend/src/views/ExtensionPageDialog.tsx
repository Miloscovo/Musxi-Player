import { useEffect, useRef, useState } from 'react';
import { Button } from '../components/ui/button';
import { Dialog, DialogContent, DialogDescription, DialogTitle } from '../components/ui/dialog';
import { Input } from '../components/ui/input';
import type { ExtensionPackage, ExtensionPage } from '../native/extensions';
import type { PlayerState } from '../native/types';
import { usePlayerPosition, type PlayerMetaSnapshot } from '../stores/playerStore';
import { playbackFeed, type PlaybackSample } from '../composables/pageAccess';

function PlaybackStatus({ playback }: { playback: PlayerMetaSnapshot | PlayerState | null }) {
  const hasPosition = playback !== null && 'positionMs' in playback;
  const storePositionMs = usePlayerPosition(playback !== null && !hasPosition);
  const [sample, setSample] = useState<PlaybackSample>();
  const [failed, setFailed] = useState(false);
  const feed = useRef<ReturnType<typeof playbackFeed> | null>(null);
  useEffect(() => {
    const subscription = playbackFeed(setSample, () => setFailed(true));
    feed.current = subscription;
    return () => { subscription.stop(); feed.current = null; };
  }, []);
  useEffect(() => {
    feed.current?.update(
      playback ? (hasPosition ? playback : { ...playback, positionMs: storePositionMs }) : null,
    );
  }, [playback, hasPosition, storePositionMs]);
  if (failed) return <p>此页的播放状态已停用</p>;
  if (!sample) return null;
  const labels = { idle: '尚未播放', playing: '播放中', paused: '已暂停', ended: '播放结束' };
  return <p className="extension-playback">{labels[sample.state]}
    {sample.state !== 'idle' && <span> · {sample.seconds} 秒{sample.reached30 && ' · 已到达 30 秒'}</span>}
  </p>;
}

export default function ExtensionPageDialog({ item, page, query: initial, playback, close }: {
  item: ExtensionPackage; page: ExtensionPage; query: string; playback?: PlayerMetaSnapshot | PlayerState | null; close: () => void;
}) {
  const [query, setQuery] = useState(initial);
  const filter = page.filter ? query.trim().toLocaleLowerCase() : '';
  const rows = page.rows.filter(row => !filter || [row.title, row.detail].some(text => text.toLocaleLowerCase().includes(filter)));
  return <Dialog open onOpenChange={next => { if (!next) close(); }}>
    <DialogContent className="local-extension-dialog extension-page">
      <DialogTitle>{item.name}</DialogTitle>
      <DialogDescription>{item.id} · {item.version} · {item.source === 'verified' ? '已验证发布者' : '未验证来源'}</DialogDescription>
      {playback !== undefined && <PlaybackStatus playback={playback}/>}
      {page.filter && <Input type="search" aria-label="筛选此页" placeholder="筛选此页" maxLength={80}
        value={query} onChange={event => setQuery(event.currentTarget.value)}/>}
      {rows.length ? <ul>{rows.map((row, index) =>
        <li key={index}><strong>{row.title}</strong><span>{row.detail}</span></li>)}</ul>
        : <p role="status">没有匹配的条目</p>}
      <div className="close-dialog-actions"><Button variant="secondary" onClick={close}>关闭</Button></div>
    </DialogContent>
  </Dialog>;
}
