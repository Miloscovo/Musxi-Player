// Stereo DSF with distinct tones. Each channel has its own padded block.
const fs = require('node:fs')
const rate = 22579200
const channels = 2
const blockSize = 4096
const bytesPerChannel = rate / 8 * 3.125
const blockCount = Math.ceil(bytesPerChannel / blockSize)
const dataSize = blockCount * channels * blockSize
const tagStart = 92 + dataSize
const file = Buffer.alloc(tagStart + 10 + 524288)
const patterns = [0x2a, 0xaa, 0xab] // three, four or five set bits
const errors = [0, 0]
file.write('DSD ', 0)
file.writeBigUInt64LE(28n, 4)
file.writeBigUInt64LE(BigInt(file.length), 12)
file.writeBigUInt64LE(BigInt(tagStart), 20)
file.write('fmt ', 28)
file.writeBigUInt64LE(52n, 32)
file.writeUInt32LE(1, 40) // format version
file.writeUInt32LE(2, 48) // stereo channel type
file.writeUInt32LE(channels, 52)
file.writeUInt32LE(rate, 56)
file.writeUInt32LE(1, 60) // least significant bit first
file.writeBigUInt64LE(BigInt(bytesPerChannel * 8), 64)
file.writeUInt32LE(blockSize, 72)
file.write('data', 80)
file.writeBigUInt64LE(BigInt(dataSize + 12), 84)
for (let block = 0; block < blockCount; block++) {
  for (let channel = 0; channel < channels; channel++) {
    const offset = 92 + (block * channels + channel) * blockSize
    const start = block * blockSize
    const length = Math.min(blockSize, bytesPerChannel - start)
    for (let i = 0; i < length; i++) {
      const time = (start + i) * 8 / rate
      const density = errors[channel] + Math.sin(2 * Math.PI * time * (channel ? 733 : 431))
      const level = Math.round(density)
      errors[channel] = density - level
      file[offset + i] = patterns[level + 1]
    }
  }
}
// Valid ID3v2.4 tag with 512 KiB of padding, excluded from audio duration.
Buffer.from([0x49, 0x44, 0x33, 4, 0, 0, 0, 32, 0, 0]).copy(file, tagStart)
fs.writeFileSync(process.argv[2], file)
