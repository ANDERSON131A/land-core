'use strict';
import { game } from './store.js';

const base = '/api/sandboxes';

async function call(path, body, method = 'POST') {
  const response = await fetch(base + path, {
    method,
    headers: body === undefined ? {} : { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (!response.ok) {
    throw new Error(response.status === 404 ? '沙盒已關閉，請重置。' : '服務連線失敗，請重試。');
  }
  return response.json();
}

export const createGame = (scenario, program = 'manual', round = 1, policy) =>
  call('', policy ? { scenario, program, round, policy } : { scenario, program, round });

export const readGame = id => call('/' + id, undefined, 'GET');
export const removeGame = id => call('/' + id, undefined, 'DELETE');
export const preview = intent => call(`/${game.value.id}/preview`, intent);
export const confirmQuote = ({ quoteId, requestId }) => call(`/${game.value.id}/commands`, { quoteId, requestId });
export const negotiate = (type, details) =>
  call(`/${game.value.id}/commands`, { type, ...details, requestId: crypto.randomUUID() });
export const advance = payload => call(`/${game.value.id}/advance`, payload);
export const eventsAfter = after => call(`/${game.value.id}/events?after=${after}`, undefined, 'GET');
