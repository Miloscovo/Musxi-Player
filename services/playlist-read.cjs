'use strict';
const {errorReason}=require('./lyrics-result.cjs');

async function readPlaylistPage(read,signal) {
  signal?.throwIfAborted();
  try {
    return await read();
  } catch(error) {
    signal?.throwIfAborted();
    const reason=errorReason(error);
    if(reason!=='network' && reason!=='timeout')throw error;
    return read();
  }
}

module.exports={readPlaylistPage};
