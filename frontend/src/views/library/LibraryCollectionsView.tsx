import type { ReactNode } from 'react';
import CoverImage from '../../components/CoverImage';
import { Button } from '../../components/ui/button';
import { Dialog, DialogContent, DialogDescription, DialogTitle, DialogTrigger } from '../../components/ui/dialog';
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from '../../components/ui/tooltip';
import { musicPlatformName, type LibraryState, type Track } from '../../native/library';
import LibraryPlaylistGrid from '../LibraryPlaylistGrid';

export type LibrarySection = 'created' | 'saved' | 'local';

const librarySections: { id: LibrarySection; label: string; icon: string }[] = [
  { id: 'created', label: '自建歌单', icon: 'M12 8v8M8 12h8M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0Z' },
  { id: 'saved', label: '收藏歌单', icon: 'm12 3 2.8 5.7 6.3.9-4.6 4.5 1.1 6.3-5.6-3-5.6 3 1.1-6.3L3 9.6l6.3-.9L12 3Z' },
  { id: 'local', label: '本地音乐', icon: 'M3 7V5a2 2 0 0 1 2-2h5l2 3h7a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7Z' },
];

const trashIcon = 'M3 6h18M9 6V3h6v3M5 6l1 15h12l1-15M10 10v7m4-7v7';

export interface LibraryCollectionsViewProps {
  librarySection: LibrarySection;
  onSelectSection: (section: LibrarySection) => void;
  isLocal: boolean;
  state: LibraryState | null;
  busy: boolean;
  signedOut: boolean;
  playlistsLoading: boolean;
  skeletonCount: number;
  visiblePlaylists: Track[];
  musicSources: { id: string; name: string }[];
  removeFoldersOpen: boolean;
  onRemoveFoldersOpenChange: (open: boolean) => void;
  onOpenPlaylist: (id: string) => void;
  onPlayPlaylist?: (id: string) => void;
  onImportLocal: () => void;
  onRemoveLocalFolder: (id: string) => void;
  onLoadSourceCollections: (sourceId: string) => void;
  onOpenSignIn: () => void;
  renderPageBody: (children: ReactNode) => ReactNode;
}

export default function LibraryCollectionsView({
  librarySection,
  onSelectSection,
  isLocal,
  state,
  busy,
  signedOut,
  playlistsLoading,
  skeletonCount,
  visiblePlaylists,
  musicSources,
  removeFoldersOpen,
  onRemoveFoldersOpenChange,
  onOpenPlaylist,
  onPlayPlaylist,
  onImportLocal,
  onRemoveLocalFolder,
  onLoadSourceCollections,
  onOpenSignIn,
  renderPageBody,
}: LibraryCollectionsViewProps) {
  return <>
    <nav className="library-sections" aria-label="音乐库分类">
      {librarySections.map(section => (
        <Button
          key={section.id}
          variant="unstyled"
          className="library-section"
          aria-pressed={librarySection === section.id}
          onClick={() => onSelectSection(section.id)}
        >
          <svg className="icon" viewBox="0 0 24 24" aria-hidden="true"><path d={section.icon}/></svg>
          {section.label}
        </Button>
      ))}
    </nav>
    {renderPageBody(<>
      {isLocal ? (
        <div className="playlist-grid local-import-grid">
          <Button variant="unstyled" className="playlist local-all" disabled={busy} onClick={() => onOpenPlaylist('musxi:local')}>
            <CoverImage url=""/>
            <div className="playlist-info">
              <strong>本地歌曲整合</strong>
              {state?.playlistId === 'musxi:local' && <span>{state.trackCount} 首</span>}
            </div>
          </Button>
          {state?.localPlaylists?.map(list => (
            <Button key={list.id} variant="unstyled" className="playlist" disabled={busy} onClick={() => onOpenPlaylist(list.id)}>
              <CoverImage url={list.cover}/>
              <div className="playlist-info">
                <strong title={list.name}>{list.name}</strong>
                <span>{list.count} 首{list.platform && ` · ${musicPlatformName(list.platform, list.platformLabel)}`}</span>
              </div>
            </Button>
          ))}
          <TooltipProvider delayDuration={300}>
            <Tooltip>
              <TooltipTrigger asChild>
                <Button variant="unstyled" className="playlist local-import" disabled={busy} onClick={onImportLocal}>
                  <span className="cover placeholder" aria-hidden="true">
                    <svg className="icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8">
                      <path d="M3 7V5a2 2 0 0 1 2-2h5l2 3h7a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7Z"/>
                      <path d="M12 10v6m-3-3h6"/>
                    </svg>
                  </span>
                  <div className="playlist-info"><strong>{state?.busy ? '正在导入…' : '导入音乐文件夹'}</strong></div>
                </Button>
              </TooltipTrigger>
              <TooltipContent side="bottom">
                <strong>支持的音乐格式</strong>
                <div>MP3、WAV、FLAC、AAC、M4A / MP4、OGG / OGA、Opus、WMA、DSF（含 DSD512）</div>
                <small>包含子文件夹，重复文件不会重复导入；具体编码须受当前解码器支持。</small>
              </TooltipContent>
            </Tooltip>
          </TooltipProvider>
          <Dialog open={removeFoldersOpen} onOpenChange={onRemoveFoldersOpenChange}>
            <DialogTrigger asChild>
              <Button variant="unstyled" className="playlist local-import local-remove" disabled={busy}>
                <span className="cover placeholder" aria-hidden="true">
                  <svg className="icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8"><path d={trashIcon}/></svg>
                </span>
                <div className="playlist-info"><strong>移除音乐文件夹</strong></div>
              </Button>
            </DialogTrigger>
            <DialogContent className="local-folder-dialog">
              <DialogTitle>移除音乐文件夹</DialogTitle>
              <DialogDescription>点击文件夹名称，从音乐库移除。电脑上的音乐文件会保留。</DialogDescription>
              <div className="local-folder-options">
                {state?.localPlaylists?.length ? state.localPlaylists.map(list => (
                  <Button key={list.id} variant="secondary" className="tw:h-auto tw:min-h-11 tw:justify-start tw:px-3 tw:py-2.5" disabled={busy} onClick={() => onRemoveLocalFolder(list.id)}>
                    <span>{list.name}</span>
                  </Button>
                )) : <p>暂无已导入的音乐文件夹。</p>}
              </div>
              <Button variant="secondary" onClick={() => onRemoveFoldersOpenChange(false)}>关闭</Button>
            </DialogContent>
          </Dialog>
        </div>
      ) : <>
        {musicSources.map(source => (
          <Button key={source.id} variant="secondary" disabled={busy} onClick={() => onLoadSourceCollections(source.id)}>
            加载 {source.name} 的歌单
          </Button>
        ))}
        <LibraryPlaylistGrid
          state={state}
          visiblePlaylists={visiblePlaylists}
          created={librarySection === 'created'}
          busy={busy}
          signedOut={signedOut && !visiblePlaylists.some(list => list.id.startsWith('ext:'))}
          playlistsLoading={playlistsLoading}
          skeletonCount={skeletonCount}
          open={onOpenPlaylist}
          onPlayPlaylist={onPlayPlaylist}
          signIn={onOpenSignIn}
        />
      </>}
    </>)}
  </>;
}
