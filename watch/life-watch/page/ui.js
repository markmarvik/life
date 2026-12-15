import { createWidget, widget, align, prop, text_style } from '@zos/ui'
import { push } from '@zos/router'
import { onGesture, offGesture, GESTURE_LEFT, GESTURE_RIGHT } from '@zos/interaction'
import * as L from './layout.js'
import { subscribe, start, getState } from './link.js'

export const CYAN = 0x00f0ff
export const MAGENTA = 0xff2bd6
export const YELLOW = 0xffd000
export const BG = 0x000000
export const PANEL = 0x07141c
export const PRESS = 0x123848
export const DIM = 0x7a8a99

const NAMES = ['TODAY', 'REVIEW', 'MEMO', 'SYNC']

export function background() {
  createWidget(widget.FILL_RECT, { x: 0, y: 0, w: L.W, h: L.H, color: BG })
}

export function text(parent, x, y, w, h, size, color, alignH) {
  const host = parent || { createWidget }
  return host.createWidget(widget.TEXT, {
    x, y, w, h, color, text_size: size, text: '',
    align_h: alignH == null ? align.LEFT : alignH,
    align_v: align.CENTER_V,
    text_style: text_style.ELLIPSIS,
  })
}

export function setText(w, t) {
  if (w) w.setProperty(prop.TEXT, t == null ? '' : String(t))
}

export function header(title, sub) {
  const x = L.safeX(L.TOP, 40)
  const t = text(null, x, L.TOP, L.W - 2 * x, 42, L.TITLE, MAGENTA, align.CENTER_H)
  setText(t, title)
  const sx = L.safeX(L.TOP + 42, 30)
  const s = text(null, sx, L.TOP + 42, L.W - 2 * sx, 30, L.SMALL, YELLOW, align.CENTER_H)
  setText(s, sub)
  return { title: t, sub: s }
}

export function button(parent, x, y, w, h, label, color, onClick, size) {
  const host = parent || { createWidget }
  return host.createWidget(widget.BUTTON, {
    x, y, w, h, radius: 14, text: label, text_size: size || L.BODY,
    color, normal_color: PANEL, press_color: PRESS,
    click_func: onClick,
  })
}

export function scrollArea(top, bottom) {
  return createWidget(widget.VIEW_CONTAINER, {
    x: 0, y: top, w: L.W, h: L.H - top - bottom, scroll_enable: 1,
  })
}

export function listRows(view, rows, onTap, top) {
  top = top || 0
  const widgets = []
  let y = 4
  for (const row of rows) {
    const x = L.safeX(top + y, row.header ? 36 : L.ROW_H - 8)
    if (row.header) {
      const t = text(view, x, y, L.W - 2 * x, 36, L.SMALL, YELLOW, align.LEFT)
      setText(t, row.header)
      widgets.push({ row, widget: t, y, h: 36 })
      y += 40
      continue
    }
    const b = button(view, x, y, L.W - 2 * x, L.ROW_H - 8, row.label, row.color || CYAN, () => onTap(row))
    widgets.push({ row, widget: b, y, h: L.ROW_H - 8 })
    y += L.ROW_H
  }
  return { widgets, height: y }
}

export function nav(index) {
  const y = L.H - L.NAV_H - L.BOTTOM + 6
  const x0 = L.safeX(y, 44)
  const gap = 6
  const w = Math.floor((L.W - 2 * x0 - gap * 3) / 4)
  for (let i = 0; i < 4; i++) {
    const b = button(null, x0 + i * (w + gap), y, w, 44, NAMES[i], i === index ? CYAN : DIM, () => go(i), 18)
  }
}

export function go(index) {
  push({ url: L.PAGES[index] })
}

export function swipeNav(index) {
  onGesture({
    callback: (event) => {
      if (event === GESTURE_LEFT && index < 3) go(index + 1)
      else if (event === GESTURE_RIGHT && index > 0) go(index - 1)
      return (event === GESTURE_LEFT && index < 3) || (event === GESTURE_RIGHT && index > 0)
    },
  })
}

export function stopSwipe() {
  offGesture()
}

export function dots(index) {
  const size = 10
  const gap = 12
  const total = 4 * size + 3 * gap
  const y = L.H - L.NAV_H - L.BOTTOM - 2
  for (let i = 0; i < 4; i++) {
    createWidget(widget.FILL_RECT, {
      x: Math.round((L.W - total) / 2 + i * (size + gap)), y, w: size, h: size, radius: size / 2,
      color: i === index ? CYAN : 0x2a3a48,
    })
  }
}

export function pad(n) {
  return (n < 10 ? '0' : '') + n
}

export function clock(ms) {
  if (!ms) return '--:--'
  const d = new Date(ms)
  return pad(d.getHours()) + ':' + pad(d.getMinutes())
}

export function statusText(state) {
  const parts = [state.online ? 'LIFE // CONNECTED' : 'LIFE // OFFLINE', 'SYNC ' + clock(state.syncAt)]
  if (state.queue.length) parts.push('Q' + state.queue.length)
  return parts.join('  ')
}

export function watch(render) {
  start()
  return subscribe(render)
}

export { getState }
