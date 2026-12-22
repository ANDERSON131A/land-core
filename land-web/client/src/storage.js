'use strict';
// sessionStorage can throw in restricted browser contexts (tracking
// prevention, privacy modes). Fall back to an in-memory map so the app
// keeps working; a reload then simply starts a fresh sandbox.
const memory = new Map();

export const storage = {
  get(key) {
    try { return sessionStorage.getItem(key); } catch { return memory.get(key) ?? null; }
  },
  set(key, value) {
    try { sessionStorage.setItem(key, value); } catch { memory.set(key, value); }
  },
  remove(key) {
    try { sessionStorage.removeItem(key); } catch { memory.delete(key); }
  },
};
