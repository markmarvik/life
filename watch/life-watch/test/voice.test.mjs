import test from 'node:test'
import assert from 'node:assert/strict'
import { oggPackets, voiceAudio, utf8Encode, utf8Decode } from '../page/protocol.js'

const onePacketOgg = Buffer.from('T2dnUwACAAAAAAAAAABfWK5aAAAAAG3bVmcBE09wdXNIZWFkAQE4AYA+AAAAAABPZ2dTAAAAAAAAAAAAAF9YrloBAAAA3YFw8AE+T3B1c1RhZ3MNAAAATGF2ZjYzLjE2LjEwMAEAAAAdAAAAZW5jb2Rlcj1MYXZjNjMuMjQuMTAwIGxpYm9wdXNPZ2dTAAT4BAAAAAAAAF9YrloCAAAA1IqHPAL/wruDn59ySUco2TgRmj679NpwRzar+ekZMj7H5T35iMdqYq1hEff36Thi0T91dt1TyI1ytjLOxjBpmZK1fGJ57Q7/dURXFRL4ZavTXhcLTDiNxZtOAzhCq/Q7ncCFNF/ofn0sWIWXw/vDzD6/xsFixmqt5fPGV4d9J5krG9vEvHCBOQE7aouSVKyVIAciES3mc0nyX+ZB57oqadZziH38fJ5IZEp5rgN9oSfc6PfUmCAI0yEnV+a8baRvsBaNTARh+9ywysddB7lqwBs1tlW04g08BOCd3L3NO5XwPmEVud6BWSh/T2KihOU7HCINFDQ6tGollrHGsXF45wCu7O+91Y++ufJfltFAAAADQP316c/criWOl1BZuYRBI3O7+sZ1l7Qf+VJFws/BercQGwBCbC4JRN4Mm0KbOsQOMv8HYD9HjNZuNOsHJTas88C91wqSCHrA/8zZcck9ecqS2Ooa0HOxCFQJ+SqYHNcnbPFdpDf82lyfM9soIXm4/3Os4GRwPleLBn8A/c0YoINftjO8dziqxIZ+K93YdDCUc6aEU0LZIEivjPNDC3F+hNbtrsuP6HnRSEW0/GaFXJ2AAAAKa1b0', 'base64')

test('utf8 matches node encoding', () => {
  for (const s of ['', 'abc', 'café', '€uro', '😀 ok', '训练']) {
    assert.equal(Buffer.from(utf8Encode(s)).toString('hex'), Buffer.from(s, 'utf8').toString('hex'))
    assert.equal(utf8Decode(utf8Encode(s)), s)
  }
})

test('ogg with one audio packet yields that raw opus packet', () => {
  const packets = oggPackets(new Uint8Array(onePacketOgg))
  assert.equal(packets.length, 3)
  assert.equal(Buffer.from(packets[0].subarray(0, 8)).toString(), 'OpusHead')
  assert.equal(Buffer.from(packets[1].subarray(0, 8)).toString(), 'OpusTags')
  const audio = voiceAudio(new Uint8Array(onePacketOgg))
  assert.deepEqual([...audio], [...packets[2]])
  assert.equal(audio.length, 449)
})

test('non ogg audio passes through', () => {
  const raw = new Uint8Array([1, 2, 3, 4, 5])
  assert.equal(voiceAudio(raw), raw)
})

test('truncated ogg falls back to original bytes', () => {
  const cut = new Uint8Array(onePacketOgg.subarray(0, 300))
  assert.equal(oggPackets(cut), null)
  assert.deepEqual([...voiceAudio(cut)], [...cut])
})
