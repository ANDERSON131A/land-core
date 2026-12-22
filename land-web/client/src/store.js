'use strict';
import { signal, computed } from '@preact/signals';
import { eventsAfter } from './api.js';
import { playerColors, fallbackColor } from './theme.js';

// Core sandbox snapshot from the server. `eventCount` is the authoritative
// total; the rendered event list accumulates incrementally and is capped.
export const game = signal(null);

export const lands = computed(() => {
  let mine = 0;
  return (game.value?.lands ?? []).map(p => ({
    ...p,
    col: p.mine ? '#5ff0bd' : (playerColors[p.owner] ?? fallbackColor),
    label: p.mine ? '我的 #' + String(++mine).padStart(2, '0') : p.owner,
  }));
});
export const plots = computed(() => lands.value.filter(p => p.mine));
export const current = () => plots.value.find(p => p.id === selected.value);

export const quote = signal(null);
export const busy = signal(true);
export const mode = signal('new');
export const playing = signal(false);
export const speed = signal(1);
export const filter = signal('all');
export const demo = signal(null);
export const center = signal({ x: 0, z: 0 });
export const radius = signal(5);
export const selected = signal(null);
export const hover = signal(null);
export const toastText = signal(null);

export const events = signal([]);
export const feedCursor = signal(0);

export const dialog = signal(null);   // {type, payload}
export const inspect = signal(null);  // clicked territory info card

export const applyState = data => {
  game.value = data;
  const plot = plots.value.find(p => p.id === selected.value);
  selected.value = data.territoryId || plot?.id || plots.value[0]?.id || null;
  syncEvents();
};

async function syncEvents() {
  const fresh = game.peek();
  const total = fresh.eventCount ?? 0;
  if (events.peek().length >= total) return;
  try {
    const page = await eventsAfter(feedCursor.value);
    const merged = [...events.peek(), ...page].slice(-180);
    const last = page.at(-1);
    feedCursor.value = last ? last.sequence : feedCursor.value;
    events.value = merged;
  } catch {
    /* transient feed failure keeps the previous window */
  }
}
