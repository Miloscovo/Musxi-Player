'use strict';

const musicSourceCapabilities = Object.freeze([
  'search', 'listCollections', 'listTracks', 'resolveAudio', 'auth', 'favorites', 'playlistWrite'
]);

const providers = Object.freeze({
  kugou: Object.freeze({
    id: 'musxi.kugou',
    platform: 'kugou',
    name: '酷狗概念版',
    canDisable: false,
    capabilities: musicSourceCapabilities,
    create() {
      const {Adapter, liveCaller} = require('./bridge.cjs');
      return new Adapter(liveCaller());
    }
  }),
  netease: Object.freeze({
    id: 'musxi.netease',
    platform: 'netease',
    name: '网易云音乐',
    canDisable: false,
    capabilities: musicSourceCapabilities,
    create() { return require('./netease.cjs').liveNetease(); }
  }),
  qq: Object.freeze({
    id: 'musxi.qq',
    platform: 'qq',
    name: 'QQ 音乐',
    canDisable: false,
    capabilities: musicSourceCapabilities,
    create() { return new (require('./qq.cjs').QQAdapter)(); }
  })
});

const platforms = Object.freeze(Object.keys(providers));

function createAdapter(platform) {
  if (!Object.hasOwn(providers, platform)) throw new Error('未知音乐平台');
  return providers[platform].create();
}

module.exports = {providers, platforms, createAdapter};
