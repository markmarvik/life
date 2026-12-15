import test from 'node:test'
import assert from 'node:assert/strict'
import { enqueue, removeSent, newClientId } from '../page/queue.js'
import { withPending } from '../page/model.js'

const today = {
  date: '2026-12-15',
  habits: [
    { id: 'h1', name: 'Gym', done: false, streak: 3 },
    { id: 'h2', name: 'Read', done: true, streak: 1 },
  ],
  wants: [{ id: 'w1', title: 'Milk', due: '' }],
}

test('enqueue appends and keeps the previous list', () => {
  const queue = [{ clientId: 'a', op: 'toggle', id: 'h1' }]
  const next = enqueue(queue, { clientId: 'b', op: 'toggle', id: 'h2' })
  assert.deepEqual(queue, [{ clientId: 'a', op: 'toggle', id: 'h1' }])
  assert.deepEqual(next, [
    { clientId: 'a', op: 'toggle', id: 'h1' },
    { clientId: 'b', op: 'toggle', id: 'h2' },
  ])
})

test('removeSent drops only the sent clientIds', () => {
  const queue = [
    { clientId: 'a', op: 'toggle', id: 'h1' },
    { clientId: 'b', op: 'toggle', id: 'h2' },
    { clientId: 'c', op: 'toggle', id: 'h1' },
  ]
  const left = removeSent(queue, [
    { clientId: 'a', op: 'toggle', id: 'h1' },
    { clientId: 'c', op: 'toggle', id: 'h1' },
  ])
  assert.deepEqual(left, [{ clientId: 'b', op: 'toggle', id: 'h2' }])
  assert.equal(queue.length, 3)
  assert.deepEqual(removeSent(left, []), left)
})

test('withPending flips each pending toggle on the server list', () => {
  const once = withPending(today, [{ clientId: 'a', op: 'toggle', id: 'h1' }])
  assert.equal(once.habits[0].done, true)
  assert.equal(once.habits[1].done, true)
  assert.equal(today.habits[0].done, false)
  assert.equal(once.date, '2026-12-15')
  assert.equal(once.wants[0].title, 'Milk')
  const twice = withPending(today, [
    { clientId: 'a', op: 'toggle', id: 'h1' },
    { clientId: 'b', op: 'toggle', id: 'h1' },
  ])
  assert.equal(twice.habits[0].done, false)
  const other = withPending(today, [{ clientId: 'a', op: 'toggle', id: 'missing' }])
  assert.equal(other.habits[0].done, false)
  assert.equal(withPending(today, []).habits[0].done, false)
})

test('newClientId', () => {
  assert.equal(newClientId(36, 2), '10-2')
  const now = Date.parse('2026-12-15T00:00:00Z')
  assert.equal(newClientId(now, 4), now.toString(36) + '-4')
})
