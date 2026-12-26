'use strict';
const crypto=require('node:crypto');
const fs=require('node:fs/promises');
const path=require('node:path');
const {readPlaylistPage}=require('./playlist-read.cjs');
const QUALITIES=[{id:'128',name:'标准 · 128 kbps',level:'standard'},{id:'320',name:'高品质 · 320 kbps',level:'exhigh'},{id:'flac',name:'无损 · FLAC',level:'lossless'},{id:'netease:hires',name:'Hi-Res',level:'hires'},{id:'netease:jyeffect',name:'高清臻音',level:'jyeffect'}];
const audioDownloads=new Set();
async function closeAudioDownloads() {for(const job of audioDownloads)job.controller.abort();await Promise.allSettled([...audioDownloads].map(job=>job.promise));}
async function discardAudioCache(file) {
  const job=[...audioDownloads].find(download=>download.file===file);
  if(job){job.controller.abort();await job.promise.catch(()=>{});}
  await Promise.allSettled([file,file+'.download',file+'.failed'].map(item=>fs.unlink(item)));
}
async function cacheAudio(url,track,quality,cacheDir,signal,stream=false,extension) {
  signal?.throwIfAborted();
  const parsed=new URL(url);if(!['http:','https:'].includes(parsed.protocol))throw Error('音频地址无效');
  if(!cacheDir)return {url:parsed.href,track,quality};
  const dir=path.resolve(cacheDir);await fs.mkdir(dir,{recursive:true});
  const file=path.join(dir,crypto.randomBytes(16).toString('hex')+(extension || (quality==='flac' || quality.includes(':')?'.flac':'.mp3')));
  let handle;
  const controller=new AbortController();
  let ready,early=false;
  const first=new Promise(resolve=>{ready=resolve;});
  const job={controller,file};audioDownloads.add(job);
  job.promise=(async()=>{
  try {
    const response=await fetch(parsed,{signal:AbortSignal.any([controller.signal,AbortSignal.timeout(75000),...(signal?[signal]:[])])});if(!response.ok)throw Error();
    const total=response.headers.get('content-encoding')?0:Number(response.headers.get('content-length'));
    if(total>512*1024*1024)throw Error();
    handle=await fs.open(file,'wx');let size=0;
    let prefix=stream && Number.isSafeInteger(total) && total>=128?Buffer.alloc(128):null;
    for await(const chunk of response.body){
      signal?.throwIfAborted();size+=chunk.length;if(size>512*1024*1024)throw Error();await handle.writeFile(chunk);
      // Stream only recognized sequential formats with a known size.
      if(prefix) {
        const offset=size-chunk.length;
        prefix.set(chunk.subarray(0,128-offset),offset);
        if(size>=128) {
          const sequential=prefix.subarray(0,4).toString()==='fLaC' || prefix.subarray(0,3).toString()==='ID3' || prefix[0]===255 && (prefix[1]&224)===224;
          prefix=null;
          if(sequential) {
            signal?.throwIfAborted();
            await fs.writeFile(file+'.download',String(total),{flag:'wx'});early=true;ready({path:file,track,quality});
          }
        }
      } else if(early) {
        // A released native source removes its marker; stop spending bandwidth on it.
        await fs.access(file+'.download');
      }
    }
    signal?.throwIfAborted();if(size<128 || total>0 && size!==total)throw Error();await handle.close();handle=null;
    if(early)await fs.unlink(file+'.download');
    return {path:file,track,quality};
  }catch{
    if(handle)await handle.close();
    if(early) {
      try{await fs.access(file);await fs.writeFile(file+'.failed','download failed');}catch{}
    }
    else await fs.unlink(file).catch(()=>{});
    throw Error('音频缓存失败，请检查网络或尝试其他歌曲');
  }finally{audioDownloads.delete(job);}
  })();
  const completed=job.promise.then(value=>value,error=>{if(early)return;throw error;});
  return Promise.race([first,completed]);
}
class NeteaseAdapter {
  constructor(call){this.call=call;this.cookie='';this.profile=null;this.key='';this.tracks=new Map();this.lists=new Map();this.recommendedLists=new Map();this.lyricNewTimeoutMs=5500;}
  session(){return {platform:'netease',cookie:this.cookie,profile:this.profile};}
  async api(name,params={}){
    let result;try{result=await this.call(name,{...params,cookie:this.cookie});}catch(error){
      const {lyricsError,errorReason}=require('./lyrics-result.cjs');
      throw lyricsError(errorReason(error)==='timeout'?'timeout':'network','无法连接网易云服务，请稍后重试');
    }
    let body=result.body;if(body?.body)body=body.body;
    if(!body || body.code && ![200,800,801,802,803].includes(Number(body.code)))throw require('./lyrics-result.cjs').lyricsError('platform_error','网易云接口拒绝请求，请在官方客户端确认账号状态');
    return body;
  }
  auth(){if(!this.profile)throw Error('请先扫码登录网易云音乐');}
  song(row){const song={id:`netease:${row.id}`,serviceId:String(row.id),platform:'netease',name:row.name || '未命名歌曲',artist:(row.ar || row.artists || []).map(a=>a.name).join('、'),album:(row.al || row.album)?.name || '',cover:(row.al || row.album)?.picUrl || '',duration:Number(row.dt || row.duration || 0),count:0,editable:false};this.tracks.set(song.id,song);return song;}
  async sync(){
    this.auth();
    const lists=new Map();
    let offset=0;
    for(;;){
      const page=await this.api('user_playlist',{uid:this.profile.id,limit:100,offset});
      if(!Array.isArray(page.playlist) || typeof page.more!=='boolean')throw Error('网易云歌单数据无效');
      const previousSize=lists.size;
      for(const p of page.playlist){
        const row={id:`netease:${p.id}`,serviceId:String(p.id),platform:'netease',name:p.name,artist:'',cover:p.coverImgUrl || '',duration:0,count:p.trackCount || 0,editable:String(p.creator?.userId)===this.profile.id,favorite:!!p.specialType};
        lists.set(row.id,row);
      }
      // The service can deliver fewer rows than the requested limit.
      offset+=page.playlist.length;
      if(offset>10000 || (page.more && offset===10000))throw Error('网易云歌单过多，请缩小范围');
      if(!page.more)break;
      if(lists.size===previousSize)throw Error('网易云歌单分页数据不完整，请稍后同步');
    }
    this.lists=lists;
    return [...lists.values()];
  }
  async playlist(id,onProgress,signal){
    const p=this.recommendedLists.get(id) || this.lists.get(id);if(!p)throw Error('请先同步网易云歌单');
    const read=(name,params)=>readPlaylistPage(()=>this.api(name,params),signal);
    const detail=await read('playlist_detail',{id:p.serviceId});const ids=detail.playlist?.trackIds;
    if(!Array.isArray(ids))throw Error('网易云歌单数据无效');if(ids.length>10000)throw Error('歌单超过当前歌曲上限');
    const rows=[];
    for(let i=0;i<ids.length;i+=300){
      signal?.throwIfAborted();
      const batches=[];
      for(let start=i;start<Math.min(i+300,ids.length);start+=100) {
        const batch=ids.slice(start,start+100);
        batches.push(read('song_detail',{ids:batch.map(row=>row.id).join(',')}).then(b=>{
          if(!Array.isArray(b.songs))throw Error('歌曲数据无效');
          const songs=new Map(b.songs.map(row=>[String(row.id),row]));
          return batch.flatMap(row=>songs.has(String(row.id))?[this.song(songs.get(String(row.id)))]:[]);
        }));
      }
      const settled=await Promise.allSettled(batches);
      signal?.throwIfAborted();
      for(const batch of settled)if(batch.status==='fulfilled')rows.push(...batch.value);
      if(rows.length)onProgress?.({playlist:p,tracks:rows});
      const failed=settled.find(batch=>batch.status==='rejected');
      if(failed)throw failed.reason;
    }
    return {playlist:p,tracks:rows};
  }
  async audioInfo(track,quality){
    const level=QUALITIES.find(q=>q.id===quality);if(!level)throw Error('无效音质');
    const b=await this.api('song_url_v1',{id:track.serviceId,level:level.level});const d=b.data?.[0];
    if(!d?.url || d.freeTrialInfo)throw Error('此账号暂无该歌曲完整播放权限');
    const type=String(d.type || '').toLowerCase();
    if(type && !['flac','mp3','m4a','aac'].includes(type))throw Error('此音频格式暂不支持');
    // FLAC alone confirms lossless, never a particular advanced tier.
    const advanced=QUALITIES.find(q=>q.id.includes(':') && q.level===d.level);
    const actual=advanced && type==='flac'?advanced.id:type==='flac'?'flac':Number(d.br)>=320000?'320':'128';
    return {url:d.url,quality:actual};
  }
  lookupTrack(r){
    this.auth();
    if(!this.tracks.has(r.id) && r.track?.id===r.id && /^netease:[0-9]+$/.test(r.id)) {
      const {id,name,artist,album,cover,duration}=r.track;
      this.tracks.set(id,{id,name,artist,album,cover,duration,serviceId:id.slice(8),platform:'netease'});
    }
    return this.tracks.get(r.id);
  }
  async run(r){switch(r.op){
    case 'lyrics':{
      if(!/^netease:[0-9]+$/.test(r.id))throw Error('歌曲标识无效');
      this.cookie=r.session?.cookie || '';
      const {foundLyrics,lyricsError}=require('./lyrics-result.cjs');
      const until=Date.now()+13500;
      const timedApi=async(name,params,limit=13500)=>{
        const remaining=Math.min(limit,until-Date.now());
        if(remaining<=0)throw lyricsError('timeout','歌词请求超时');
        let timer;
        try {return await Promise.race([this.api(name,{...params,timeout:remaining}),new Promise((_,reject)=>{
          timer=setTimeout(()=>reject(lyricsError('timeout','歌词请求超时')),remaining);
        })]);}finally{clearTimeout(timer);}
      };
      const pickText=(field)=>{
        if(field===undefined || field===null)return null;
        if(typeof field!=='object' || Array.isArray(field))return {};
        const val=field.lyric ?? null;
        return typeof val==='string' || val===null?val:{};
      };
      if(r.includeWords===true) {
        try {
          const b=await timedApi('lyric_new',{id:r.id.slice(8)},this.lyricNewTimeoutMs);
          if(b.nolyric===true || b.uncollected===true)return {outcome:'none'};
          const yrcText=b.yrc && typeof b.yrc==='object' && !Array.isArray(b.yrc)?b.yrc.lyric:null;
          if(typeof yrcText==='string' && yrcText.trim() && Buffer.byteLength(yrcText,'utf8')<=512*1024 && !yrcText.includes('\0')) {
            const ytlrc=pickText(b.ytlrc);
            const result={outcome:'found',format:'yrc',text:yrcText,translationState:'unknown',timingRevision:1};
            if(ytlrc===null || (typeof ytlrc==='string' && !ytlrc.trim()))result.translationState='none';
            else if(typeof ytlrc==='string' && Buffer.byteLength(ytlrc,'utf8')<=1024*1024 && !ytlrc.includes('\0') && !/^[0-9a-fA-F]+$/.test(ytlrc.trim())) {
              result.translationState='available';result.translation=ytlrc;
            }
            if(typeof b.lrc?.lyric==='string' && b.lrc.lyric.trim() && Buffer.byteLength(b.lrc.lyric,'utf8')<=1024*1024 && !b.lrc.lyric.includes('\0')) {
              result.fallbackText=b.lrc.lyric;
            }
            const tlyric=pickText(b.tlyric);
            if(result.fallbackText) {
              if(tlyric===null || (typeof tlyric==='string' && !tlyric.trim()))result.fallbackTranslationState='none';
              else if(typeof tlyric==='string' && Buffer.byteLength(tlyric,'utf8')<=1024*1024 && !tlyric.includes('\0') && !/^[0-9a-fA-F]+$/.test(tlyric.trim())) {
                result.fallbackTranslationState='available';result.fallbackTranslation=tlyric;
              }
            } else {
              // Keep lyric_new's tlyric separate from legacy fallbackText so mismatched versions never mix.
              if(typeof tlyric==='string' && tlyric.trim() && Buffer.byteLength(tlyric,'utf8')<=1024*1024 && !tlyric.includes('\0') && !/^[0-9a-fA-F]+$/.test(tlyric.trim())) {
                result.yrcFallbackTranslation=tlyric;
              }
              try {
                const legacy=await timedApi('lyric',{id:r.id.slice(8)},3000);
                if(typeof legacy.lrc?.lyric==='string' && legacy.lrc.lyric.trim() && Buffer.byteLength(legacy.lrc.lyric,'utf8')<=1024*1024 && !legacy.lrc.lyric.includes('\0')) {
                  result.fallbackText=legacy.lrc.lyric;
                  const lt=pickText(legacy.tlyric);
                  if(lt===null || (typeof lt==='string' && !lt.trim()))result.fallbackTranslationState='none';
                  else if(typeof lt==='string' && Buffer.byteLength(lt,'utf8')<=1024*1024 && !lt.includes('\0') && !/^[0-9a-fA-F]+$/.test(lt.trim())) {
                    result.fallbackTranslationState='available';result.fallbackTranslation=lt;
                  }
                }
              } catch {
                // Keep valid YRC even if legacy fallback补取 fails.
              }
            }
            return result;
          }
          if(b.lrc?.lyric) {
            return {...foundLyrics(b.lrc.lyric,pickText(b.tlyric)),timingRevision:1};
          }
        } catch {
          // Fall back cleanly to legacy lyric endpoint below.
        }
      }
      const b=await timedApi('lyric',{id:r.id.slice(8)});
      if(b.nolyric===true || b.uncollected===true)return {outcome:'none'};
      // Missing tlyric in an otherwise valid NetEase lyric response is verified absence.
      // Present malformed fields must remain unknown instead.
      const translated=pickText(b.tlyric);
      try {return foundLyrics(b.lrc?.lyric,translated);}
      catch {throw lyricsError('invalid_data','歌词内容无效');}
    }
    case 'init':for(const row of r.tracks || [])if(row.id?.startsWith('netease:'))this.tracks.set(row.id,{...row,serviceId:row.id.slice(8),platform:'netease'});if(r.session?.cookie){this.cookie=r.session.cookie;try{const b=await this.api('login_status',{timeout:r.timeout});const p=b.data?.profile;if(p?.userId)this.profile={id:String(p.userId),name:p.nickname};}catch{this.profile=null;}}return {connected:!!this.profile,profile:this.profile,session:this.session()};
    case 'adopt_session': {
      const s=r.session;
      if(typeof s?.cookie!=='string' || !s.cookie || !s.profile?.id)throw Error('网易云会话参数无效');
      this.cookie=s.cookie;
      this.profile={id:String(s.profile.id),name:String(s.profile.name || '网易云用户')};
      this.key='';
      this.lists.clear();
      this.recommendedLists.clear();
      return {connected:true,profile:this.profile,session:this.session()};
    }
    case 'qr':{const key=await this.api('login_qr_key');this.key=key.data?.unikey;if(!this.key)throw Error('未收到网易云二维码');const b=await this.api('login_qr_create',{key:this.key,qrimg:true});return {image:b.data?.qrimg || '',status:'waiting'};}
    case 'poll':{if(!this.key)throw Error('请重新生成二维码');const b=await this.api('login_qr_check',{key:this.key});if(![800,801,802,803].includes(b.code))throw Error('扫码状态无效，请刷新二维码');if(b.code===800)return {status:'expired'};if(b.code===803){if(typeof b.cookie!=='string' || !b.cookie)throw Error('未收到登录凭证，请重新扫码');this.cookie=b.cookie;const status=await this.api('login_status');const p=status.data?.profile;if(!p?.userId)throw Error('网易云账号验证失败');this.profile={id:String(p.userId),name:p.nickname};this.key='';return {status:'connected',profile:this.profile,session:this.session()};}return {status:b.code===802?'confirm':'waiting'};}
    case 'sync':return {playlists:await this.sync(),session:this.session()};
    case 'tracks':if(!this.recommendedLists.has(r.id))this.auth();return this.playlist(r.id,r.onProgress,r.signal);
    case 'discovery_songs': {
      this.auth();const b=await this.api('recommend_songs');
      if(!Array.isArray(b.data?.dailySongs))throw Error('网易云推荐歌曲数据无效');
      return {rows:b.data.dailySongs.filter(row=>Number.isSafeInteger(row?.id) && row.id>0).map(row=>this.song(row))};
    }
    case 'discovery_playlists': {
      const b=await this.api('personalized',{limit:20});
      if(!Array.isArray(b.result))throw Error('网易云推荐歌单数据无效');
      const rows=b.result.filter(p=>Number.isSafeInteger(p?.id) && p.id>0).map(p=>({id:'netease:recommend:'+p.id,serviceId:String(p.id),platform:'netease',name:p.name,
        cover:p.picUrl || '',count:p.trackCount || 0,editable:false}));
      for(const row of rows)this.recommendedLists.set(row.id,row);
      return {rows};
    }
    case 'search':{const b=await this.api('cloudsearch',{keywords:r.keywords,type:1,limit:30,offset:(r.page-1)*30});const tracks=(b.result?.songs || []).map(row=>this.song(row));const total=b.result?.songCount || 0;return {tracks,total,hasMore:r.page*30<total};}
    case 'qualities':{this.auth();const t=this.tracks.get(r.id);if(!t)throw Error('歌曲已失效');const results=await Promise.all(QUALITIES.map(async q=>{try{const info=await this.audioInfo(t,q.id);return info.quality===q.id?{id:q.id,name:q.name}:null;}catch{return null;}}));return {id:r.id,options:results.filter(Boolean)};}
    case 'audio':{
      const t=this.lookupTrack(r);if(!t)throw Error('歌曲已失效');const info=await this.audioInfo(t,r.quality || '128');if(r.quality && info.quality!==r.quality)throw Error('所选音质暂无权限，已保留当前播放');return cacheAudio(info.url,t,info.quality,r.cacheDir,r.signal,r.stream);}
    case 'song_menu':{const song=this.lookupTrack(r);const lists=await this.sync();const b=await this.api('likelist',{uid:this.profile.id});return {id:r.id,liked:(b.ids || []).map(String).includes(song?.serviceId),canFavorite:true,playlists:lists.filter(p=>p.editable)};}
    case 'song_update':{this.auth();const t=this.tracks.get(r.id);if(!t)throw Error('歌曲已失效');const lists=await this.sync();let p;if(r.kind==='favorite'){await this.api('like',{id:t.serviceId,like:String(r.enabled)});p=lists.find(p=>p.favorite && p.editable);const liked=await this.api('likelist',{uid:this.profile.id});if((liked.ids || []).map(String).includes(t.serviceId)!==r.enabled)throw Error('操作已提交，暂未确认收藏结果，请稍后同步');}else {p=this.lists.get(r.playlistId);if(!p?.editable)throw Error('目标歌单不可编辑');await this.api('playlist_tracks',{op:'add',pid:p.serviceId,tracks:t.serviceId});}if(!p)throw Error('未找到对应歌单，请重新同步');const result=await this.playlist(p.id);if(r.kind==='add' && !result.tracks.some(row=>row.id===t.id))throw Error('操作已提交，暂未确认添加结果');return {...result,playlists:await this.sync(),message:r.kind==='favorite'?(r.enabled?'已收藏':'已取消收藏'):'已添加到歌单'};}
    case 'logout':this.cookie='';this.profile=null;this.key='';this.lists.clear();return {connected:false};
    case 'avatar':{this.auth();const b=await this.api('login_status');return {url:b.data?.profile?.avatarUrl || ''};}
    case 'membership':{
      this.auth();const b=await this.api('vip_info',{uid:this.profile.id});
      const options=[['redplus','超级黑胶 VIP'],['associator','黑胶 VIP'],['musicPackage','音乐包']];
      for(const [key,name] of options){const expiresAt=b.data?.[key]?.expireTime;if(Number.isFinite(expiresAt) && expiresAt>Date.now() && expiresAt<=253402300799999)return {name,expiresAt};}
      return {name:options.every(([key])=>Number.isFinite(b.data?.[key]?.expireTime) && b.data[key].expireTime<=253402300799999)?'非会员':'会员状态暂不可用'};
    }
    default:throw Error('不支持的网易云操作');
  }}
}
function liveNetease(){
  const root=path.join(__dirname,'vendor/NeteaseCloudMusicApi-2aab9957dfd5231e5b192aecdb177f93ace4c92e');
  const allowed=new Set(['login_qr_key','login_qr_create','login_qr_check','login_status','user_playlist','playlist_detail','song_detail','cloudsearch','song_url_v1','like','likelist','playlist_tracks','vip_info','lyric','lyric_new','recommend_songs','personalized']);
  let ready;
  async function initialize(){
    const anonymous=path.join(require('node:os').tmpdir(),'anonymous_token');
    try{await fs.writeFile(anonymous,'',{flag:'wx'});}catch(error){if(error.code!=='EEXIST')throw error;}
    const {generateDeviceId}=require(path.join(root,'util/index.js'));
    global.deviceId ||= generateDeviceId();
    const key=path.join(require('node:os').tmpdir(),'xeapi_public_key');
    try{await fs.access(key);}catch{
      const publicKey=await require(path.join(root,'util/xeapiKey.js')).getXeapiPublicKey({},global.deviceId);
      await fs.writeFile(key,JSON.stringify(publicKey));
    }
  }
  return new NeteaseAdapter(async(name,params)=>{
    if(!allowed.has(name))throw Error('不支持的网易云接口');
    if(name==='song_url_v1'){ready ||= initialize().catch(error=>{ready=undefined;throw error;});await ready;}
    else {const anonymous=path.join(require('node:os').tmpdir(),'anonymous_token');try{await fs.writeFile(anonymous,'',{flag:'wx'});}catch(error){if(error.code!=='EEXIST')throw error;}}
    const {cookieToJson}=require(path.join(root,'util/index.js'));
    const request=require(path.join(root,'util/request.js'));
    if(name==='lyric_new')return request('/api/song/lyric/v1',
      {id:params.id,cp:false,tv:0,lv:0,rv:0,kv:0,yv:0,ytv:0,yrv:0},
      require(path.join(root,'util/option.js'))({...params,cookie:cookieToJson(params.cookie || '')},'eapi'));
    if(name==='vip_info')return request('/api/music-vip-membership/front/vip/info',{userId:params.uid || ''},
      require(path.join(root,'util/option.js'))({...params,cookie:cookieToJson(params.cookie || '')},'weapi'));
    if(name==='recommend_songs' || name==='personalized') {
      const daily=name==='recommend_songs';
      return request(daily?'/api/v3/discovery/recommend/songs':'/api/personalized/playlist',
        daily?{}:{limit:params.limit,total:true,n:1000},
        require(path.join(root,'util/option.js'))({...params,cookie:cookieToJson(params.cookie || '')},'weapi'));
    }
    return require(path.join(root,'module',name+'.js'))({...params,unblock:'false',cookie:cookieToJson(params.cookie || '')},request);
  });
}
module.exports={NeteaseAdapter,liveNetease,cacheAudio,closeAudioDownloads,discardAudioCache};
