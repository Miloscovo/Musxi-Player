import { useEffect, useRef, useState } from 'react';
import { Button } from './ui/button';
import { Dialog, DialogContent, DialogTitle, DialogDescription } from './ui/dialog';
import { platformNames, safeImage, type BuiltinMusicPlatform as MusicPlatform } from '../native/library';
import type { useLibrary } from '../composables/useLibrary';
import { formatUserError } from '../lib/formatUserError';
import neteaseIcon from '../assets/platforms/netease.jpg';
import qqIcon from '../assets/platforms/qq.jpg';
import kugouIcon from '../assets/platforms/kugou.jpg';
const platforms: MusicPlatform[] = ['kugou', 'netease', 'qq'];
const platformIcons = { netease: neteaseIcon, qq: qqIcon, kugou: kugouIcon };
export function PlatformIcon({ platform }: {platform:MusicPlatform}) {
  return <img className="account-platform-icon" src={platformIcons[platform]} alt="" aria-hidden="true" width="40" height="40"/>;
}
export function AccountDialog({open,onOpenChange,library:lib,initialPlatform=null}:{open:boolean;onOpenChange:(open:boolean)=>void;library:ReturnType<typeof useLibrary>;initialPlatform?:MusicPlatform|null}) {
  const [platform,setPlatform]=useState<MusicPlatform | null>(initialPlatform);
  const previousFocus = useRef<HTMLElement | null>(null);
  const [pairingView,setPairingView]=useState(false);
  const [confirmLogout,setConfirmLogout]=useState(false);
  const [nowMs,setNowMs]=useState(()=>Date.now());
  const busy=lib.pending || !!lib.state?.busy;
  const pairing=lib.state?.pairing;
  const importing=pairing?.status==='importing';
  useEffect(()=>{
    if(!open || !pairingView || pairing?.status!=='waiting')return;
    setNowMs(Date.now());
    const timer=setInterval(()=>setNowMs(Date.now()),1000);
    return ()=>clearInterval(timer);
  },[open,pairingView,pairing?.status]);
  const account=platform ? lib.state?.accounts?.find(a=>a.platform===platform) : undefined;
  const connected=account?.connected ?? (platform==='kugou' && !!lib.state?.connected);
  const avatar=connected ? safeImage(account?.avatar || (platform==='kugou' ? lib.state?.avatar || '' : '')) : '';
  const membership=account?.membership;
  const remainingSec=pairing?.expiresAt ? Math.max(0,Math.ceil((pairing.expiresAt-nowMs)/1000)) : 0;
  function close(){
    if(pairingView && !importing && pairing?.status!=='completed')void lib.pairStop();
    setPlatform(null);setPairingView(false);setConfirmLogout(false);onOpenChange(false);
  }
  function startLanPairing(mode:'multi'|'single',target?:MusicPlatform){
    setPairingView(true);
    setConfirmLogout(false);
    void lib.pairStart(mode,target);
  }
  function backFromPairing(){
    if(!importing)void lib.pairStop();
    setPairingView(false);
    if(platform && !connected && !lib.pending)void lib.login(platform);
  }
  const title=pairingView ? (platform ? `${platformNames[platform]} · 手机扫码` : '从手机 Musxi 登录') : (platform ? platformNames[platform] : '选择音乐平台');
  const description=pairingView
    ? '用手机 Musxi 客户端扫码并核对验证码即可登录，无需打开三家官方应用。'
    : platform
      ? connected ? '账号已登录，其他平台账号可同时保持登录。' : `使用${platform==='qq' ? '手机 QQ' : platformNames[platform]+'手机应用'}扫描二维码并确认登录。`
      : '选择平台扫码登录，已登录账号的歌单将合并显示。';
  return <Dialog open={open} onOpenChange={next=>next ? onOpenChange(true) : close()}><DialogContent className="account-dialog"
    onOpenAutoFocus={() => {
      previousFocus.current = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    }}
    onCloseAutoFocus={event => {
      const trigger = previousFocus.current;
      if (trigger && trigger !== document.body && trigger.isConnected && !trigger.closest('[inert]')) {
        event.preventDefault();
        trigger.focus({ preventScroll: true });
      }
    }}>
    <div className="account-dialog-heading"><DialogTitle>{title}</DialogTitle><Button variant="secondary" size="sm" aria-label="关闭账号窗口" onClick={close}>关闭</Button></div>
    <DialogDescription>{description}</DialogDescription>
    {pairingView ? <>
      <div className="account-qr-body">
        {pairing?.status==='waiting' && pairing.qr && <img className="qr" src={safeImage(pairing.qr)} alt="Musxi 手机扫码登录二维码"/>}
        {pairing?.code && (pairing.status==='waiting' || pairing.status==='verifying') && <div className="account-pair-code"><span>核对码</span><strong>{pairing.code}</strong>{pairing.status==='waiting' && remainingSec>0 && <small>{remainingSec} 秒后过期</small>}</div>}
        {pairing?.status==='starting' && <p>正在准备局域网配对二维码…</p>}
        {pairing?.status==='verifying' && <p>已收到手机确认，正在核对账号登录状态…</p>}
        {importing && <p>正在将验证通过的账号导入电脑…</p>}
        {(pairing?.status==='expired' || pairing?.status==='failed') && <p role="alert">{formatUserError(pairing.error, '配对未完成，请刷新后重试', 120)}</p>}
        {pairing?.status==='completed' && <p>手机端账号已验证并同步到电脑端</p>}
        {Array.isArray(pairing?.results) && pairing.results.length>0 && <ul className="account-pair-results">{pairing.results.map(item=><li key={item.platform} data-ok={item.ok ? 'true' : 'false'}><span>{platformNames[item.platform]}</span><small>{item.ok ? `${item.user || '已登录'}` : formatUserError(item.error, '未通过验证', 120)}</small></li>)}</ul>}
        {pairing?.status==='waiting' && <p className="account-pair-hint">请确保手机与电脑连接在同一局域网，并在手机 Musxi 中核对上方 4 位数字。</p>}
      </div>
      {lib.error && <p role="alert">{formatUserError(lib.error, '账号操作失败', 120)}</p>}
      <div className="account-dialog-actions">
        <Button variant="secondary" disabled={importing || lib.pending} onClick={backFromPairing}>{platform ? '改用官方扫码' : '返回平台列表'}</Button>
        {pairing?.status==='completed'
          ? <Button onClick={close}>完成</Button>
          : <Button disabled={lib.pending || importing} onClick={()=>startLanPairing(platform ? 'single' : 'multi',platform || undefined)}>刷新二维码</Button>}
      </div>
    </> : !platform ? <>
      <div className="account-platforms">{platforms.map(p=>{
        const a=lib.state?.accounts?.find(a=>a.platform===p);
        const signedIn=a?.connected ?? (p==='kugou' && lib.state?.connected);
        return <Button key={p} variant="ghost" className="account-platform-button tw:h-auto tw:flex-col tw:gap-2.5 tw:rounded-[var(--radius-md)] tw:border tw:border-[var(--border-subtle)] tw:bg-[var(--surface-input)] tw:px-2 tw:py-4 tw:text-[var(--ink-primary)] tw:hover:border-[var(--border-modal)] tw:hover:bg-[var(--hover-surface)]" disabled={busy} onClick={()=>{setPlatform(p);setPairingView(false);setConfirmLogout(false);if(!signedIn)void lib.login(p);}}><PlatformIcon platform={p}/><strong>{platformNames[p]}</strong><small>{signedIn ? a?.user || '已登录' : '扫码登录'}</small></Button>;
      })}</div>
      {pairing && <div className="account-pair-entry">
        <Button variant="secondary" className="account-pair-entry-btn" disabled={lib.pending} onClick={()=>startLanPairing('multi')}>
          <strong>从手机 Musxi 扫码登录</strong>
          <small>一次勾选并同步手机已登录的网易云 / 酷狗 / QQ 账号</small>
        </Button>
      </div>}
    </> : <>
      <div className="account-qr-body">{connected ? <><strong>{account?.user || lib.state?.user || '已登录'}</strong><div className="account-user-avatar">{avatar && <img src={avatar} alt={`${platformNames[platform!]}用户头像`}/>}</div></> : <>{lib.state?.qr && lib.state.loginPlatform===platform && <img className="qr" src={safeImage(lib.state.qr)} alt={`${platformNames[platform]}登录二维码`}/>}<p>{lib.state?.loginPlatform===platform ? lib.state.status : account?.error ? formatUserError(account.error, '账号状态异常', 120) : ''}</p></>}</div>
      {connected && <div className="account-membership" aria-live="polite"><span>{membership?.name || '会员状态暂不可用'}</span>{membership && membership.name!=='非会员' && membership.name!=='会员状态暂不可用' && <small>{membership.expiresAt ? `${new Intl.DateTimeFormat('zh-CN',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit'}).format(membership.expiresAt)} 到期` : '到期时间暂不可用'}</small>}</div>}
      {lib.error && <p role="alert">{formatUserError(lib.error, '账号操作失败', 120)}</p>}
      <div className="account-dialog-actions"><Button variant="secondary" onClick={()=>{setPlatform(null);setPairingView(false);setConfirmLogout(false);}}>选择其他平台</Button>{connected ? <Button variant={confirmLogout ? 'destructive' : 'secondary'} disabled={busy} onClick={()=>{if(!confirmLogout)setConfirmLogout(true);else {void lib.logout(platform);setConfirmLogout(false);}}}>{confirmLogout ? '确认退出此平台' : '退出此平台'}</Button> : <div className="account-dialog-action-group">{pairing && <Button variant="secondary" disabled={lib.pending} onClick={()=>startLanPairing('single',platform)}>用手机 Musxi 扫码</Button>}<Button disabled={busy} onClick={()=>void lib.login(platform)}>刷新二维码</Button></div>}</div>
    </>}
  </DialogContent></Dialog>;
}
