import { align, prop, text_style } from '@zos/ui'
import { create, id, codec } from '@zos/media'
import { readFileSync } from '@zos/fs'
import { createSysTimer, stopTimer } from '@zos/timer'
import * as L from './layout.js'
import { sendMemoFile, clearMemo } from './link.js'
import {
  background, header, nav, dots, swipeNav, stopSwipe, setText, statusText, button, text,
  watch, CYAN, MAGENTA,
} from './ui.js'

const REC_MS = 10000
const by0 = L.H - L.NAV_H - L.BOTTOM - 80
const MEMO_PATH = 'data://life-memo.opus'
let head = null
let line = null
let transcript = null
let recordBtn = null
let recorder = null
let recording = false
let recTimer = 0
let unsubscribe = null

function render(state) {
  if (!head) return
  setText(head.sub, statusText(state))
  if (recording) return
  setText(line, state.memoStatus || (state.transcript ? 'TRANSCRIPT' : 'TAP RECORD, UP TO 10 S'))
  setText(transcript, state.transcript || '')
}

function stopRec() {
  if (!recording) return
  recording = false
  if (recTimer) {
    stopTimer(recTimer)
    recTimer = 0
  }
  if (recorder) recorder.stop()
  if (recordBtn) setText(recordBtn, 'RECORD')
}

function onRecord() {
  if (!recorder) return
  if (recording) {
    stopRec()
    return
  }
  clearMemo()
  recording = true
  setText(recordBtn, 'STOP')
  setText(line, 'RECORDING... TAP TO STOP')
  setText(transcript, '')
  recorder.start()
  recTimer = createSysTimer(false, REC_MS, () => {
    recTimer = 0
    stopRec()
  })
}

Page({
  build() {
    background()
    head = header('VOICE MEMO', '')
    const x = L.safeX(L.TOP + 80, 40)
    line = text(null, x, L.TOP + 80, L.W - 2 * x, 36, L.SMALL, CYAN, align.CENTER_H)
    const tTop = L.TOP + 124
    const tx = L.safeX(tTop, 40)
    transcript = text(null, tx, tTop, L.W - 2 * tx, 180, L.BODY, 0xffffff, align.CENTER_H)
    transcript.setProperty(prop.MORE, { text_style: text_style.WRAP })
    const by = by0
    const bx = L.safeX(by, 64)
    recordBtn = button(null, bx, by, L.W - 2 * bx, 64, 'RECORD', MAGENTA, () => onRecord())
    dots(2)
    nav(2)
    swipeNav(2)
    try {
      recorder = create(id.RECORDER)
      recorder.setFormat(codec.OPUS, { target_file: MEMO_PATH })
    } catch (e) {
      recorder = null
    }
    if (recorder) recorder.addEventListener(recorder.event.STOP, () => {
      recording = false
      let raw = null
      try {
        raw = readFileSync({ path: MEMO_PATH })
      } catch (e) {
        raw = null
      }
      sendMemoFile(raw)
    })
    unsubscribe = watch(render)
  },
  onDestroy() {
    if (unsubscribe) unsubscribe()
    unsubscribe = null
    head = null
    if (recording) stopRec()
    stopSwipe()
  },
})
