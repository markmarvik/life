import test from 'node:test'
import assert from 'node:assert/strict'
import {
  utf8Encode,
  utf8Decode,
  buildFrame,
  parseFrame,
  buildVoiceBody,
  request,
  parseReply,
} from '../page/protocol.js'

test('utf8 round trip including non-ascii', () => {
  const text = 'café 训练 — naïve'
  assert.equal(utf8Decode(utf8Encode(text)), text)
  assert.equal(utf8Decode(utf8Encode('')), '')
})

test('message and voice frame headers', () => {
  const message = buildFrame(4, utf8Encode('{"a":1}'))
  assert.deepEqual([...message.subarray(0, 16)], [1, 1, 4, 0, 20, 0, 0xec, 0x03, 0x40, 0x6f, 0, 0, 0, 0, 0, 0])
  assert.equal(utf8Decode(parseFrame(message).body), '{"a":1}')
  const voice = buildFrame(8, new Uint8Array([9]))
  assert.deepEqual([...voice.subarray(0, 16)], [1, 1, 8, 0, 20, 0, 0xec, 0x03, 0x40, 0x6f, 0, 0, 0, 0, 0, 0])
  assert.equal(voice[16], 9)
  assert.equal(voice.length, 17)
  const parsed = parseFrame(voice)
  assert.equal(parsed.type, 8)
  assert.equal(parsed.port1, 20)
  assert.equal(parsed.port2, 1004)
  assert.equal(parsed.appId, 28480)
  assert.equal(parsed.extra, 0)
  assert.equal(parseFrame(new Uint8Array(8)), null)
})

test('voice header bytes', () => {
  const body = buildVoiceBody(new Uint8Array([1, 2, 3]), {
    sampleRate: 16000,
    bitDepth: 16,
    channels: 1,
    codec: 2,
  })
  assert.deepEqual([...body.subarray(0, 10)], [0x00, 0x00, 0x3e, 0x80, 0x10, 0x00, 1, 0, 2, 0])
  assert.deepEqual([...body.subarray(10)], [1, 2, 3])
})

test('request json strings', () => {
  assert.equal(request('ping', {}, 1), '{"jsonrpc":"hmrpcv1","method":"ping","params":{},"seqId":1}')
  assert.equal(request('today', {}, 2), '{"jsonrpc":"hmrpcv1","method":"today","params":{},"seqId":2}')
  assert.equal(
    request('toggle', { id: 'h1', clientId: 'c1' }, 3),
    '{"jsonrpc":"hmrpcv1","method":"toggle","params":{"id":"h1","clientId":"c1"},"seqId":3}',
  )
  assert.equal(
    request('queue', { items: [{ clientId: 'c1', op: 'toggle', id: 'h1' }] }, 4),
    '{"jsonrpc":"hmrpcv1","method":"queue","params":{"items":[{"clientId":"c1","op":"toggle","id":"h1"}]},"seqId":4}',
  )
})

test('parse replies', () => {
  assert.deepEqual(parseReply('{"jsonrpc":"hmrpcv1","seqId":1,"result":{"ok":true,"stt":"on"}}'), {
    kind: 'result',
    seqId: 1,
    result: { ok: true, stt: 'on' },
  })
  assert.deepEqual(parseReply('{"jsonrpc":"hmrpcv1","seqId":2,"result":{"ok":true,"stt":"off"}}'), {
    kind: 'result',
    seqId: 2,
    result: { ok: true, stt: 'off' },
  })
  assert.deepEqual(
    parseReply(
      '{"jsonrpc":"hmrpcv1","seqId":3,"result":{"date":"2026-12-15","habits":[{"id":"h1","name":"Gym","done":false,"streak":3}],"wants":[{"id":"w1","title":"Milk","due":""}]}}',
    ),
    {
      kind: 'result',
      seqId: 3,
      result: {
        date: '2026-12-15',
        habits: [{ id: 'h1', name: 'Gym', done: false, streak: 3 }],
        wants: [{ id: 'w1', title: 'Milk', due: '' }],
      },
    },
  )
  assert.deepEqual(parseReply('{"jsonrpc":"hmrpcv1","seqId":4,"result":{"done":true,"streak":4}}'), {
    kind: 'result',
    seqId: 4,
    result: { done: true, streak: 4 },
  })
  assert.deepEqual(parseReply('{"jsonrpc":"hmrpcv1","seqId":5,"result":{"eventId":"e1"}}'), {
    kind: 'result',
    seqId: 5,
    result: { eventId: 'e1' },
  })
  assert.deepEqual(parseReply('{"jsonrpc":"hmrpcv1","seqId":6,"error":{"code":-32602,"message":"id"}}'), {
    kind: 'error',
    seqId: 6,
    error: { code: -32602, message: 'id' },
  })
  assert.deepEqual(parseReply('{"jsonrpc":"hmrpcv1","method":"transcript","params":{"text":"buy milk"}}'), {
    kind: 'transcript',
    text: 'buy milk',
  })
  assert.equal(parseReply('nope'), null)
  assert.equal(parseReply('{"jsonrpc":"other"}'), null)
})
