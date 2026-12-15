export const W = 432
export const H = 514
export const RADIUS = 106
export const SIDE = 28
export const TOP = 56
export const BOTTOM = 28
export const NAV_H = 56
export const ROW_H = 64
export const HEADER_H = 96
export const TITLE = 32
export const BODY = 26
export const SMALL = 20

export function cornerInset(y) {
  const r = RADIUS
  const d = y < r ? r - y : y > H - r ? y - (H - r) : 0
  if (d <= 0) return 0
  return Math.ceil(r - Math.sqrt(r * r - d * d))
}

export function safeX(y, h) {
  return Math.max(SIDE, cornerInset(y) + 6, cornerInset(y + h) + 6)
}

export const PAGES = ['page/index', 'page/review', 'page/memo', 'page/status']
