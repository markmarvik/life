import { createWidget, widget, align, prop, text_style } from '@zos/ui'
import { createConnect, send, connectStatus, addListener } from '@zos/ble'
import { localStorage } from '@zos/storage'
import { createSysTimer, stopTimer } from '@zos/timer'
import { create, id, codec } from '@zos/media'
import { readFileSync } from '@zos/fs'
import {
  APP_ID,
  TYPE_OPEN,
  TYPE_CLOSE,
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
import { enqueue, removeSent, applyPending, newClientId } from './queue.js'

const PING_MS = 30000
const REQ_MS = 8000
const REC_MS = 10000
const MEMO_MS = 30000
const MAX_AUDIO = 393206
const PAGE_SIZE = 5
const CYAN = 0x00f0ff
const MAGENTA = 0xff2bd6
const YELLOW = 0xffd000
const MEMO_PATH = 'data://life-memo.opus'

let pageAlive = true
let online = false
let today = null
let queue = []
let syncAt = 0
let seq = 0
let clientSeq = 0
let pageIndex = 0
let flushing = false
let started = false
let armed = false
const pending = new Map()
let pingTimer = 0
let recTimer = 0
let memoTimer = 0
let recorder = null
let status = null
let meta = null
let title = null
let memoLine = null
let habitBtns = []
let wantLines = []
let upBtn = null
let downBtn = null

function loadJson(key) {
  const raw = localStorage.getItem(key, '')
  if (!raw) return null
  try {
    return JSON.parse(raw)
  } catch (e) {
    return null
  }
}

function pad(n) {
  return (n < 10 ? '0' : '') + n
}

function syncText() {
  let clock = '--:--'
  if (syncAt) {
    const d = new Date(syncAt)
    clock = pad(d.getHours()) + ':' + pad(d.getMinutes())
  }
  const parts = ['SYNC ' + clock]
  if (queue.length) parts.push('Q' + queue.length)
  return parts.join('  ')
}

function habitLabel(habit) {
  const mark = habit.done ? '[x]' : '[ ]'
  const name = habit.name == null ? '' : String(habit.name)
  const streak = habit.streak == null || habit.streak === '' ? '' : '  ' + habit.streak
  return mark + ' ' + name + streak
}

function viewToday() {
  return applyPending(today, queue)
}

function setMemo(text) {
  if (memoLine) memoLine.setProperty(prop.TEXT, text)
}

function render() {
  if (!status) return
  const view = viewToday()
  status.setProperty(prop.TEXT, online ? 'LIFE // CONNECTED' : 'LIFE // OFFLINE')
  status.setProperty(prop.COLOR, online ? CYAN : MAGENTA)
  meta.setProperty(prop.TEXT, syncText())
  title.setProperty(prop.TEXT, 'TODAY ' + (view.date || ''))
  const habits = view.habits || []
  const pages = Math.max(0, Math.ceil(habits.length / PAGE_SIZE) - 1)
  if (pageIndex > pages) pageIndex = pages
  const start = pageIndex * PAGE_SIZE
  for (let i = 0; i < PAGE_SIZE; i++) {
    const habit = habits[start + i]
    habitBtns[i].setProperty(prop.VISIBLE, !!habit)
    if (!habit) continue
    habitBtns[i].setProperty(prop.TEXT, habitLabel(habit))
    habitBtns[i].setProperty(prop.MORE, { color: habit.done ? MAGENTA : CYAN })
  }
  const multi = habits.length > PAGE_SIZE
  upBtn.setProperty(prop.VISIBLE, multi)
  downBtn.setProperty(prop.VISIBLE, multi)
  const wants = view.wants || []
  for (let i = 0; i < wantLines.length; i++) {
    const want = wants[i]
    wantLines[i].setProperty(prop.TEXT, want ? 'WANT ' + (want.title || '') : '')
  }
}

function setOnline(on) {
  online = on
  render()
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

function sendFrame(type, body) {
  const frame = buildFrame(type, body)
  send(frame.buffer, frame.byteLength)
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

function onTimeout(seqId) {
  const task = pending.get(seqId)
  if (!task) return
  pending.delete(seqId)
  if (task.method === 'queue') flushing = false
  setOnline(false)
}

function sendJson(method, params, sent) {
  if (!pageAlive) return
  const seqId = ++seq
  sendFrame(TYPE_MESSAGE, utf8Encode(request(method, params || {}, seqId)))
  const timer = createSysTimer(false, REQ_MS, () => onTimeout(seqId))
  pending.set(seqId, { method, timer, sent: sent || null })
}

function pingPending() {
  for (const task of pending.values()) if (task.method === 'ping') return true
  return false
}

function sendPing(force) {
  if (!force && pingPending()) return
  sendJson('ping', {})
}

function flush() {
  if (flushing) return
  if (!queue.length) {
    for (const task of pending.values()) if (task.method === 'today') return
    sendJson('today', {})
    return
  }
  flushing = true
  const sent = queue.slice()
  sendJson('queue', {
    items: sent.map((item) => ({ clientId: item.clientId, op: item.op, id: item.id })),
  }, sent)
}

function onQueueResult(sent) {
  today = applyPending(today, sent || [])
  localStorage.setItem('life.today', JSON.stringify(today))
  queue = removeSent(queue, sent || [])
  localStorage.setItem('life.queue', JSON.stringify(queue))
  flushing = false
  render()
  sendJson('today', {})
}

function onToday(result) {
  today = result && typeof result === 'object' ? result : { date: '', habits: [], wants: [] }
  localStorage.setItem('life.today', JSON.stringify(today))
  syncAt = Date.now()
  localStorage.setItem('life.sync', String(syncAt))
  render()
}

function onReply(reply) {
  if (reply.kind === 'transcript') {
    if (memoTimer) {
      stopTimer(memoTimer)
      memoTimer = 0
    }
    setMemo(reply.text)
    return
  }
  const task = takePending(reply.seqId)
  if (!task) return
  if (reply.kind === 'error') {
    if (task.method === 'queue') flushing = false
    setOnline(false)
    return
  }
  if (reply.kind !== 'result') return
  if (task.method === 'ping') {
    setOnline(true)
    flush()
    return
  }
  if (task.method === 'queue') {
    onQueueResult(task.sent)
    return
  }
  if (task.method === 'today') {
    onToday(reply.result)
    if (queue.length) flush()
  }
}

function onData(index, data, size) {
  if (!pageAlive) return
  const frame = parseFrame(bytesOf(data, size))
  if (!frame || frame.appId !== APP_ID) return
  if (frame.type === TYPE_OPEN) {
    if (!online) sendPing(false)
    return
  }
  if (frame.type !== TYPE_MESSAGE) return
  const reply = parseReply(utf8Decode(frame.body))
  if (reply) onReply(reply)
}

function onHabit(slot) {
  const habits = viewToday().habits || []
  const habit = habits[pageIndex * PAGE_SIZE + slot]
  if (!habit || habit.id == null) return
  clientSeq += 1
  queue = enqueue(queue, {
    clientId: newClientId(Date.now(), clientSeq),
    op: 'toggle',
    id: habit.id,
  })
  localStorage.setItem('life.queue', JSON.stringify(queue))
  render()
  flush()
}

function sendVoice() {
  if (!pageAlive) return
  let raw = null
  try {
    raw = readFileSync({ path: MEMO_PATH })
  } catch (e) {
    raw = null
  }
  if (!raw) {
    setMemo('No recording')
    return
  }
  const audio = voiceAudio(raw)
  if (audio.length > MAX_AUDIO) {
    setMemo('Memo too long')
    return
  }
  const body = buildVoiceBody(audio, { sampleRate: 16000, bitDepth: 16, channels: 1, codec: 2 })
  sendFrame(TYPE_VOICE, body)
  setMemo('Sending memo...')
  if (memoTimer) stopTimer(memoTimer)
  memoTimer = createSysTimer(false, MEMO_MS, () => {
    memoTimer = 0
    setMemo('No transcript')
  })
}

function stopRec() {
  if (!armed && !started) return
  armed = false
  if (recTimer) {
    stopTimer(recTimer)
    recTimer = 0
  }
  if (recorder) recorder.stop()
}

function onRecord() {
  if (!recorder) return
  if (armed || started) {
    stopRec()
    return
  }
  armed = true
  setMemo('Recording... tap to stop')
  recorder.start()
  if (recTimer) stopTimer(recTimer)
  recTimer = createSysTimer(false, REC_MS, () => {
    recTimer = 0
    stopRec()
  })
}

function textLine(y, h, size, color) {
  return createWidget(widget.TEXT, {
    x: 24,
    y,
    w: 384,
    h,
    color,
    text_size: size,
    text: '',
    align_h: align.CENTER_H,
    align_v: align.CENTER_V,
    text_style: text_style.ELLIPSIS,
  })
}

function clearTimers() {
  if (pingTimer) stopTimer(pingTimer)
  if (recTimer) stopTimer(recTimer)
  if (memoTimer) stopTimer(memoTimer)
  pingTimer = 0
  recTimer = 0
  memoTimer = 0
  for (const task of pending.values()) stopTimer(task.timer)
  pending.clear()
  flushing = false
}

Page({
  build() {
    createWidget(widget.FILL_RECT, { x: 0, y: 0, w: 432, h: 514, color: 0x000000 })
    status = textLine(28, 30, 22, MAGENTA)
    meta = textLine(60, 24, 18, YELLOW)
    title = textLine(90, 28, 22, MAGENTA)
    habitBtns = []
    for (let i = 0; i < PAGE_SIZE; i++) {
      const slot = i
      habitBtns.push(createWidget(widget.BUTTON, {
        x: 20,
        y: 128 + i * 42,
        w: 320,
        h: 36,
        radius: 10,
        text: '',
        text_size: 20,
        color: CYAN,
        normal_color: 0x07141c,
        press_color: 0x123848,
        click_func: () => onHabit(slot),
      }))
    }
    upBtn = createWidget(widget.BUTTON, {
      x: 350,
      y: 128,
      w: 56,
      h: 78,
      radius: 10,
      text: '^',
      text_size: 22,
      color: YELLOW,
      normal_color: 0x1a1608,
      press_color: 0x3a3010,
      click_func: () => {
        if (pageIndex <= 0) return
        pageIndex -= 1
        render()
      },
    })
    downBtn = createWidget(widget.BUTTON, {
      x: 350,
      y: 214,
      w: 56,
      h: 78,
      radius: 10,
      text: 'v',
      text_size: 22,
      color: YELLOW,
      normal_color: 0x1a1608,
      press_color: 0x3a3010,
      click_func: () => {
        const n = (viewToday().habits || []).length
        if ((pageIndex + 1) * PAGE_SIZE >= n) return
        pageIndex += 1
        render()
      },
    })
    wantLines = [textLine(352, 22, 18, YELLOW), textLine(376, 22, 18, YELLOW)]
    memoLine = textLine(406, 24, 18, CYAN)
    createWidget(widget.BUTTON, {
      x: 28,
      y: 442,
      w: 180,
      h: 46,
      radius: 16,
      text: 'RECORD',
      text_size: 20,
      color: 0x000000,
      normal_color: MAGENTA,
      press_color: 0xc41ea8,
      click_func: () => onRecord(),
    })
    createWidget(widget.BUTTON, {
      x: 224,
      y: 442,
      w: 180,
      h: 46,
      radius: 16,
      text: 'SYNC',
      text_size: 20,
      color: 0x000000,
      normal_color: CYAN,
      press_color: 0x00b8c8,
      click_func: () => sendPing(true),
    })
    today = loadJson('life.today')
    queue = loadJson('life.queue')
    if (!Array.isArray(queue)) queue = []
    syncAt = Number(localStorage.getItem('life.sync', '0')) || 0
    render()
    recorder = create(id.RECORDER)
    recorder.setFormat(codec.OPUS, { target_file: MEMO_PATH })
    recorder.addEventListener(recorder.event.START, () => {
      started = true
      setMemo('Recording... tap to stop')
    })
    recorder.addEventListener(recorder.event.STOP, () => {
      started = false
      armed = false
      if (recTimer) {
        stopTimer(recTimer)
        recTimer = 0
      }
      sendVoice()
    })
    createConnect(onData)
    addListener((up) => {
      if (!pageAlive) return
      if (up) {
        sendFrame(TYPE_OPEN)
        sendPing(true)
      } else {
        setOnline(false)
      }
    })
    if (!connectStatus()) setOnline(false)
    sendFrame(TYPE_OPEN)
    sendPing(true)
    pingTimer = createSysTimer(true, PING_MS, () => sendPing(false))
  },
  onDestroy() {
    pageAlive = false
    clearTimers()
    if ((armed || started) && recorder) {
      armed = false
      started = false
      recorder.stop()
    }
    sendFrame(TYPE_CLOSE)
  },
})
