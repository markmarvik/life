export function enqueue(queue, item) {
  return (queue || []).concat([item])
}

export function removeSent(queue, sentItems) {
  const ids = new Set((sentItems || []).map((item) => item.clientId))
  return (queue || []).filter((item) => !ids.has(item.clientId))
}

export function newClientId(now, counter) {
  return now.toString(36) + '-' + counter
}
