import asyncio
import unittest
import sys
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parent))
from types import SimpleNamespace as S
from unittest.mock import AsyncMock
from qq_bridge import Adapter, Credential, QRCodeLoginEvents, PublicError
from qqmusic_api.core.response import snapshot_payload
from qqmusic_api.models.user import UserVipInfoResponse
from niquests.cookies import RequestsCookieJar

class CookieSnapshotTests(unittest.TestCase):
    def test_qq_confirmation_empty_cookie_keeps_login_response_readable(self):
        jar=RequestsCookieJar()
        jar.set('normal','synthetic',domain='example.test',path='/')
        jar.set('cleared','',domain='example.test',path='/')
        response=S(status_code=200,url='https://example.test/',headers={},cookies=jar,content=b'login-state',text='login-state')
        payload=snapshot_payload(response)
        self.assertEqual(payload.cookies,{'normal':'synthetic','cleared':''})
        self.assertIs(response.cookies,jar)
        self.assertEqual(payload.text,'login-state')

class QQTests(unittest.IsolatedAsyncioTestCase):
    async def test_lyrics_without_login_or_song_detail(self):
        self.a.client.lyric=S(get_lyric=AsyncMock(return_value=S(lyric='[00:01.00]Original')))
        request={'op':'lyrics','id':'qq:abc123'}
        self.assertEqual(await self.a.run(request),{'outcome':'found','format':'lrc','text':'[00:01.00]Original',
            'translationState':'unknown','translationReason':'invalid_data'})
        self.a.client.lyric.get_lyric.assert_awaited_once_with('abc123',qrc=False,trans=True,roma=False)
        self.a.client.lyric.get_lyric.return_value=S(lyric='[00:01.00]Original',trans='[00:01.00]原文')
        self.assertEqual(await self.a.run(request),{'outcome':'found','format':'lrc','text':'[00:01.00]Original',
            'translationState':'available','translation':'[00:01.00]原文'})
        # Undecrypted or damaged translations never break the original.
        for trans in ['abc123ff','x\0y','x'*(1024*1024+1),b'bytes']:
            self.a.client.lyric.get_lyric.return_value=S(lyric='[00:01.00]Original',trans=trans)
            result=await self.a.run(request)
            self.assertEqual((result['text'],result['translationState']),('[00:01.00]Original','unknown'))
            self.assertNotIn('translation',result)
        self.a.client.lyric.get_lyric.return_value=S(lyric='[00:01.00]Original',trans='  ')
        self.assertEqual((await self.a.run(request))['translationState'],'none')
        self.a.client.lyric.get_lyric.return_value=S(lyric='[00:01.00]Original',trans=None)
        result=await self.a.run(request)
        self.assertEqual((result['translationState'],result['translationReason']),('unknown','invalid_data'))
        self.a.client.lyric.get_lyric.return_value=S(lyric='')
        self.assertEqual(await self.a.run(request),{'outcome':'none'})
        for text in ['abc123ff', 'x\0y', 'x'*(1024*1024+1)]:
            self.a.client.lyric.get_lyric.return_value=S(lyric=text)
            with self.assertRaises(PublicError): await self.a.run(request)
        self.a.client.lyric.get_lyric.side_effect=RuntimeError('network')
        with self.assertRaises(RuntimeError): await self.a.run(request)

    async def test_lyrics_include_words_attaches_valid_qrc_and_ignores_failures(self):
        qrc_xml='<QrcInfos><Lyric_1 LyricType="1" LyricContent="[1000,1000]Hel(1000,400)lo(1400,600)"/></QrcInfos>'
        self.a.client.lyric=S(get_lyric=AsyncMock(side_effect=[
            S(lyric='[00:01.00]Hello',trans='[00:01.00]你好'),
            S(lyric=qrc_xml),
        ]))
        result=await self.a.run({'op':'lyrics','id':'qq:abc123','includeWords':True})
        self.assertEqual(result['qrc'],qrc_xml)
        self.assertEqual(result['translation'],'你好' if False else '[00:01.00]你好')
        self.assertEqual(self.a.client.lyric.get_lyric.await_count,2)
        # Leftover hex ciphertext is dropped without failing line-level lyrics.
        self.a.client.lyric=S(get_lyric=AsyncMock(side_effect=[
            S(lyric='[00:01.00]Hello',trans=''),
            S(lyric='deadbeef00112233'),
        ]))
        result=await self.a.run({'op':'lyrics','id':'qq:abc123','includeWords':True})
        self.assertNotIn('qrc',result)
        self.assertEqual(result['text'],'[00:01.00]Hello')
        # QRC exception falls back softly.
        self.a.client.lyric=S(get_lyric=AsyncMock(side_effect=[
            S(lyric='[00:01.00]Hello',trans=''),
            RuntimeError('qrc timeout'),
        ]))
        result=await self.a.run({'op':'lyrics','id':'qq:abc123','includeWords':True})
        self.assertNotIn('qrc',result)
        self.assertEqual(result['outcome'],'found')
        # QRC timeout preserves already-fetched LRC and translation.
        self.a.client.lyric=S(get_lyric=AsyncMock(side_effect=[
            S(lyric='[00:01.00]Hello',trans='[00:01.00]你好'),
            TimeoutError('qrc timed out'),
        ]))
        result=await self.a.run({'op':'lyrics','id':'qq:abc123','includeWords':True})
        self.assertNotIn('qrc',result)
        self.assertEqual(result['text'],'[00:01.00]Hello')
        self.assertEqual(result['translation'],'[00:01.00]你好')
        # When LRC consumes most of the shared deadline, QRC stops early without killing LRC.
        async def slow_lyric(*args, qrc=False, **kwargs):
            if not qrc:
                await asyncio.sleep(0.18)
                return S(lyric='[00:01.00]Slow LRC', trans='[00:01.00]慢速译文')
            await asyncio.sleep(0.5)
            return S(lyric=qrc_xml)
        self.a.client.lyric=S(get_lyric=AsyncMock(side_effect=slow_lyric))
        deadline = asyncio.get_running_loop().time() + 0.55
        result = await asyncio.wait_for(
            self.a.run({'op':'lyrics','id':'qq:abc123','includeWords':True}, deadline=deadline),
            timeout=0.55,
        )
        self.assertNotIn('qrc', result)
        self.assertEqual(result['outcome'], 'found')
        self.assertEqual(result['text'], '[00:01.00]Slow LRC')
        self.assertEqual(result['translation'], '[00:01.00]慢速译文')

    async def asyncSetUp(self):
        self.a=Adapter()
        await self.a.client.close()
        self.a.client=S(credential=Credential(), login=S(), user=S(), song=S())

    async def test_qr_states_and_credential_assignment(self):
        self.a.qr=S(data=b'png')
        self.a.client.login.check_qrcode=AsyncMock(return_value=S(event=QRCodeLoginEvents.CONF))
        self.assertEqual((await self.a.run({'op':'poll'}))['status'],'confirm')
        credential=Credential(musicid=123,encrypt_uin='account')
        self.a.client.login.check_qrcode=AsyncMock(return_value=S(event=QRCodeLoginEvents.DONE,credential=credential))
        self.a.client.user.get_homepage=AsyncMock(return_value=S(base_info=S(name='User',avatar='https://qpic.cn/avatar.jpg')))
        result=await self.a.run({'op':'poll'})
        self.assertEqual(result['status'],'connected')
        self.assertIs(self.a.client.credential,credential)
        self.assertIsNone(self.a.qr)
        self.assertEqual((await self.a.run({'op':'avatar'}))['url'],'https://qpic.cn/avatar.jpg')
        await self.a.run({'op':'logout'})
        self.assertIsNone(self.a.profile)

    async def test_lossless_requires_exact_unencrypted_filename(self):
        song=S(mid='song',file=S(media_mid='media'),type=0)
        self.a.song=lambda value: {'id':'qq:song'}
        entry=S(result=0,purl='F000media.flac?vkey=synthetic',filename='F000media.flac',ekey='')
        self.a.client.song.get_song_urls=AsyncMock(return_value=S(data=[entry]))
        self.a.client.song.get_cdn_dispatch=AsyncMock(return_value=S(sip=['https://example.test/']))
        self.assertEqual((await self.a.audio(song,'flac'))['quality'],'flac')
        for quality in ['qq:master','qq:atmos2']:
            with self.assertRaises(PublicError): await self.a.audio(song,quality)
        for field, bad in [('filename','AI00media.flac'),('purl','AI00media.flac'),('ekey','encrypted')]:
            previous=getattr(entry,field);setattr(entry,field,bad)
            with self.assertRaises(PublicError): await self.a.audio(song,'flac')
            setattr(entry,field,previous)

    async def test_no_auth_or_missing_entitlement_never_produces_audio(self):
        with self.assertRaises(PublicError): await self.a.run({'op':'tracks','id':'qq:1'})
        self.a.client.song.get_song_urls=AsyncMock(return_value=S(data=[S(result=1,purl='')]))
        with self.assertRaises(PublicError): await self.a.audio(S(mid='song',file=S(media_mid='media'),type=0),'128')

    async def test_single_playlist_page_preserves_hasmore_and_validates_page(self):
        self.a.profile={'id':'synthetic'}
        self.a.lists={'qq:list':(S(id=7,dirid=0),True)}
        self.a.playlist=lambda p,editable:{'id':'qq:list'}
        self.a.song=lambda song:{'id':str(song)}
        self.a.client.songlist=S(get_detail=AsyncMock(return_value=S(songs=[1,2],hasmore=True)))
        result=await self.a.run({'op':'tracks_page','id':'qq:list','page':2})
        self.assertEqual(result,{'playlist':{'id':'qq:list'},'tracks':[{'id':'1'},{'id':'2'}],'hasMore':True})
        self.a.client.songlist.get_detail.assert_awaited_once_with(7,dirid=0,num=100,page=2)
        for page in [0,101,True,'1']:
            with self.assertRaises(PublicError): await self.a.run({'op':'tracks_page','id':'qq:list','page':page})

    async def test_membership_requires_login_and_distinguishes_missing_fields(self):
        with self.assertRaises(PublicError): await self.a.run({'op':'membership'})
        self.a.profile={'id':'synthetic'}
        self.a.client.user.get_vip_info=AsyncMock(return_value=UserVipInfoResponse.model_validate({}))
        with self.assertRaises(PublicError): await self.a.run({'op':'membership'})
        self.a.client.user.get_vip_info=AsyncMock(return_value=UserVipInfoResponse.model_validate({'svip':0}))
        with self.assertRaises(PublicError): await self.a.run({'op':'membership'})
        self.a.client.user.get_vip_info=AsyncMock(return_value=UserVipInfoResponse.model_validate({'identity':{'vip':0,'HugeVip':0},'svip':0}))
        self.assertEqual(await self.a.run({'op':'membership'}),{'name':'非会员'})

    async def test_membership_names_and_expiry_units(self):
        self.a.profile={'id':'synthetic'}
        for payload, expected in [
            ({'svip':1,'userinfo':{'expire':1800000000}}, {'name':'超级会员','expiresAt':1800000000000}),
            ({'identity':{'HugeVip':1,'HugeVipEnd':'2028-01-01'}}, {'name':'豪华绿钻','expiresAt':1830268800000}),
            ({'identity':{'vip':1},'userinfo':{'expire':1800000000000}}, {'name':'绿钻会员','expiresAt':1800000000000}),
            ({'identity':{'HugeVip':1,'HugeVipEnd':'20280101'}}, {'name':'豪华绿钻','expiresAt':1830268800000}),
            ({'identity':{'HugeVip':1,'HugeVipEnd':'invalid'}}, {'name':'豪华绿钻'}),
        ]:
            with self.subTest(payload=payload):
                self.a.client.user.get_vip_info=AsyncMock(return_value=UserVipInfoResponse.model_validate(payload))
                self.assertEqual(await self.a.run({'op':'membership'}),expected)

if __name__=='__main__': unittest.main()
