import * as L from './layout.js'
import { sections, progress, withPending } from './model.js'
import { act } from './link.js'
import {
  background, header, scrollArea, listRows, nav, dots, swipeNav, stopSwipe, setText, statusText,
  watch, CYAN, MAGENTA, DIM,
} from './ui.js'

const TOP = L.TOP + 76
let head = null
let view = null
let unsubscribe = null
let signature = ''
let drawn = []

function habitLabel(h) {
  const mark = h.done ? '[x]' : h.skipped ? '[-]' : '[ ]'
  const streak = h.streak == null || h.streak === '' ? '' : '  ' + h.streak
  return mark + ' ' + (h.name || '') + streak
}

function rowsFor(state) {
  const today = withPending(state.today, state.queue)
  const rows = []
  for (const section of sections(today)) {
    rows.push({ header: section.title })
    for (const item of section.items) {
      if (section.kind === 'habit') {
        rows.push({ label: habitLabel(item), id: item.id, op: 'toggle', color: item.done ? MAGENTA : CYAN })
      } else {
        const mark = item.skipped ? '[-] ' : '[ ] '
        rows.push({ label: mark + (item.title || ''), id: item.id, op: 'done', color: DIM })
      }
    }
  }
  if (!rows.length) rows.push({ header: state.online ? 'NOTHING FOR TODAY' : 'WAITING FOR LIFE' })
  return { rows, today }
}

function clear() {
  for (const d of drawn) view.deleteWidget(d.widget)
  drawn = []
}

function render(state) {
  if (!head) return
  const { rows, today } = rowsFor(state)
  setText(head.title, 'TODAY ' + progress(today))
  setText(head.sub, statusText(state))
  const sig = JSON.stringify(rows)
  if (sig === signature) return
  signature = sig
  clear()
  drawn = listRows(view, rows, (row) => {
    if (row.id != null) act(row.op, row.id)
  }, TOP).widgets
}

Page({
  build() {
    background()
    head = header('TODAY', '')
    view = scrollArea(TOP, L.NAV_H + L.BOTTOM + 16)
    dots(0)
    nav(0)
    swipeNav(0)
    signature = ''
    drawn = []
    unsubscribe = watch(render)
  },
  onDestroy() {
    if (unsubscribe) unsubscribe()
    unsubscribe = null
    head = null
    stopSwipe()
  },
})
