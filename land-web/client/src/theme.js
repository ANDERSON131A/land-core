'use strict';
// Single source of truth for colors: injected into :root as CSS custom
// properties and imported by the canvas renderer, so the map and the panels
// can never drift apart.

export const theme = {
  ink: '#0d1b17',
  panel: '#152220',
  panelSoft: '#1b2a27',
  line: '#24473a',
  text: '#f2f7f5',
  sub: '#9fb0aa',
  mint: '#5ff0bd',
  mintDeep: '#2fae86',
  gold: '#ffd16e',
  red: '#ff8d80',
  blue: '#7ce6ff',
  own: '#7fd8d2',
  playerA: '#b9a2ff',
  playerB: '#ffb160',
  playerC: '#77c8ff',
  danger: '#c31e32',
  warnBg: '#332829',
  okBg: '#1d3a31',
};

export function applyTheme() {
  const root = document.documentElement.style;
  for (const [key, value] of Object.entries(theme)) {
    root.setProperty('--' + key.replace(/[A-Z]/g, c => '-' + c.toLowerCase()), value);
  }
  root.setProperty('--font-mono', '"JetBrains Mono", ui-monospace, Consolas, monospace');
}

export const playerColors = {
  Mika: '#ffb160', Kuro: '#c19aff', Sora: '#77c8ff',
  Rin: '#bc9aff', Yuki: '#66d7ff', Nao: '#ff8d73', me: '#ffda6a',
};

export const fallbackColor = '#9aa7ad';
