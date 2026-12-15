export function habitsOf(today) {
  return (today && today.habits) || []
}

export function wantsOf(today) {
  return (today && today.wants) || []
}

export function isCheckin(habit) {
  return habit.group === 'checkin' || /^cat_(read|strength|no_smoking)$/.test(String(habit.id))
}

export function sections(today) {
  const habits = habitsOf(today)
  const checkins = habits.filter(isCheckin)
  const rest = habits.filter((h) => !isCheckin(h))
  const wants = wantsOf(today)
  const out = []
  if (checkins.length) out.push({ title: 'CHECK-INS', kind: 'habit', items: checkins })
  if (rest.length) out.push({ title: 'HABITS', kind: 'habit', items: rest })
  if (wants.length) out.push({ title: 'WANTS', kind: 'want', items: wants })
  return out
}

export function progress(today) {
  const habits = habitsOf(today)
  const done = habits.filter((h) => h.done).length
  return done + '/' + habits.length
}

function flipPending(view, queue) {
  for (const item of queue || []) {
    if (!item) continue
    if (item.op === 'toggle') {
      for (const h of view.habits) if (h.id === item.id) h.done = !h.done
    } else if (item.op === 'done' || item.op === 'skip') {
      const key = item.op === 'done' ? 'done' : 'skipped'
      for (const h of view.habits) if (h.id === item.id) h[key] = true
      for (const w of view.wants) if (w.id === item.id) w[key] = true
    }
  }
  return view
}

export function withPending(data, queue) {
  const base = data && typeof data === 'object' ? data : {}
  const view = {
    ...base,
    habits: (base.habits || []).map((h) => ({ ...h })),
    wants: (base.wants || []).map((w) => ({ ...w })),
  }
  return flipPending(view, queue)
}

export function openItems(review) {
  const view = review && typeof review === 'object' ? review : {}
  const habits = (view.habits || []).filter((h) => !h.done && !h.skipped).map((h) => ({ ...h, kind: 'habit' }))
  const wants = (view.wants || []).filter((w) => !w.skipped).map((w) => ({ ...w, name: w.title, kind: 'want' }))
  return habits.concat(wants)
}

export function wireItem(item) {
  const out = { clientId: item.clientId, op: item.op }
  if (item.id != null) out.id = item.id
  if (item.text != null) out.text = item.text
  return out
}
