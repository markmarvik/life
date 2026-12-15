
import test from 'node:test'
import assert from 'node:assert/strict'
import { buildFrame, buildVoiceBody, request, utf8Encode, TYPE_OPEN, TYPE_MESSAGE, TYPE_VOICE } from '../page/protocol.js'

const hex = (u) => Buffer.from(u).toString('hex')

test('frames built by the watch match the fixtures parsed by Gadgetbridge', () => {
  assert.equal(hex(buildFrame(TYPE_OPEN)), '010101001400ec03406f000000000000')
  const ping = buildFrame(TYPE_MESSAGE, utf8Encode(request('ping', {}, 1)))
  assert.equal(hex(ping), '010104001400ec03406f0000000000007b226a736f6e727063223a22686d7270637631222c226d6574686f64223a2270696e67222c22706172616d73223a7b7d2c227365714964223a317d')
  const voice = buildFrame(TYPE_VOICE, buildVoiceBody(new Uint8Array([79, 103, 103, 83, 1, 2, 3]), { sampleRate: 16000, bitDepth: 16, channels: 1, codec: 2 }))
  assert.equal(hex(voice), '010108001400ec03406f00000000000000003e801000010002004f676753010203')
})
