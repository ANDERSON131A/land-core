'use strict';
// Icon path table ported from the retired prototype markup.

export const paths = {
  loop: 'M3 12a7 7 0 0 1 7-7h10m-4-4 4 4-4 4M21 12a7 7 0 0 1-7 7H4m4-4-4 4 4 4',
  sun: 'M17 12a5 5 0 1 1-10 0 5 5 0 1 1 10 0M12 1v3m0 16v3M1 12h3m16 0h3M4 4l2 2m12 12 2 2M4 20l-2-2M18 6l2-2',
  skip: 'M5 5l10 7-10 7ZM19 5v14',
  reset: 'M3 11a9 9 0 1 1 2 7M3 4v7h7',
  settings: 'M3 7h6m4 0h8M3 17h12m4 0h2M13 7a2 2 0 1 1-4 0 2 2 0 1 1 4 0M19 17a2 2 0 1 1-4 0 2 2 0 1 1 4 0',
  pointer: 'M4 3l16 8-7 2-2 7zM14 14l6 6',
  map: 'M3 5l6-2 6 3 6-2v15l-6 2-6-3-6 2ZM9 3v15m6-12v15',
  plus: 'M5 12h14M12 5v14',
  minus: 'M5 12h14',
  focus: 'M8 4H4v4m12-4h4v4M4 16v4h4m8 0h4v-4M15 12a3 3 0 1 1-4 0 3 3 0 0 1 4 0',
  layers: 'M2 7l10-5 10 5-10 5zM2 12l10 5 10-5M2 17l10 5 10-5',
  coin: 'M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M12 7l4 5-4 5-4-5Z',
  pulse: 'M2 12h5l3-9 4 18 3-9h5',
  x: 'M5 5l14 14M5 19 19 5',
  warn: 'M12 3 2 21h20ZM12 10v4m0 3v.2',
  check: 'M4 12l5 5L20 6',
  play: 'M7 4l12 8-12 8Z',
  pause: 'M8 5v14M16 5v14',
  arrow: 'M4 12h16m-6-6 6 6-6 6',
  tv: 'M2 5h20v12H4a2 2 0 0 1-2-2Zm6 16h8M10 9l5 3-5 3Z',
};

/** Group-wrapped icon matching the old `<i data-i>` replacement. */
export function Ic({ k, className }) {
  return (
    <span className={'group' + (className ? ' ' + className : '')} aria-hidden="true">
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d={paths[k]} /></svg>
    </span>
  );
}

/** Bare svg for buttons that size the svg directly (header, play, step). */
export function Svg({ k, sw = 1.8 }) {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width={sw} stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d={paths[k]} /></svg>
  );
}
