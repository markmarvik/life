export const TYPE_OPEN = 1
export const TYPE_CLOSE = 2
export const TYPE_MESSAGE = 4
export const TYPE_VOICE = 8
export const APP_ID = 28480

const PORT_WATCH = 20
const PORT_PHONE = 1004

function asBytes(body) {
  if (body == null) return new Uint8Array(0)
  if (body instanceof Uint8Array) return body
  return new Uint8Array(body)
}

export function utf8Encode(text) {
  const str = String(text)
  const out = []
  for (let i = 0; i < str.length; i++) {
    let c = str.charCodeAt(i)
    if (c >= 0xd800 && c <= 0xdbff && i + 1 < str.length) {
      const d = str.charCodeAt(i + 1)
      if (d >= 0xdc00 && d <= 0xdfff) {
        c = 0x10000 + ((c - 0xd800) << 10) + (d - 0xdc00)
        i++
      }
    }
    if (c < 0x80) out.push(c)
    else if (c < 0x800) out.push(0xc0 | (c >> 6), 0x80 | (c & 63))
    else if (c < 0x10000) out.push(0xe0 | (c >> 12), 0x80 | ((c >> 6) & 63), 0x80 | (c & 63))
    else out.push(0xf0 | (c >> 18), 0x80 | ((c >> 12) & 63), 0x80 | ((c >> 6) & 63), 0x80 | (c & 63))
  }
  return Uint8Array.from(out)
}

export function utf8Decode(bytes) {
  const u = asBytes(bytes)
  let out = ''
  let i = 0
  while (i < u.length) {
    const b = u[i++]
    let c
    if (b < 0x80) c = b
    else if ((b & 0xe0) === 0xc0) c = ((b & 31) << 6) | (u[i++] & 63)
    else if ((b & 0xf0) === 0xe0) c = ((b & 15) << 12) | ((u[i++] & 63) << 6) | (u[i++] & 63)
    else {
      c = ((b & 7) << 18) | ((u[i++] & 63) << 12) | ((u[i++] & 63) << 6) | (u[i++] & 63)
    }
    out += String.fromCodePoint(c)
  }
  return out
}

export function buildFrame(type, body) {
  const payload = asBytes(body)
  const out = new Uint8Array(16 + payload.length)
  const view = new DataView(out.buffer)
  out[0] = 1
  out[1] = 1
  view.setUint16(2, type, true)
  view.setUint16(4, PORT_WATCH, true)
  view.setUint16(6, PORT_PHONE, true)
  view.setUint32(8, APP_ID, true)
  view.setUint32(12, 0, true)
  if (payload.length) out.set(payload, 16)
  return out
}

export function parseFrame(bytes) {
  const u = asBytes(bytes)
  if (u.length < 16 || u[0] !== 1) return null
  const view = new DataView(u.buffer, u.byteOffset, u.byteLength)
  return {
    type: view.getUint16(2, true),
    port1: view.getUint16(4, true),
    port2: view.getUint16(6, true),
    appId: view.getUint32(8, true),
    extra: view.getUint32(12, true),
    body: u.subarray(16),
  }
}

export function buildVoiceBody(audio, opts) {
  const samples = asBytes(audio)
  const out = new Uint8Array(10 + samples.length)
  const view = new DataView(out.buffer)
  view.setUint32(0, opts.sampleRate, false)
  view.setUint16(4, opts.bitDepth, true)
  out[6] = opts.channels & 255
  out[7] = 0
  out[8] = opts.codec & 255
  out[9] = 0
  if (samples.length) out.set(samples, 10)
  return out
}

export function request(method, params, seqId) {
  return JSON.stringify({
    jsonrpc: 'hmrpcv1',
    method,
    params: params == null ? {} : params,
    seqId,
  })
}

export function parseReply(text) {
  let msg
  try {
    msg = JSON.parse(text)
  } catch (e) {
    return null
  }
  if (!msg || typeof msg !== 'object' || msg.jsonrpc !== 'hmrpcv1') return null
  if (msg.method === 'transcript') {
    const params = msg.params || {}
    return { kind: 'transcript', text: params.text == null ? '' : String(params.text) }
  }
  if (msg.error) return { kind: 'error', seqId: msg.seqId, error: msg.error }
  if (Object.prototype.hasOwnProperty.call(msg, 'result')) {
    return { kind: 'result', seqId: msg.seqId, result: msg.result }
  }
  return null
}

function isOgg(u) {
  return u.length >= 4 && u[0] === 79 && u[1] === 103 && u[2] === 103 && u[3] === 83
}

export function oggPackets(u) {
  const packets = []
  let current = []
  let pos = 0
  while (pos + 27 <= u.length && isOgg(u.subarray(pos))) {
    const segments = u[pos + 26]
    const table = pos + 27
    let data = table + segments
    if (data > u.length) return null
    for (let i = 0; i < segments; i++) {
      const lace = u[table + i]
      if (data + lace > u.length) return null
      for (let j = 0; j < lace; j++) current.push(u[data + j])
      data += lace
      if (lace < 255) {
        packets.push(Uint8Array.from(current))
        current = []
      }
    }
    pos = data
  }
  if (pos !== u.length || current.length) return null
  return packets
}

export function voiceAudio(raw) {
  const u = asBytes(raw)
  if (!isOgg(u)) return u
  const packets = oggPackets(u)
  if (!packets || packets.length !== 3) return u
  return packets[2]
}
