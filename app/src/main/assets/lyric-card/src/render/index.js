// Public render API. Renders a card onto a canvas at any scale.
import { parseLyrics } from '../lyrics.js';
import { rubySegments } from '../ruby.js';
import { cardPalette, resolveDark, hexToOklch, FALLBACK_SEED } from '../color.js';
import { W, preset, makeDefaultCover as defaultCoverCanvas } from './common.js';
import { TEMPLATES, BLUR_SIGMA, depthCrop } from './templates.js';

export const DESIGN_WIDTH = W;
export { BLUR_SIGMA, depthCrop };

const ALL_RATIOS = ['auto', '4:5', '9:16', '1:1'];
const PHOTO_RATIOS = ['9:16', '4:5', '1:1'];   // the photo templates need a fixed frame

// supports.style = the 忠实/柔和/鲜明/单色 control changes this template;
// supports.blur = it has a blur strength; supports.crop = the cover can be moved left/right.
export const TEMPLATE_INFO = {
  compact:   { label: '紧凑', defaultRatio: 'auto', ratios: ALL_RATIOS,   supports: { dark: true, style: true,  blur: false, crop: false, photoCover: false, progress: true,  qr: true,  date: true, note: false } },
  classic:   { label: '经典', defaultRatio: 'auto', ratios: ALL_RATIOS,   supports: { dark: true, style: true,  blur: false, crop: false, photoCover: false, progress: false, qr: true,  date: true, note: false } },
  immersive: { label: '沉浸', defaultRatio: '9:16', ratios: PHOTO_RATIOS, supports: { dark: true, style: false, blur: true,  crop: false, photoCover: true,  progress: true,  qr: false, date: true, note: false } },
  depth:     { label: '景深', defaultRatio: '9:16', ratios: PHOTO_RATIOS, supports: { dark: true, style: false, blur: true,  crop: true,  photoCover: true,  progress: true,  qr: false, date: true, note: false } },
  quiet:     { label: '留白', defaultRatio: 'auto', ratios: ALL_RATIOS,   supports: { dark: true, style: true,  blur: false, crop: false, photoCover: false, progress: true,  qr: false, date: true, note: true } },
};
export const TEMPLATE_ORDER = ['compact', 'classic', 'immersive', 'depth', 'quiet'];
export const BLUR_LEVELS = ['light', 'mid', 'heavy'];
export const LINE_GAPS = ['tight', 'normal', 'loose'];
export const LINE_GAP_MULT = { tight: 0.86, normal: 1, loose: 1.2 };

export const FONT_PRESETS = {
  sans: { label: '黑体' }, serif: { label: '明朝' }, round: { label: '圆体' }, hand: { label: '手写' }, custom: { label: '导入的字体' },
};

const RATIO_HEIGHT = { '4:5': 675, '9:16': 960, '1:1': 540 };
const EXTRA_DEFAULTS = {
  date: false, dateText: '', note: false, noteText: '', progress: false, cur: '01:52', dur: '04:05',
  qr: false, link: '', source: '',
};

/** Light/dark setting of one template; older saves stored booleans. */
export function modeOf(value) {
  if (value === true || value === 'dark') return 'dark';
  if (value === false || value === 'light') return 'light';
  return 'auto';
}

export function makeDefaultCover() {
  return defaultCoverCanvas();
}

export function prepareCover(source) {
  const width = source.naturalWidth || source.videoWidth || source.width;
  const height = source.naturalHeight || source.videoHeight || source.height;
  return { source, width, height };
}

/** What renderCard assumes when a caller has no cover analysis yet. */
export function fallbackAnalysis() {
  const o = hexToOklch(FALLBACK_SEED);
  return {
    swatches: [{ hex: FALLBACK_SEED, L: o.L, C: o.C, H: o.H, share: 1, role: 'base' }],
    defaultIndex: 0, accent: null, meanL: 0.5, focus: { x: 0.5, y: 0.5 },
    edges: { top: FALLBACK_SEED, bottom: FALLBACK_SEED },
  };
}

export function groupsOf(state) {
  return parseLyrics(state.lyrics || '', state.parseMode || 'bilingual');
}

/** The ratio a template will actually use (photo templates have no long-image mode). */
export function ratioFor(template, ratio) {
  const info = TEMPLATE_INFO[template] || TEMPLATE_INFO.compact;
  return info.ratios.includes(ratio) ? ratio : info.defaultRatio;
}

function normalize(state) {
  const dark = {};
  for (const t of TEMPLATE_ORDER) dark[t] = modeOf(state.dark?.[t]);
  const blur = { immersive: 'mid', depth: 'mid' };
  for (const t of ['immersive', 'depth']) if (BLUR_LEVELS.includes(state.blur?.[t])) blur[t] = state.blur[t];
  const depthX = typeof state.depthX === 'number' && Number.isFinite(state.depthX) ? Math.min(1, Math.max(0, state.depthX)) : null;
  const lineGap = LINE_GAPS.includes(state.lineGap) ? state.lineGap : 'normal';
  const watermark = state.watermark !== false;
  const showPhotoCover = state.showPhotoCover !== false;
  const signature = String(state.signature ?? '').trim().replace(/\s+/g, ' ').slice(0, 24) || 'Nova';
  let lyricRange = null;
  const rawRange = state.lyricRange;
  if (rawRange && Number.isInteger(rawRange.start) && Number.isInteger(rawRange.end)) {
    const a = Math.max(0, Math.min(rawRange.start, rawRange.end));
    const b = Math.max(0, Math.max(rawRange.start, rawRange.end));
    lyricRange = { start: a, end: b };
  }
  return {
    template: 'compact', title: '', artist: '', lyrics: '', parseMode: 'bilingual', focus: [], seed: FALLBACK_SEED,
    variant: 'content', font: 'sans', scale: 1, lineGap, watermark, showPhotoCover, align: 'left', showTrans: true, showRuby: true, ratio: 'auto',
    ...state,
    dark, blur, depthX, lineGap, watermark, showPhotoCover, signature, lyricRange,
    extras: { ...EXTRA_DEFAULTS, ...(state.extras || {}) },
  };
}

/** When a fixed ratio can't hold everything, drop the unfocused group farthest from the first focused one. */
function dropGroup(groups, focus) {
  const anchor = groups.find((g) => focus.has(g.idx))?.idx ?? 0;
  let worst = -1, dist = -1;
  groups.forEach((g, i) => {
    if (focus.has(g.idx)) return;
    const d = Math.abs(g.idx - anchor) + (g.idx > anchor ? 0.5 : 0);
    if (d > dist) { dist = d; worst = i; }
  });
  if (worst < 0) worst = groups.length - 1;
  return groups.filter((_, i) => i !== worst);
}

/** Find cover size, type scale and group list that fit a fixed ratio. */
function solve(ctx, env, T) {
  const base = Math.max(0.6, Math.min(1.5, Number(env.st.scale) || 1));
  const p = { fs: base, cover: T.coverMax, groups: env.groups, off: 0 };
  let h = T.layout(ctx, env, p, false);
  let dropped = 0;
  if (!env.H) return { p, h: Math.ceil(h), dropped };
  let guard = 0;
  while (h > env.H + 0.5 && guard++ < 120) {
    if (T.coverMin && p.cover > T.coverMin) p.cover = Math.max(T.coverMin, p.cover - 24);
    else if (p.fs > base * 0.72) p.fs = Math.max(base * 0.72, p.fs * 0.95);
    else if (p.groups.length > 1) { p.groups = dropGroup(p.groups, env.focus); dropped++; }
    else break;
    h = T.layout(ctx, env, p, false);
  }
  if (T.center && h < env.H) p.off = (env.H - h) / 2;
  return { p, h: env.H, dropped };
}

let measureCanvas = null;
let measureCtx = null;

function measureContext() {
  if (!measureCanvas) {
    measureCanvas = document.createElement('canvas');
    measureCanvas.width = 1;
    measureCanvas.height = 1;
  }
  if (!measureCtx) measureCtx = measureCanvas.getContext('2d');
  measureCtx.setTransform(1, 0, 0, 1, 0, 0);
  return measureCtx;
}

/**
 * Measure the current state once and return a reusable render plan.
 * The preview uses the plan's height to choose its CSS width before painting, so it never has to
 * render a full-size canvas twice, and the same plan is passed to renderCard to avoid solving again.
 */
export function planCard(state, assets, opts = {}) {
  const st = normalize(state);
  const name = TEMPLATES[st.template] ? st.template : 'compact';
  const T = TEMPLATES[name];
  const info = TEMPLATE_INFO[name];
  // os / ts: the original and translation as furigana segments (ruby folded into plain text when hidden).
  const showRuby = st.showRuby !== false;
  const allGroups = groupsOf(st).map((g, idx) => ({ ...g, idx, os: rubySegments(g.o, showRuby), ts: rubySegments(g.t, showRuby) }));
  let groups = allGroups;
  if (st.lyricRange && allGroups.length > 1) {
    const a = Math.max(0, Math.min(st.lyricRange.start, allGroups.length - 1));
    const b = Math.max(0, Math.min(st.lyricRange.end, allGroups.length - 1));
    if (a <= b && (a > 0 || b < allGroups.length - 1)) groups = allGroups.slice(a, b + 1);
  }
  // Focus indices always refer to the full parsed lyric list, even while a display range is active.
  const focus = new Set((st.focus || []).filter((i) => Number.isInteger(i) && i >= 0 && i < allGroups.length));
  const hasVisibleFocus = groups.some((g) => focus.has(g.idx));
  const ratio = ratioFor(name, st.ratio);
  const H = RATIO_HEIGHT[ratio] || null;
  const analysis = assets.analysis || fallbackAnalysis();
  const mode = st.dark[name];
  const hasRubySeg = (segs) => segs.some((s) => s.r !== undefined);

  const env = {
    st, assets, analysis, cover: assets.cover, fp: preset(st),
    pal: cardPalette({ seed: st.seed || FALLBACK_SEED, accent: analysis.accent, style: st.variant || 'content', mode, meanL: analysis.meanL }),
    darkMode: resolveDark(mode, analysis.meanL),
    lhScale: LINE_GAP_MULT[st.lineGap] || 1,
    sup: info.supports, groups, focus, hasFocus: hasVisibleFocus, H, k: 1, hits: [], canvasH: 0,
    ruby: { o: groups.some((g) => hasRubySeg(g.os)), t: !!st.showTrans && groups.some((g) => hasRubySeg(g.ts)) },
    purpose: opts.purpose || 'preview',
  };

  const { p, h, dropped } = solve(measureContext(), env, T);
  return { name, T, info, env, p, h, dropped, ratio, allGroups };
}

/**
 * Draw the card. Sets canvas.width/height. Returns design size, pixel size, the scale used,
 * hit boxes for lyric groups (design coordinates), how many groups a fixed ratio had to drop,
 * the ratio actually used, and for 景深 the crop (design px) so the app can drag it.
 */
export function renderCard(canvas, state, assets, opts = {}) {
  const plan = opts.plan || planCard(state, assets, opts);
  const { T, env, p, h, name, dropped, ratio } = plan;

  let k = Number(opts.scale) || 2;
  const maxArea = opts.maxArea || 16e6;
  if (W * k * h * k > maxArea) k = Math.sqrt(maxArea / (W * h));
  canvas.width = Math.max(1, Math.round(W * k));
  canvas.height = Math.max(1, Math.round(h * k));
  k = canvas.width / W;

  env.k = k;
  env.canvasH = h;
  env.hits = [];
  const ctx = canvas.getContext('2d');
  ctx.setTransform(k, 0, 0, k, 0, 0);
  ctx.imageSmoothingEnabled = true;
  ctx.imageSmoothingQuality = 'high';
  T.layout(ctx, env, p, true);
  ctx.setTransform(1, 0, 0, 1, 0, 0);

  const crop = name === 'depth' ? depthCrop(env.st, env.analysis, h) : null;
  return { width: W, height: h, pixelWidth: canvas.width, pixelHeight: canvas.height, scale: k, hits: env.hits, dropped, ratio, crop };
}

/** Web fonts the current state needs; the app passes each to document.fonts.load(). */
export function fontsToLoad(state) {
  const st = normalize(state);
  const fp = preset(st);
  const text = [st.title, st.artist, st.lyrics, st.extras.noteText, st.extras.source, st.signature, '长按识别二维码收听歌词会出现在这里']
    .join('').slice(0, 6000);
  const weights = [...new Set([fp.w.regular, fp.w.medium, fp.w.bold])];
  const out = [];
  for (const [family, available] of fp.web) {
    for (const weight of weights) if (available.includes(weight)) out.push({ family, weight, text });
  }
  out.push({ family: 'Roboto Mono', weight: 400, text: `0123456789:./·°C ${st.extras.dateText || ''}${st.extras.cur || ''}${st.extras.dur || ''}` });
  return out;
}
