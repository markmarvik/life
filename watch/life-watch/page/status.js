import { align } from '@zos/ui'
import { connectStatus } from '@zos/ble'
import * as L from './layout.js'
import { sync } from './link.js'
import {
  background, header, nav, dots, swipeNav, stopSwipe, setText, clock, button, text,
  watch, CYAN, MAGENTA, YELLOW,
} from './ui.js'

let head = null
let lines = []
let unsubscribe = null

function render(state) {
  if (!head) return
  setText(head.sub, 'APP 28480')
  const ble = connectStatus() ? 'PHONE LINK UP' : 'PHONE LINK DOWN'
  const rows = [
    state.online ? 'LIFE // CONNECTED' : 'LIFE // OFFLINE',
    ble,
    'LAST SYNC ' + clock(state.syncAt),
    'QUEUED ' + state.queue.length,
    'SPEECH ' + (state.stt ? state.stt.toUpperCase() : '--'),
  ]
  lines.forEach((w, i) => {
    setText(w, rows[i])
  })
}

Page({
  build() {
    background()
    head = header('SYNC', '')
    lines = []
    const colors = [CYAN, YELLOW, YELLOW, YELLOW, YELLOW]
    for (let i = 0; i < 5; i++) {
      const y = L.TOP + 84 + i * 40
      const x = L.safeX(y, 38)
      lines.push(text(null, x, y, L.W - 2 * x, 38, i === 0 ? L.BODY + 2 : L.BODY, colors[i], align.CENTER_H))
    }
    const by = L.H - L.NAV_H - L.BOTTOM - 76
    const bx = L.safeX(by, 60)
    button(null, bx, by, L.W - 2 * bx, 60, 'SYNC NOW', MAGENTA, () => sync())
    dots(3)
    nav(3)
    swipeNav(3)
    unsubscribe = watch(render)
  },
  onDestroy() {
    if (unsubscribe) unsubscribe()
    unsubscribe = null
    head = null
    stopSwipe()
  },
})
