export function enqueue(queue, item) {
  return (queue || []).concat([item])
}

export function removeSent(queue, sentItems) {
  const ids = new Set((sentItems || []).map((item) => item.clientId))
  return (queue || []).filter((item) => !ids.has(item.clientId))
}

export function applyPending(today, queue) {
  const base = today && typeof today === 'object' ? today : { habits: [], wants: [] }
  const habits = (base.habits || []).map((habit) => ({ ...habit }))
  for (const item of queue || []) {
    if (!item || item.op !== 'toggle') continue
    for (let i = 0; i < habits.length; i++) {
      if (habits[i].id === item.id) habits[i].done = !habits[i].done
    }
  }
  return { ...base, habits, wants: base.wants || [] }
}

export function newClientId(now, counter) {
  return now.toString(36) + '-' + counter
}
