import * as L from './layout.js'
import { openItems, withPending } from './model.js'
import { act } from './link.js'
import {
  background, header, scrollArea, listRows, nav, dots, swipeNav, stopSwipe, setText, statusText, button,
  watch, CYAN, MAGENTA, YELLOW,
} from './ui.js'

const TOP = L.TOP + 76
const FOOT = L.NAV_H + L.BOTTOM + 84
let head = null
let view = null
let submit = null
let unsubscribe = null
let signature = ''
let drawn = []

function clear() {
  for (const d of drawn) view.deleteWidget(d.widget)
  drawn = []
}

function render(state) {
  if (!head) return
  const review = withPending(state.review || state.today, state.queue)
  const open = openItems(review)
  const reviewed = !!(state.review && state.review.reviewed) || state.queue.some((q) => q.op === 'submit')
  setText(head.title, 'EVENING REVIEW')
  setText(head.sub, (reviewed ? 'REVIEWED  ' : open.length + ' OPEN  ') + statusText(state))
  const rows = []
  for (const item of open) {
    const name = item.name || item.title || ''
    rows.push({ header: (item.kind === 'want' ? 'WANT  ' : '') + name })
    rows.push({ label: '[x] DONE', id: item.id, op: 'done', color: CYAN })
    rows.push({ label: '[-] SKIP', id: item.id, op: 'skip', color: YELLOW })
  }
  if (!open.length) rows.push({ header: reviewed ? 'REVIEW SAVED' : 'ALL CLEAR' })
  const sig = JSON.stringify(rows)
  if (sig !== signature) {
    signature = sig
    clear()
    drawn = listRows(view, rows, (row) => {
      if (row.id != null) act(row.op, row.id)
    }, TOP).widgets
  }
}

Page({
  build() {
    background()
    head = header('EVENING REVIEW', '')
    view = scrollArea(TOP, FOOT)
    const y = L.H - FOOT + 6
    const x = L.safeX(y, 48)
    submit = button(null, x, y, L.W - 2 * x, 48, 'SUBMIT REVIEW', MAGENTA, () => act('submit', null))
    dots(1)
    nav(1)
    swipeNav(1)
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
