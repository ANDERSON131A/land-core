'use strict';
// Shared mutable registry so tv.js can register its tour driver without a
// top-level write into a module that is still initializing (import cycle).
export const tourHooks = {};
