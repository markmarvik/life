
import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import * as L from '../page/layout.js'

test('bip max geometry matches the 432x514 target with corner radius 106', () => {
  assert.equal(L.W, 432)
  assert.equal(L.H, 514)
  assert.equal(L.RADIUS, 106)
  assert.equal(L.cornerInset(0), 106)
  assert.equal(L.cornerInset(L.H), 106)
  assert.equal(L.cornerInset(106), 0)
  assert.equal(L.cornerInset(257), 0)
})

function inside(x, y, w, h) {
  for (const [px, py] of [[x, y], [x + w, y], [x, y + h], [x + w, y + h]]) {
    assert.ok(px >= 0 && px <= L.W && py >= 0 && py <= L.H, 'off screen ' + [px, py])
    const cx = px < L.RADIUS ? L.RADIUS : px > L.W - L.RADIUS ? L.W - L.RADIUS : px
    const cy = py < L.RADIUS ? L.RADIUS : py > L.H - L.RADIUS ? L.H - L.RADIUS : py
    const dx = px - cx
    const dy = py - cy
    assert.ok(dx * dx + dy * dy <= L.RADIUS * L.RADIUS, 'corner clip ' + [px, py])
  }
}

test('header, nav and page dots sit inside the rounded corners', () => {
  const hx = L.safeX(L.TOP, 40)
  inside(hx, L.TOP, L.W - 2 * hx, 42)
  const sx = L.safeX(L.TOP + 42, 30)
  inside(sx, L.TOP + 42, L.W - 2 * sx, 30)
  const y = L.H - L.NAV_H - L.BOTTOM + 6
  const x0 = L.safeX(y, 44)
  const w = Math.floor((L.W - 2 * x0 - 18) / 4)
  for (let i = 0; i < 4; i++) inside(x0 + i * (w + 6), y, w, 44)
  assert.ok(w >= 70, 'nav button width ' + w)
  assert.ok(y + 44 <= L.H - 20)
})

test('list rows in the scroll area keep a readable width and stay inside corners', () => {
  const top = L.TOP + 76
  for (let y = 4; y < 2000; y += 20) {
    const screenY = top + y
    if (screenY > L.H - L.NAV_H - L.BOTTOM - 16) break
    const x = L.safeX(screenY, L.ROW_H - 8)
    assert.ok(L.W - 2 * x >= 300, 'row width ' + (L.W - 2 * x) + ' at ' + screenY)
    inside(x, Math.max(screenY, 0), L.W - 2 * x, L.ROW_H - 8)
  }
  const x = L.safeX(top + 4, L.ROW_H - 8)
  assert.equal(x, L.SIDE)
})

test('font sizes follow the readable guideline sizes', () => {
  assert.ok(L.TITLE >= 30)
  assert.ok(L.BODY >= 24)
  assert.ok(L.SMALL >= 20)
  assert.ok(L.ROW_H >= L.BODY + 24)
})

test('four pages are registered and each has navigation', () => {
  const app = JSON.parse(fs.readFileSync(new URL('../app.json', import.meta.url)))
  assert.deepEqual(app.targets.default.module.page.pages, L.PAGES)
  assert.equal(app.targets.default.platforms[0].deviceSource, 11206915)
  assert.equal(app.app.appId, 28480)
  for (const page of L.PAGES) {
    const src = fs.readFileSync(new URL('../' + page + '.js', import.meta.url), 'utf8')
    assert.match(src, /nav\([0-3]\)/)
    assert.match(src, /dots\([0-3]\)/)
    assert.match(src, /swipeNav\([0-3]\)/)
  }
})
