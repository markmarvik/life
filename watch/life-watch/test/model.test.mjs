
import test from 'node:test'
import assert from 'node:assert/strict'
import { sections, progress, withPending, openItems, wireItem } from '../page/model.js'

const today = {
  date: '2026-12-15',
  habits: [
    { id: 'cat_read', name: 'Read before bed', done: false, group: 'checkin' },
    { id: 'cat_strength', name: 'Strength training', done: true, group: 'checkin' },
    { id: 'cat_no_smoking', name: 'No smoking', done: false, group: 'checkin' },
    { id: 'h1', name: 'Walk', done: true, group: 'habit' },
    { id: 'h2', name: 'Meditate', done: false, group: 'habit', skipped: true },
  ],
  wants: [{ id: 'w1', title: 'Call mum' }, { id: 'w2', title: 'Pay rent', skipped: true }],
}

test('today groups check-ins, habits and wants', () => {
  const s = sections(today)
  assert.deepEqual(s.map((x) => x.title), ['CHECK-INS', 'HABITS', 'WANTS'])
  assert.deepEqual(s[0].items.map((x) => x.id), ['cat_read', 'cat_strength', 'cat_no_smoking'])
  assert.equal(progress(today), '2/5')
})

test('check-ins are recognised by id when group is missing', () => {
  const s = sections({ habits: [{ id: 'cat_read', name: 'Read' }, { id: 'x', name: 'X' }] })
  assert.deepEqual(s.map((x) => x.title), ['CHECK-INS', 'HABITS'])
})

test('queued done and skip show immediately and do not mutate the cache', () => {
  const view = withPending(today, [
    { clientId: 'a', op: 'done', id: 'cat_read' },
    { clientId: 'b', op: 'skip', id: 'h1' },
    { clientId: 'c', op: 'done', id: 'w1' },
  ])
  assert.equal(view.habits[0].done, true)
  assert.equal(view.habits[3].skipped, true)
  assert.equal(view.wants[0].done, true)
  assert.equal(today.habits[0].done, false)
})

test('review lists only open items', () => {
  const open = openItems(withPending(today, [{ clientId: 'a', op: 'skip', id: 'cat_read' }]))
  assert.deepEqual(open.map((x) => x.id), ['cat_no_smoking', 'w1'])
  assert.equal(open[1].name, 'Call mum')
  assert.equal(open[1].kind, 'want')
})

test('wire items carry clientId, op and id only', () => {
  assert.deepEqual(wireItem({ clientId: 'a', op: 'skip', id: 'h1', extra: 1 }), { clientId: 'a', op: 'skip', id: 'h1' })
  assert.deepEqual(wireItem({ clientId: 's', op: 'submit' }), { clientId: 's', op: 'submit' })
})
