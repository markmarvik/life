import { createConnect, send, connectStatus, addListener } from '@zos/ble'
import { localStorage } from '@zos/storage'
import { createSysTimer, stopTimer } from '@zos/timer'
import {
  APP_ID,
  TYPE_OPEN,
  TYPE_MESSAGE,
  TYPE_VOICE,
  utf8Encode,
  utf8Decode,
  buildFrame,
  parseFrame,
  buildVoiceBody,
  request,
  parseReply,
  voiceAudio,
} from './protocol.js'
import { enqueue, removeSent, newClientId } from './queue.js'
import { wireItem } from './model.js'

const REQ_MS = 8000
const PING_MS = 30000
const MEMO_MS = 30000
const MAX_AUDIO = 393206

const state = {
  online: false,
  today: null,
  review: null,
  queue: [],
  syncAt: 0,
  stt: '',
  transcript: '',
  memoStatus: '',
  loaded: false,
}
const listeners = new Set()
const pending = new Map()
let seq = 0
let clientSeq = 0
let flushing = false
let connected = false
let pingTimer = 0
let memoTimer = 0

function emit() {
  for (const fn of listeners) fn(state)
}

export function subscribe(fn) {
  listeners.add(fn)
  fn(state)
  return () => listeners.delete(fn)
}

export function getState() {
  return state
}

function loadJson(key) {
  const raw = localStorage.getItem(key, '')
  if (!raw) return null
  try {
    return JSON.parse(raw)
  } catch (e) {
    return null
  }
}

function load() {
  if (state.loaded) return
  state.loaded = true
  state.today = loadJson('life.today')
  state.review = loadJson('life.review')
  const q = loadJson('life.queue')
  state.queue = Array.isArray(q) ? q : []
  state.syncAt = Number(localStorage.getItem('life.sync', '0')) || 0
}

function saveQueue() {
  localStorage.setItem('life.queue', JSON.stringify(state.queue))
}

function sendFrame(type, body) {
  const frame = buildFrame(type, body)
  send(frame.buffer, frame.byteLength)
}

function sendJson(method, params, sent) {
  const seqId = ++seq
  sendFrame(TYPE_MESSAGE, utf8Encode(request(method, params || {}, seqId)))
  const timer = createSysTimer(false, REQ_MS, () => onTimeout(seqId))
  pending.set(seqId, { method, timer, sent: sent || null })
}

function onTimeout(seqId) {
  const task = pending.get(seqId)
  if (!task) return
  pending.delete(seqId)
  if (task.method === 'queue') flushing = false
  state.online = false
  emit()
}

function takePending(seqId) {
  let id = seqId
  if (id == null) {
    const first = pending.keys().next()
    if (first.done) return null
    id = first.value
  }
  const task = pending.get(id)
  if (!task) return null
  pending.delete(id)
  stopTimer(task.timer)
  return task
}

function isPending(method) {
  for (const task of pending.values()) if (task.method === method) return true
  return false
}

export function ping() {
  if (isPending('ping')) return
  sendJson('ping', {})
}

function refresh() {
  if (!isPending('today')) sendJson('today', {})
  if (!isPending('review')) sendJson('review', {})
}

export function flush() {
  if (flushing) return
  if (!state.queue.length) {
    refresh()
    return
  }
  const at = state.queue.findIndex((item) => item.op === 'submit')
  if (at > 0) {
    flushing = true
    const before = state.queue.slice(0, at)
    sendJson('queue', { items: before.map(wireItem) }, before)
    return
  }
  const submitItem = at === 0 ? state.queue[0] : null
  if (submitItem) {
    flushing = true
    sendJson('submit', { clientId: submitItem.clientId }, [submitItem])
    return
  }
  flushing = true
  const sent = state.queue.slice()
  sendJson('queue', { items: sent.map(wireItem) }, sent)
}

export function sync() {
  ping()
  if (state.online) flush()
}

function onQueueResult(sent) {
  state.queue = removeSent(state.queue, sent || [])
  saveQueue()
  flushing = false
  refresh()
}

function onReply(reply) {
  if (reply.kind === 'transcript') {
    if (memoTimer) {
      stopTimer(memoTimer)
      memoTimer = 0
    }
    state.transcript = reply.text
    state.memoStatus = ''
    emit()
    return
  }
  const task = takePending(reply.seqId)
  if (!task) return
  if (reply.kind === 'error') {
    if (task.method === 'queue' || task.method === 'submit') {
      flushing = false
      state.queue = removeSent(state.queue, task.sent || [])
      saveQueue()
      if (state.queue.length) flush()
    }
    emit()
    return
  }
  if (reply.kind !== 'result') return
  state.online = true
  if (task.method === 'ping') {
    state.stt = reply.result && reply.result.stt ? String(reply.result.stt) : ''
    flush()
  } else if (task.method === 'queue' || task.method === 'submit') {
    onQueueResult(task.sent)
  } else if (task.method === 'today') {
    state.today = reply.result
    localStorage.setItem('life.today', JSON.stringify(state.today))
    state.syncAt = Date.now()
    localStorage.setItem('life.sync', String(state.syncAt))
    if (state.queue.length) flush()
  } else if (task.method === 'review') {
    state.review = reply.result
    localStorage.setItem('life.review', JSON.stringify(state.review))
  }
  emit()
}

function bytesOf(data, size) {
  let u
  if (data instanceof Uint8Array) u = data
  else if (data instanceof ArrayBuffer) u = new Uint8Array(data)
  else if (ArrayBuffer.isView(data)) u = new Uint8Array(data.buffer, data.byteOffset, data.byteLength)
  else if (data && typeof data.length === 'number') u = Uint8Array.from(data)
  else u = new Uint8Array(0)
  if (typeof size === 'number' && size >= 0 && size < u.length) return u.subarray(0, size)
  return u
}

function onData(index, data, size) {
  const frame = parseFrame(bytesOf(data, size))
  if (!frame || frame.appId !== APP_ID) return
  if (frame.type === TYPE_OPEN) {
    if (!state.online) ping()
    return
  }
  if (frame.type !== TYPE_MESSAGE) return
  const reply = parseReply(utf8Decode(frame.body))
  if (reply) onReply(reply)
}

export function start() {
  load()
  if (!connected) {
    connected = true
    createConnect(onData)
    addListener((up) => {
      if (up) {
        sendFrame(TYPE_OPEN)
        ping()
      } else {
        state.online = false
        emit()
      }
    })
    pingTimer = createSysTimer(true, PING_MS, () => ping())
  }
  sendFrame(TYPE_OPEN)
  ping()
  if (!connectStatus()) state.online = false
  emit()
}

export function act(op, id) {
  clientSeq += 1
  const item = { clientId: newClientId(Date.now(), clientSeq), op }
  if (id != null) item.id = id
  state.queue = enqueue(state.queue, item)
  saveQueue()
  emit()
  if (state.online) flush()
}

export function sendMemoFile(raw) {
  if (!raw) {
    state.memoStatus = 'No recording'
    emit()
    return false
  }
  const audio = voiceAudio(raw)
  if (!audio || audio.length > MAX_AUDIO) {
    state.memoStatus = 'Memo too long'
    emit()
    return false
  }
  const body = buildVoiceBody(audio, { sampleRate: 16000, bitDepth: 16, channels: 1, codec: 2 })
  sendFrame(TYPE_VOICE, body)
  state.transcript = ''
  state.memoStatus = 'Sending memo...'
  if (memoTimer) stopTimer(memoTimer)
  memoTimer = createSysTimer(false, MEMO_MS, () => {
    memoTimer = 0
    state.memoStatus = 'No transcript'
    emit()
  })
  emit()
  return true
}

export function clearMemo() {
  state.transcript = ''
  state.memoStatus = ''
}
