'use strict';
import './styles.css';
import './components.jsx';
import * as api from './api.js';
import { game, events, feedCursor, applyState, busy, demo } from './store.js';
import { updateGame, start } from './actions.js';

// Dev/test handle: ES modules are isolated from console evaluation.
window.landcore = { ...api, game, events, feedCursor, applyState, updateGame, start, busy, demo };
window.addEventListener('unhandledrejection', e => { window.__rej = String(e.reason); });
