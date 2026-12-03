'use strict';
const {spawn}=require('node:child_process');
const path=require('node:path');
const readline=require('node:readline');
const {cacheAudio}=require('./netease.cjs');
const {readPlaylistPage}=require('./playlist-read.cjs');
const reasons=new Set(['invalid_data','timeout','network','platform_error']);
class QQAdapter {
  constructor(spawnChild=spawn){this.spawnChild=spawnChild;this.child=null;this.pending=null;this.queue=Promise.resolve();this.queuedCommands=0;}
  canStartDiscovery(){return this.queuedCommands===0;}
  start(request){
    if(this.child)return;
    const python=path.resolve(__dirname,'../runtime/python/python.exe');
    const child=this.child=this.spawnChild(python,['-u',path.join(__dirname,'qq_bridge.py')],{windowsHide:true,env:{...process.env,PYTHONUTF8:'1',MUSXI_PROFILE_DIR:request.profileDir || ''},stdio:['pipe','pipe','ignore']});
    const fail=(message,reason)=>{if(this.child===child)this.stop(message,reason);};
    child.on('error',()=>fail('QQ 运行环境未就绪，请运行 setup-cloud.ps1','internal_error'));
    child.on('exit',()=>fail('QQ 接口连接已中断，请重新扫码','internal_error'));
    child.stdin.on('error',()=>fail('QQ 请求发送失败','internal_error'));
    const lines=readline.createInterface({input:child.stdout});
    lines.on('error',()=>fail('QQ 接口连接已中断，请重新扫码','internal_error'));
    lines.on('line',line=>{
      if(this.child!==child)return;
      const pending=this.pending;
      try {
        const reply=JSON.parse(line);
        if(!pending || !reply || typeof reply.ok!=='boolean' ||
          (reply.ok ? !reply.data || typeof reply.data!=='object' || Array.isArray(reply.data)
            : typeof reply.error!=='string' || !reasons.has(reply.reason)))throw Error();
        this.pending=null;clearTimeout(pending.timer);
        if(reply.ok)pending.resolve(reply.data);
        else pending.reject(Object.assign(Error(reply.error || 'QQ 请求失败'),{lyricsReason:reply.reason}));
      } catch {fail('QQ 接口返回数据无效','invalid_data');}
    });
  }
  stop(message,reason='internal_error'){
    const child=this.child,pending=this.pending;this.child=null;this.pending=null;
    if(child)child.kill();
    if(pending){clearTimeout(pending.timer);pending.reject(Object.assign(Error(message),{lyricsReason:reason}));}
  }
  async run(request){
    if(request.op==='tracks' && request.onProgress) {
      const tracks=[];let playlist;
      for(let page=1;page<=100;page++) {
        request.signal?.throwIfAborted();
        const result=await readPlaylistPage(()=>this.command({...request,op:'tracks_page',page}),request.signal);
        request.signal?.throwIfAborted();playlist=result.playlist;tracks.push(...result.tracks);
        request.onProgress({playlist,tracks});
        if(!result.hasMore)return {playlist,tracks};
      }
      throw Error('QQ 歌单歌曲超过当前上限');
    }
    const result=await (request.op==='tracks'
      ? readPlaylistPage(()=>this.command(request),request.signal)
      : this.command(request));
    if(request.op==='audio')return cacheAudio(result.url,result.track,result.quality,request.cacheDir,request.signal,request.stream);
    return result;
  }
  command(request) {
    ++this.queuedCommands;
    const result=this.queue.then(()=>{request.signal?.throwIfAborted();return this.send(request);})
      .finally(()=>{--this.queuedCommands;});
    this.queue=result.catch(()=>{});return result;
  }
  async send(request){
    const line=JSON.stringify(request)+'\n';
    this.start(request);if(this.pending)throw Error('QQ 正在处理请求');
    const child=this.child;
    const result=await new Promise((resolve,reject)=>{
      const timer=setTimeout(()=>{if(this.child===child)this.stop('QQ 请求超时，请稍后重试','timeout');},85000);
      this.pending={resolve,reject,timer};
      child.stdin.write(line,error=>{if(error && this.child===child)this.stop('QQ 请求发送失败');});
    });
    return result;
  }
}
module.exports={QQAdapter};
