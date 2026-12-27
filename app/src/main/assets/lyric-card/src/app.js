/* 歌词卡片 · 界面控制器
 * 负责：状态、存储、响应式手机/桌面工作台调度、预览尺寸自适应、导出。
 * 绘图本身全部在 render/ 里，这个文件不画卡片。
 */
import { FONT_CSS_URL, APP_VERSION } from './config.js';
import * as store from './storage.js';
import { FALLBACK_SEED, makeScheme, analyzeCover, rgbToHex } from './color.js';
import { hasRuby, stripRuby } from './ruby.js';
import {
  isAudioFile, isLyricFile, formatClock, parseTimedLyrics, serializePickedLines, extractAudioMetadata,
} from './media.js';
import {
  TEMPLATE_INFO, TEMPLATE_ORDER, FONT_PRESETS, DESIGN_WIDTH, BLUR_LEVELS, LINE_GAPS,
  makeDefaultCover, prepareCover, planCard, renderCard, fontsToLoad, groupsOf, ratioFor, modeOf, fallbackAnalysis,
} from './render/index.js';

/** Nova 原生页通过这个对象注入当前歌曲与保存/分享能力；普通浏览器里为空。 */
const nativeBridge = window.NovaBridge || null;

/* ====================================================================
 * 常量
 * ==================================================================== */

const PARSE_MODES = ['bilingual', 'blocks', 'single'];
const RATIOS = ['auto', '4:5', '9:16', '1:1'];
const DARK_MODES = ['auto', 'light', 'dark'];
const DRAG_SLOP = 6;   // px a pointer may move before a tap on the preview becomes a drag
const ALIGNS = ['left', 'center'];
const TABS = ['content', 'color', 'type', 'extra'];
const MOBILE_TABS = ['content', 'template', 'color', 'type', 'extra'];
const EXPORT_SCALE = 2;
const EXTRA_KEYS = ['date', 'note', 'progress', 'qr'];
const EXTRA_TEXT = {
  dateText: 40, noteText: 60, cur: 8, dur: 8, link: 500, source: 40,
};
const EXTRA_FIELDS = {
  date: [['fDate', 'dateText']],
  note: [['fNote', 'noteText']],
  progress: [['fCur', 'cur'], ['fDur', 'dur']],
  qr: [['fLink', 'link'], ['fSource', 'source']],
};
const RATIO_HW = { '4:5': 5 / 4, '9:16': 16 / 9, '1:1': 1 };

const DESKTOP_MIN = 861;
const PREVIEW_MAX = { desktop: 440, phoneFull: 480 };
const SAVE_DELAY = 400;
const THUMB_DELAY = 450;
const FONT_DELAY = 380;
const THUMB_SCALE = 0.45;
const PREVIEW_DPR_MAX = 2;
const INTERACTIVE_DPR = 1;
const INTERACTIVE_SETTLE = 170;
const ZOOM_LEVELS = [1, 1.5, 2];
const LONG_PRESS_MS = 360;
const MAX_FONT_BYTES = 80 * 1024 * 1024;
const MAX_COVER_EDGE = 3000;
const MAX_EXPORT_AREA = 16e6;
const MAX_DATA_URL_BYTES = 10 * 1024 * 1024;
const DRAWER_PEEK = 32;
const DRAWER_MIN_OPEN = 84;
const DRAWER_MAX_FRAC = 0.72;

const THEME_TOKENS = [
  ['--primary', 'primary'], ['--on-primary', 'onPrimary'],
  ['--primary-container', 'primaryContainer'], ['--on-primary-container', 'onPrimaryContainer'],
  ['--secondary-container', 'secondaryContainer'], ['--on-secondary-container', 'onSecondaryContainer'],
  ['--surface', 'surface'], ['--surface-low', 'surfaceContainerLow'], ['--surface-mid', 'surfaceContainer'],
  ['--surface-high', 'surfaceContainerHigh'], ['--surface-highest', 'surfaceContainerHighest'],
  ['--on-surface', 'onSurface'], ['--on-surface-variant', 'onSurfaceVariant'],
  ['--outline', 'outline'], ['--outline-variant', 'outlineVariant'],
  ['--inverse-surface', 'inverseSurface'], ['--inverse-on-surface', 'inverseOnSurface'], ['--inverse-primary', 'inversePrimary'],
];

const DARK_HELP = {
  auto: '自动：暗的封面出深色卡，亮的封面出浅色卡。',
  light: '固定出浅色卡。',
  dark: '固定出深色卡。',
};

const MODE_HELP = {
  bilingual: '一行原文、一行译文交替排列；最后单出来的一行只当原文。',
  blocks: '空一行分成一段。一段里两行是原文加译文，行数更多时前一半原文、后一半译文。',
  single: '每一行都是一句，不带译文。',
};

const PLUS_SVG = '<svg viewBox="0 0 24 24" width="22" height="22" aria-hidden="true"><path d="M12 5v14M5 12h14" stroke="currentColor" stroke-width="2" stroke-linecap="round" fill="none"/></svg>';

/* ====================================================================
 * 小工具
 * ==================================================================== */

const $ = (id) => document.getElementById(id);
const qsa = (sel, root = document) => Array.from(root.querySelectorAll(sel));
const delay = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
const clamp = (n, lo, hi) => Math.min(hi, Math.max(lo, n));
const isHex = (v) => typeof v === 'string' && /^#[0-9a-f]{6}$/i.test(v);
const isPlain = (v) => v !== null && typeof v === 'object' && !Array.isArray(v);
const has = (obj, key) => Object.prototype.hasOwnProperty.call(obj, key);

function todayText() {
  const d = new Date();
  const p = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}.${p(d.getMonth() + 1)}.${p(d.getDate())}`;
}

function normFocus(list) {
  const out = new Set();
  for (const v of list || []) {
    if (Number.isInteger(v) && v >= 0) out.add(v);
  }
  return [...out].sort((a, b) => a - b);
}

function normRangeObj(value) {
  if (!isPlain(value) || !Number.isInteger(value.start) || !Number.isInteger(value.end)) return null;
  if (value.start < 0 || value.end < 0) return null;
  return { start: Math.min(value.start, value.end), end: Math.max(value.start, value.end) };
}

function safeFileName(title) {
  const cleaned = String(title || '')
    .replace(/[\\/:*?"<>|\u0000-\u001f\u007f]/g, '')
    .replace(/\s+/g, ' ')
    .trim()
    .replace(/[. ]+$/, '')
    .slice(0, 80)
    .trim();
  return `${cleaned || 'Nova 歌词卡片'}.png`;
}

function fileLabel(name) {
  const base = String(name || '').replace(/\.[a-z0-9]+$/i, '').trim();
  return base.slice(0, 40) || '导入的字体';
}

function isImageFile(file) {
  if (!file) return false;
  if (file.type) return file.type.startsWith('image/');
  return /\.(jpe?g|png|webp|gif|bmp|avif|svg|heic|heif)$/i.test(file.name || '');
}

/* ====================================================================
 * 状态
 * ==================================================================== */

function defaultState() {
  return {
    template: 'compact',
    title: '',
    artist: '',
    lyrics: '',
    parseMode: 'bilingual',
    focus: [],
    lyricRange: null,
    signature: 'Nova',
    seed: FALLBACK_SEED,
    variant: 'content',
    dark: Object.fromEntries(TEMPLATE_ORDER.map((t) => [t, 'auto'])),
    blur: { immersive: 'mid', depth: 'mid' },
    depthX: null,
    font: 'sans',
    scale: 1,
    lineGap: 'normal',
    watermark: false,
    showPhotoCover: true,
    align: 'left',
    showTrans: true,
    showRuby: true,
    ratio: TEMPLATE_INFO.compact.defaultRatio,
    extras: {
      date: false, dateText: todayText(),
      note: false, noteText: '',
      progress: false, cur: '01:52', dur: '04:05',
      qr: false, link: '', source: '',
    },
  };
}

function defaultMeta() {
  return {
    tab: 'content',
    mobileTab: 'content',
    dateEdited: false,
    customFontName: '',
  };
}

const state = defaultState();
const assets = { cover: null, analysis: null, seeds: [FALLBACK_SEED], customFont: false };
const meta = defaultMeta();
const mobileUI = { drawerOpen: true, drawerHeight: null };
let previewZoom = 1;
let pickerMode = 'focus';
let rangePending = null;

const defaults = { source: null, cover: null, analysis: null };
let coverSource = null;
let coverRev = 0;

function replaceState(next) {
  for (const k of Object.keys(state)) delete state[k];
  Object.assign(state, next);
}

/* ====================================================================
 * 元素缓存
 * ==================================================================== */

const els = {};

function cacheEls() {
  const ids = [
    'pane', 'stage', 'preview', 'previewWrap', 'rangeOverlay', 'rangeBox', 'rangeTag',
    'zoomIn', 'zoomOut', 'zoomReadout',
    'statusSize', 'statusWarn', 'statusMsg',
    'miniPreviewBtn', 'miniThumb', 'miniTitle', 'miniSize',
    'drawerBar', 'drawerCollapseBtn',
    'focusBar', 'focusHint', 'clearRange', 'quickClearFocus', 'pickRangeBtn',
    'editorPanel', 'ratioSeg', 'tiles', 'tabs', 'mobileNav',
    'coverThumb', 'coverBtn', 'coverInput', 'mediaInput',
    'fTitle', 'fArtist', 'fLyrics', 'importMediaBtn', 'pasteLyricsBtn', 'clearLyricsBtn',
    'modeSeg', 'modeHelp', 'focusDisclosure', 'focusBadge', 'pickList', 'pickClear',
    'pickModeSeg', 'pickerHelp',
    'swatches', 'eyedropBtn', 'eyedropBox', 'eyedropStage', 'eyedropCanvas', 'eyedropLoupe', 'eyedropDot', 'eyedropHex', 'eyedropDone',
    'darkSeg', 'darkHelp',
    'ratioHelp', 'blurRow', 'blurSeg', 'cropRow', 'fCrop', 'cropAuto', 'photoCoverRow', 'swPhotoCover',
    'fontChips', 'customChip', 'fontBtn', 'fontInput', 'fontHelp',
    'fScale', 'scaleOut', 'scaleReset', 'lineGapSeg', 'alignSeg', 'swTrans', 'rubyRow', 'swRuby',
    'resetBtn', 'exportBtn',
    'exportDlg', 'exportClose', 'exportImg', 'exportHint', 'exportInfo', 'wmSignature', 'swWatermark', 'saveBtn', 'shareBtn', 'copyBtn',
    'lyricPickDlg', 'lyricPickClose', 'lyricPickTitle', 'lyricPickSub', 'lyricPickClear', 'lyricPickList',
    'lyricTimeRow', 'lyricTimePreview', 'swSyncProgress', 'lyricPickApply',
    'snack', 'dynTheme',
  ];
  for (const id of ids) els[id] = $(id);
  els.panelTemplate = $('panel-template');
  els.layout = document.querySelector('main.layout');
  els.themeColor = document.querySelector('meta[name="theme-color"]');
  els.dialog = els.exportDlg.querySelector('.dialog');
  els.lyricDialog = els.lyricPickDlg.querySelector('.dialog');
  els.exportStage = els.exportDlg.querySelector('.export-stage');
  els.exportActions = els.exportDlg.querySelector('.export-actions');
  els.exportGrid = els.exportActions.querySelector('.grid2');
  els.extraBlocks = qsa('.extra[data-x]');
  els.tileBtns = qsa('.tile', els.tiles);
  els.tabBtns = qsa('[role="tab"]', els.tabs);
  els.mobileTabBtns = qsa('[role="tab"]', els.mobileNav);
  els.background = [document.querySelector('.appbar'), document.querySelector('main.layout'), els.mobileNav];
}

/* ====================================================================
 * 提示
 * ==================================================================== */

let snackTimer = 0;
function toast(message, long = false) {
  const el = els.snack;
  clearTimeout(snackTimer);
  el.textContent = message;
  el.classList.remove('show');
  void el.offsetWidth;
  el.classList.add('show');
  snackTimer = setTimeout(() => el.classList.remove('show'), long ? 6000 : 2600);
}

let flashTimer = 0;
function flash(message, ms = 3200) {
  clearTimeout(flashTimer);
  els.statusMsg.textContent = message;
  flashTimer = setTimeout(() => { els.statusMsg.textContent = ''; }, ms);
}

/* ====================================================================
 * 存储
 * ==================================================================== */

let saveTimer = 0;
let warnedStorage = false;

function scheduleSave() {
  clearTimeout(saveTimer);
  saveTimer = setTimeout(flushSave, SAVE_DELAY);
}

function flushSave() {
  clearTimeout(saveTimer);
  saveTimer = 0;
  const ok = store.saveSettings({
    v: 1,
    app: APP_VERSION,
    state: { ...state, signature: undefined },
    meta: {
      tab: meta.tab,
      mobileTab: meta.mobileTab,
      dateEdited: meta.dateEdited,
    },
  });
  if (!ok && !warnedStorage) {
    warnedStorage = true;
    toast('这个浏览器不让保存设置，关掉页面后内容不会保留。', true);
  }
}

function applySaved(saved) {
  const result = { seed: false };
  if (!isPlain(saved) || saved.v !== 1) return result;

  const s = saved.state;
  if (isPlain(s)) {
    if (TEMPLATE_ORDER.includes(s.template)) state.template = s.template;
    if (typeof s.title === 'string') state.title = s.title.slice(0, 200);
    if (typeof s.artist === 'string') state.artist = s.artist.slice(0, 200);
    if (typeof s.lyrics === 'string') state.lyrics = s.lyrics.slice(0, 40000);
    if (PARSE_MODES.includes(s.parseMode)) state.parseMode = s.parseMode;
    if (Array.isArray(s.focus)) state.focus = normFocus(s.focus);
    state.lyricRange = normRangeObj(s.lyricRange);
    if (isHex(s.seed)) { state.seed = s.seed.toUpperCase(); result.seed = true; }
    state.variant = 'content';
    if (isPlain(s.dark)) {
      // older saves stored booleans; modeOf maps them to 'dark' / 'light'
      for (const t of TEMPLATE_ORDER) if (has(s.dark, t)) state.dark[t] = modeOf(s.dark[t]);
    }
    if (isPlain(s.blur)) {
      for (const t of ['immersive', 'depth']) if (BLUR_LEVELS.includes(s.blur[t])) state.blur[t] = s.blur[t];
    }
    if (typeof s.depthX === 'number' && Number.isFinite(s.depthX)) state.depthX = clamp(s.depthX, 0, 1);
    if (typeof s.font === 'string' && has(FONT_PRESETS, s.font)) state.font = s.font;
    if (typeof s.scale === 'number' && Number.isFinite(s.scale)) state.scale = clamp(s.scale, 0.8, 1.3);
    if (LINE_GAPS.includes(s.lineGap)) state.lineGap = s.lineGap;
    if (typeof s.watermark === 'boolean') state.watermark = s.watermark;
    if (typeof s.showPhotoCover === 'boolean') state.showPhotoCover = s.showPhotoCover;
    if (ALIGNS.includes(s.align)) state.align = s.align;
    if (typeof s.showTrans === 'boolean') state.showTrans = s.showTrans;
    if (typeof s.showRuby === 'boolean') state.showRuby = s.showRuby;
    if (RATIOS.includes(s.ratio)) state.ratio = s.ratio;
    if (isPlain(s.extras)) {
      for (const k of EXTRA_KEYS) if (typeof s.extras[k] === 'boolean') state.extras[k] = s.extras[k];
      for (const [k, max] of Object.entries(EXTRA_TEXT)) {
        if (typeof s.extras[k] === 'string') state.extras[k] = s.extras[k].slice(0, max);
      }
    }
  }

  const m = saved.meta;
  if (isPlain(m)) {
    if (TABS.includes(m.tab)) meta.tab = m.tab;
    if (MOBILE_TABS.includes(m.mobileTab)) meta.mobileTab = m.mobileTab;
    if (typeof m.dateEdited === 'boolean') meta.dateEdited = m.dateEdited;
  }
  if (!meta.dateEdited) state.extras.dateText = todayText();
  return result;
}

/* ====================================================================
 * 页面动态配色
 * ==================================================================== */

let themeSeed = '';
let themeColors = null;
const darkMQ = window.matchMedia ? window.matchMedia('(prefers-color-scheme: dark)') : null;

function roleCss(roles, dark) {
  let css = '';
  for (const [prop, key] of THEME_TOKENS) {
    if (roles && roles[key]) css += `${prop}: ${roles[key]}; `;
  }
  css += dark
    ? '--shadow: rgba(0, 0, 0, 0.5); --error: #FFB4AB; color-scheme: dark;'
    : '--shadow: rgba(18, 22, 40, 0.18); --error: #BA1A1A; color-scheme: light;';
  return css;
}

function updateThemeColorMeta() {
  if (!els.themeColor || !themeColors) return;
  const root = document.documentElement.getAttribute('data-theme');
  const dark = root === 'dark' || (root !== 'light' && darkMQ && darkMQ.matches);
  els.themeColor.setAttribute('content', dark ? themeColors.dark : themeColors.light);
}

function applyTheme() {
  const seed = isHex(state.seed) ? state.seed : FALLBACK_SEED;
  if (seed === themeSeed) return;
  let scheme;
  try {
    scheme = makeScheme(seed, 'tonal');
  } catch (err) {
    console.warn('[歌词卡片] 页面配色失败', err);
    return;
  }
  themeSeed = seed;
  const light = roleCss(scheme.light, false);
  const dark = roleCss(scheme.dark, true);
  els.dynTheme.textContent =
    `:root { ${light} }\n` +
    `@media (prefers-color-scheme: dark) { :root:not([data-theme="light"]) { ${dark} } }\n` +
    `:root[data-theme="dark"] { ${dark} }`;
  themeColors = { light: scheme.light.surface, dark: scheme.dark.surface };
  updateThemeColorMeta();
}

/* ====================================================================
 * 封面处理
 * ==================================================================== */

let coverToken = 0;

function sourceSize(src) {
  return {
    w: src.naturalWidth || src.videoWidth || src.width || 0,
    h: src.naturalHeight || src.videoHeight || src.height || 0,
  };
}

function normalizeSource(src) {
  const { w, h } = sourceSize(src);
  if (!w || !h) throw new Error('empty image');
  const isImg = typeof HTMLImageElement !== 'undefined' && src instanceof HTMLImageElement;
  const big = Math.max(w, h) > MAX_COVER_EDGE;
  if (!isImg && !big) return src;
  const k = big ? MAX_COVER_EDGE / Math.max(w, h) : 1;
  const c = document.createElement('canvas');
  c.width = Math.max(1, Math.round(w * k));
  c.height = Math.max(1, Math.round(h * k));
  const ctx = c.getContext('2d');
  ctx.imageSmoothingQuality = 'high';
  ctx.drawImage(src, 0, 0, c.width, c.height);
  if (typeof src.close === 'function') src.close();
  return c;
}

function decodeViaImg(blob) {
  return new Promise((resolve, reject) => {
    const url = URL.createObjectURL(blob);
    const img = new Image();
    img.onload = () => {
      try { resolve(normalizeSource(img)); }
      catch (err) { reject(err); }
      finally { URL.revokeObjectURL(url); }
    };
    img.onerror = () => { URL.revokeObjectURL(url); reject(new Error('img decode failed')); };
    img.src = url;
  });
}

async function decodeImage(blob) {
  if (typeof createImageBitmap === 'function') {
    try { return normalizeSource(await createImageBitmap(blob, { imageOrientation: 'from-image' })); } catch { /* fallback */ }
    try { return normalizeSource(await createImageBitmap(blob)); } catch { /* fallback */ }
  }
  return decodeViaImg(blob);
}

function drawSquareCrop(canvas, source) {
  const ctx = canvas && canvas.getContext('2d');
  if (!ctx || !source) return;
  const { w, h } = sourceSize(source);
  if (!w || !h) return;
  const s = Math.min(w, h);
  ctx.clearRect(0, 0, canvas.width, canvas.height);
  ctx.imageSmoothingQuality = 'high';
  try {
    ctx.drawImage(source, (w - s) / 2, (h - s) / 2, s, s, 0, 0, canvas.width, canvas.height);
  } catch (err) {
    console.warn('[歌词卡片] 封面绘制失败', err);
  }
}

function drawCoverThumb(source) {
  drawSquareCrop(els.coverThumb, source);
  drawSquareCrop(els.eyedropCanvas, source);
}

/** Swatch colours and the rest of the cover analysis; a broken analysis falls back to the default seed. */
function setAnalysis(found) {
  const ok = found && Array.isArray(found.swatches) && found.swatches.length;
  assets.analysis = ok ? found : fallbackAnalysis();
  assets.seeds = assets.analysis.swatches.map((s) => String(s.hex).toUpperCase());
}

async function loadCoverBlob(blob, opts = {}) {
  const { user = true, persist = true, keepSeed = false } = opts;
  if (!blob || (blob.type && !blob.type.startsWith('image/'))) {
    if (user) toast('这不是图片文件，请选 JPG、PNG 或 WebP 图片。', true);
    return false;
  }
  const token = ++coverToken;
  let src;
  try {
    src = await decodeImage(blob);
  } catch (err) {
    console.warn('[歌词卡片] 封面解码失败', err);
    if (user) toast('这张图片打不开，请换成 JPG 或 PNG 再试。', true);
    return false;
  }
  if (token !== coverToken) return false;

  let prepared;
  let found;
  try {
    prepared = prepareCover(src);
    found = analyzeCover(src);
  } catch (err) {
    console.error('[歌词卡片] 封面处理失败', err);
    if (user) toast('封面处理失败，请换一张小一点的图片。', true);
    return false;
  }

  assets.cover = prepared;
  setAnalysis(found);
  coverSource = src;
  coverRev += 1;
  if (!keepSeed) {
    state.seed = assets.seeds[assets.analysis.defaultIndex] || assets.seeds[0];
    state.depthX = null;
  }

  drawCoverThumb(src);
  buildSwatches();
  applyTheme();
  touch();
  if (user) flash('已换封面，配色已重新提取');
  if (persist) store.saveCover(blob);
  return true;
}

/* ====================================================================
 * 字体
 * ==================================================================== */

let userFace = null;
let fontTimer = 0;
let fontCssReady = false;

function injectFontCss() {
  if (!FONT_CSS_URL) return;
  let url;
  try { url = new URL(FONT_CSS_URL, location.href); } catch { return; }
  if (url.hostname === 'fonts.googleapis.com') {
    for (const [href, cors] of [['https://fonts.googleapis.com', false], ['https://fonts.gstatic.com', true]]) {
      const pre = document.createElement('link');
      pre.rel = 'preconnect';
      pre.href = href;
      if (cors) pre.crossOrigin = '';
      document.head.appendChild(pre);
    }
  }
  const link = document.createElement('link');
  link.rel = 'stylesheet';
  link.media = 'print';
  link.href = url.href;
  link.addEventListener('load', () => {
    link.media = 'all';
    fontCssReady = true;
    loadFontsNeeded().then((loaded) => {
      if (!loaded) return;
      requestRender();
      scheduleThumbs();
    });
  });
  link.addEventListener('error', () => {
    flash('未连接字体服务，先用系统自带字体', 5000);
  });
  document.head.appendChild(link);
}

/** Only ask the browser for fonts that are actually missing; returns how many new faces loaded. */
async function loadFontsNeeded(timeoutMs = 0) {
  if (!fontCssReady) return 0;
  if (!document.fonts || typeof document.fonts.load !== 'function') return 0;
  let list = [];
  try { list = fontsToLoad(state) || []; } catch { list = []; }
  const missing = list.filter((f) => {
    if (typeof document.fonts.check !== 'function') return true;
    try { return !document.fonts.check(`${f.weight} 32px "${f.family}"`, f.text.slice(0, 180)); }
    catch { return false; }
  });
  if (!missing.length) return 0;
  const jobs = missing.map((f) => Promise.resolve().then(() => document.fonts.load(`${f.weight} 32px "${f.family}"`, f.text)));
  const all = Promise.allSettled(jobs);
  const settled = timeoutMs ? await Promise.race([all, delay(timeoutMs).then(() => null)]) : await all;
  if (!settled) return 0;
  return settled.reduce((n, r) => n + (r.status === 'fulfilled' && r.value && r.value.length ? 1 : 0), 0);
}

function scheduleFonts() {
  clearTimeout(fontTimer);
  fontTimer = setTimeout(async () => {
    const loaded = await loadFontsNeeded();
    if (!loaded) return;
    requestRender();
    scheduleThumbs();
  }, FONT_DELAY);
}

async function registerFont(buffer) {
  try {
    const face = new FontFace('LCUserFont', buffer.slice(0));
    await face.load();
    if (userFace) { try { document.fonts.delete(userFace); } catch { /* ignore */ } }
    document.fonts.add(face);
    userFace = face;
    return true;
  } catch (err) {
    console.warn('[歌词卡片] 字体注册失败', err);
    return false;
  }
}

async function importFont(file) {
  if (!file) return;
  if (file.size > MAX_FONT_BYTES) {
    toast('字体文件超过 80 MB，请换一个精简版本。', true);
    return;
  }
  let buffer;
  try { buffer = await file.arrayBuffer(); }
  catch { toast('读不了这个文件，请重新选一次。', true); return; }
  if (!(await registerFont(buffer))) {
    toast('字体文件打不开，请换 .ttf、.otf、.woff 或 .woff2 文件。', true);
    return;
  }
  meta.customFontName = fileLabel(file.name);
  assets.customFont = true;
  state.font = 'custom';
  syncFontChips();
  touch({ fonts: true });
  flash(`已导入字体：${meta.customFontName}`);
  store.saveFont({ name: meta.customFontName, buffer });
}

function removeUserFont() {
  if (userFace) { try { document.fonts.delete(userFace); } catch { /* ignore */ } }
  userFace = null;
  assets.customFont = false;
  meta.customFontName = '';
}

/* ====================================================================
 * 二维码库按需加载
 * ==================================================================== */

let qrLoadPromise = null;

function ensureQrLib() {
  if (typeof globalThis.qrcode === 'function') return Promise.resolve(true);
  if (qrLoadPromise) return qrLoadPromise;
  const src = new URL('../vendor/qrcode.js', import.meta.url).href;
  qrLoadPromise = new Promise((resolve) => {
    const s = document.createElement('script');
    s.src = src;
    s.async = true;
    s.onload = () => {
      const ok = typeof globalThis.qrcode === 'function';
      if (!ok) qrLoadPromise = null;
      resolve(ok);
    };
    s.onerror = () => {
      s.remove();
      qrLoadPromise = null;
      resolve(false);
    };
    document.head.appendChild(s);
  });
  return qrLoadPromise;
}

function loadQrAndRender({ warnOffline = false } = {}) {
  if (typeof globalThis.qrcode === 'function') return;
  ensureQrLib().then((ok) => {
    if (ok) {
      requestRender();
      scheduleThumbs();
    } else if (warnOffline && state.extras.qr && state.extras.link.trim()) {
      flash('当前离线，暂无法加载二维码模块', 4000);
    }
  });
}

/* ====================================================================
 * 预览渲染与移动端自适应尺寸
 * ==================================================================== */

const desktopMQ = window.matchMedia(`(min-width: ${DESKTOP_MIN}px)`);
let rafId = 0;
let lastRes = null;
let lastCssW = 0;
let lastDpr = 0;
let lastFullDpr = 0;
let renderFailed = false;
let lastInteractionAt = 0;
let hiResTimer = 0;
let stageScrollable = false;

function requestRender() {
  if (rafId) return;
  rafId = requestAnimationFrame(() => { rafId = 0; renderPreview(); });
}

function markInteraction() {
  lastInteractionAt = performance.now();
}

function previewDpr() {
  const full = Math.min(window.devicePixelRatio || 1, PREVIEW_DPR_MAX);
  if (desktopMQ.matches || document.body.classList.contains('mobile-compact-preview')) return full;
  // While typing/dragging on a phone, render at 1× so the main thread stays responsive; settle to full DPR.
  if (performance.now() - lastInteractionAt < INTERACTIVE_SETTLE) return Math.min(full, INTERACTIVE_DPR);
  return full;
}

function scheduleHiRes() {
  clearTimeout(hiResTimer);
  hiResTimer = setTimeout(() => {
    if (performance.now() - lastInteractionAt < INTERACTIVE_SETTLE) { scheduleHiRes(); return; }
    renderPreview();
  }, INTERACTIVE_SETTLE + 20);
}

function desktopStageMaxHeight() {
  const pane = els.pane;
  const cs = getComputedStyle(pane);
  let max = parseFloat(cs.maxHeight);
  if (!Number.isFinite(max)) max = window.innerHeight - 104;
  const pad = (parseFloat(cs.paddingTop) || 0) + (parseFloat(cs.paddingBottom) || 0);
  const gap = parseFloat(cs.rowGap) || 16;
  let others = 0;
  let count = 0;
  for (const child of pane.children) {
    if (child === els.stage || child.hidden || getComputedStyle(child).display === 'none') continue;
    others += child.offsetHeight;
    count += 1;
  }
  return max - pad - others - gap * count;
}

function zoomIndex() {
  let best = 0;
  let dist = Infinity;
  for (let i = 0; i < ZOOM_LEVELS.length; i += 1) {
    const d = Math.abs(ZOOM_LEVELS[i] - previewZoom);
    if (d < dist) { dist = d; best = i; }
  }
  return best;
}

function syncZoomUI() {
  if (!els.zoomReadout) return;
  const i = zoomIndex();
  const pct = `${Math.round(ZOOM_LEVELS[i] * 100)}%`;
  els.zoomReadout.textContent = pct;
  els.zoomReadout.disabled = i <= 0;
  els.zoomReadout.setAttribute('aria-label', i > 0 ? `当前 ${pct}，点按恢复 100%` : '当前 100%');
  els.zoomReadout.title = i > 0 ? '恢复 100%' : '当前 100%';
  els.zoomOut.disabled = i <= 0;
  els.zoomIn.disabled = i >= ZOOM_LEVELS.length - 1;
  els.stage.classList.toggle('is-zoomed', ZOOM_LEVELS[i] > 1);
}

function setPreviewZoom(level, { preserveCenter = true } = {}) {
  if (!ZOOM_LEVELS.includes(level) || level === previewZoom) return;
  const stage = els.stage;
  const ratioX = stage.scrollWidth ? (stage.scrollLeft + stage.clientWidth / 2) / stage.scrollWidth : 0.5;
  const ratioY = stage.scrollHeight ? (stage.scrollTop + stage.clientHeight / 2) / stage.scrollHeight : 0.5;
  previewZoom = level;
  markInteraction();
  syncZoomUI();
  renderPreview();
  if (preserveCenter && stage.scrollWidth > stage.clientWidth) {
    stage.scrollLeft = Math.max(0, ratioX * stage.scrollWidth - stage.clientWidth / 2);
  }
  if (preserveCenter && stage.scrollHeight > stage.clientHeight) {
    stage.scrollTop = Math.max(0, ratioY * stage.scrollHeight - stage.clientHeight / 2);
  }
}

function stepPreviewZoom(dir) {
  const i = clamp(zoomIndex() + dir, 0, ZOOM_LEVELS.length - 1);
  setPreviewZoom(ZOOM_LEVELS[i]);
}

function previewWidth(aspectHint) {
  const desktop = desktopMQ.matches;
  const stageW = Math.max(180, els.stage.clientWidth || (desktop ? 440 : window.innerWidth - 28));

  if (desktop) {
    let w = Math.min(stageW, PREVIEW_MAX.desktop);
    const hw = RATIO_HW[ratioFor(state.template, state.ratio)];
    if (hw) {
      const maxH = desktopStageMaxHeight();
      if (maxH > 0) w = Math.min(w, Math.max(200, maxH / hw));
    }
    return Math.max(160, Math.floor(Math.max(160, Math.floor(w)) * previewZoom));
  }

  // Phone compact mini-preview (hidden main canvas): lightweight render width
  if (document.body.classList.contains('mobile-compact-preview')) {
    return 240;
  }

  // Phone canvas-first view (adaptive drawer open OR full-screen collapsed):
  // Fit the entire card cleanly inside stage height so top/bottom never clip;
  // only clamp to a legible floor on ultra-long lyrics (which scroll from the very top).
  const stageH = Math.max(120, (els.stage.clientHeight || Math.round(window.innerHeight * 0.48)) - 8);
  const hw = RATIO_HW[ratioFor(state.template, state.ratio)] || aspectHint || (lastRes ? lastRes.height / lastRes.width : 1.5);
  const fitByHeight = stageH / hw;
  const minFloor = (mobileUI.drawerOpen || els.editorPanel.classList.contains('dragging-drawer'))
    ? Math.min(stageW, 108)
    : Math.min(stageW, 172);
  const maxCap = mobileUI.drawerOpen ? stageW : Math.min(stageW, PREVIEW_MAX.phoneFull);
  const w = Math.min(maxCap, Math.max(minFloor, fitByHeight));
  return Math.max(100, Math.floor(Math.max(100, Math.floor(w)) * previewZoom));
}

function safeGroups() {
  try { return groupsOf(state) || []; } catch { return []; }
}

function pruneFocus(count) {
  const kept = state.focus.filter((i) => i < count);
  if (kept.length !== state.focus.length) {
    state.focus = kept;
    scheduleSave();
  }
}

function drawMiniThumb() {
  const target = els.miniThumb;
  const src = els.preview;
  // The mini strip only exists in the phone compact-preview state; skip needless work elsewhere.
  if (!document.body.classList.contains('mobile-compact-preview')) return;
  if (!target || !src || !src.width || !src.height) return;
  const ctx = target.getContext('2d');
  if (!ctx) return;
  ctx.clearRect(0, 0, target.width, target.height);
  ctx.imageSmoothingQuality = 'high';
  // Fill thumbnail backdrop with card's own edge colour so short empty cards never show a grey band
  ctx.drawImage(src, 0, 0, 1, 1, 0, 0, target.width, target.height);
  const h = (src.height * target.width) / src.width;
  ctx.drawImage(src, 0, 0, target.width, h);
}

function updateStatusSize() {
  if (!lastRes) return;
  const h = lastRes.height;
  let k = EXPORT_SCALE;
  if (DESIGN_WIDTH * k * h * k > MAX_EXPORT_AREA) k = Math.sqrt(MAX_EXPORT_AREA / (DESIGN_WIDTH * h));
  const pw = Math.max(1, Math.round(DESIGN_WIDTH * k));
  const ph = Math.max(1, Math.round(h * k));
  const sizeStr = `${pw} × ${ph} px`;
  els.statusSize.textContent = `导出 ${sizeStr}`;
  const dropped = Number(lastRes.dropped) || 0;
  els.statusWarn.textContent = dropped > 0
    ? `有 ${dropped} 句放不下，可改选“长图”`
    : '';

  // Sync mobile mini-preview summary
  const tLabel = TEMPLATE_INFO[state.template]?.label || '紧凑';
  const titleText = (state.title || '').trim();
  els.miniTitle.textContent = titleText ? `${tLabel} · ${titleText}` : `${tLabel}模板`;
  els.miniSize.textContent = dropped > 0 ? `${sizeStr} · ${dropped} 句溢出` : sizeStr;
}

function renderPreview() {
  if (rafId) { cancelAnimationFrame(rafId); rafId = 0; }
  const groups = safeGroups();
  pruneFocus(groups.length);
  const dpr = previewDpr();
  const fullDpr = Math.min(window.devicePixelRatio || 1, PREVIEW_DPR_MAX);

  try {
    // Solve the layout once, choose the phone width from that height, then paint the canvas only once.
    const plan = planCard(state, assets, { purpose: 'preview' });
    const cssW = previewWidth(plan.h / DESIGN_WIDTH);
    const res = renderCard(els.preview, state, assets, {
      scale: (cssW * dpr) / DESIGN_WIDTH,
      purpose: 'preview',
      plan,
    });

    const k = cssW / res.width;
    els.preview.style.width = `${cssW}px`;
    els.preview.style.height = `${res.height * k}px`;
    lastRes = res;
    lastCssW = cssW;
    lastDpr = dpr;
    lastFullDpr = fullDpr;
    renderFailed = false;

    const scrollable = els.stage.scrollHeight > els.stage.clientHeight + 2;
    if (scrollable !== stageScrollable) {
      stageScrollable = scrollable;
      updatePreviewTouchMode();
    }
    drawMiniThumb();
    updateStatusSize();
  } catch (err) {
    console.error('[歌词卡片] 预览渲染失败', err);
    if (!renderFailed) {
      renderFailed = true;
      toast('预览画不出来，请换一张封面或刷新重试。', true);
    }
  }
  refreshPicker(groups);
  if (!desktopMQ.matches && !document.body.classList.contains('mobile-compact-preview') && dpr < fullDpr) {
    scheduleHiRes();
  }
}

function onResize() {
  if (document.body.classList.contains('is-dragging-drawer')) return;
  syncNavigation({ scrollPanel: false });
  const fullDpr = Math.min(window.devicePixelRatio || 1, PREVIEW_DPR_MAX);
  if (previewWidth() !== lastCssW || fullDpr !== lastFullDpr) requestRender();
}

function hitAt(ev) {
  if (!lastRes || !Array.isArray(lastRes.hits)) return null;
  const rect = els.preview.getBoundingClientRect();
  if (!rect.width || !rect.height) return null;
  const x = ((ev.clientX - rect.left) * lastRes.width) / rect.width;
  const y = ((ev.clientY - rect.top) * lastRes.height) / rect.height;
  let best = null;
  for (const h of lastRes.hits) {
    if (x >= h.x && x <= h.x + h.w && y >= h.y && y <= h.y + h.h) {
      if (!best || h.w * h.h < best.w * best.h) best = h;
    }
  }
  return best;
}

function hitNearestY(clientY, hits) {
  if (!lastRes || !hits || !hits.length) return null;
  const rect = els.preview.getBoundingClientRect();
  if (!rect.width || !rect.height) return null;
  const y = ((clientY - rect.top) * lastRes.height) / rect.height;
  let best = null;
  let dist = Infinity;
  for (const h of hits) {
    const d = Math.abs(y - (h.y + h.h / 2));
    if (d < dist) { dist = d; best = h; }
  }
  return best;
}

/* ---------- 歌词显示范围 ---------- */

function normalizedLyricRange() {
  const r = normRangeObj(state.lyricRange);
  if (!r) return null;
  const count = safeGroups().length;
  if (count < 2) return null;
  const start = Math.min(r.start, count - 1);
  const end = Math.min(r.end, count - 1);
  if (start === 0 && end === count - 1) return null;
  return { start, end };
}

function rangeText(r) {
  return r.start === r.end ? `第 ${r.start + 1} 句` : `第 ${r.start + 1}–${r.end + 1} 句`;
}

function canDirectRangeSelect() {
  return desktopMQ.matches || !stageScrollable;
}

function updatePreviewTouchMode() {
  els.preview.classList.toggle('range-direct', canDirectRangeSelect());
}

function hideRangeOverlay() {
  if (els.rangeOverlay) els.rangeOverlay.hidden = true;
}

function showRangeOverlay(startIdx, endIdx, hits) {
  if (!els.rangeOverlay || !lastRes) return;
  const a = Math.min(startIdx, endIdx);
  const b = Math.max(startIdx, endIdx);
  const sel = (hits || []).filter((h) => h.index >= a && h.index <= b);
  if (!sel.length) { hideRangeOverlay(); return; }
  let x0 = Infinity, y0 = Infinity, x1 = -Infinity, y1 = -Infinity;
  for (const h of sel) {
    x0 = Math.min(x0, h.x); y0 = Math.min(y0, h.y);
    x1 = Math.max(x1, h.x + h.w); y1 = Math.max(y1, h.y + h.h);
  }
  const rect = els.preview.getBoundingClientRect();
  if (!rect.width || !rect.height) return;
  const sx = rect.width / lastRes.width;
  const sy = rect.height / lastRes.height;
  const padX = 8 * sx;
  const padY = 4 * sy;
  const left = Math.max(0, x0 * sx - padX);
  const top = Math.max(0, y0 * sy - padY);
  const right = Math.min(rect.width, x1 * sx + padX);
  const bottom = Math.min(rect.height, y1 * sy + padY);
  const box = els.rangeBox;
  box.style.left = `${left}px`;
  box.style.top = `${top}px`;
  box.style.width = `${Math.max(0, right - left)}px`;
  box.style.height = `${Math.max(0, bottom - top)}px`;
  const tag = els.rangeTag;
  tag.textContent = rangeText({ start: a, end: b });
  const cx = clamp((left + right) / 2, 44, Math.max(44, rect.width - 44));
  tag.style.left = `${cx}px`;
  const above = top > 32;
  tag.style.top = `${above ? top : bottom}px`;
  tag.style.transform = above ? 'translate(-50%, calc(-100% - 5px))' : 'translate(-50%, 5px)';
  els.rangeOverlay.hidden = false;
}

function applyLyricRange(a, b, { fromList = false } = {}) {
  const count = safeGroups().length;
  if (!Number.isInteger(a) || !Number.isInteger(b) || count < 2) return;
  const lo = clamp(Math.min(a, b), 0, count - 1);
  const hi = clamp(Math.max(a, b), 0, count - 1);
  const whole = lo === 0 && hi === count - 1;
  rangePending = null;
  state.lyricRange = whole ? null : { start: lo, end: hi };
  syncPickerState(true);
  markInteraction();
  touch();
  if (fromList && !desktopMQ.matches && mobileUI.drawerOpen && meta.mobileTab === 'content') {
    setMobileDrawer(false);
  }
  flash(whole ? '已显示全部歌词' : `已选定${rangeText({ start: lo, end: hi })}`, 1800);
}

function clearLyricRange() {
  if (!state.lyricRange && rangePending === null) return;
  rangePending = null;
  state.lyricRange = null;
  syncPickerState(true);
  touch();
  flash('已显示全部歌词', 2000);
}

function chooseRangeRow(index) {
  if (!Number.isInteger(index)) return;
  if (rangePending === null) {
    rangePending = index;
    syncPickerState(true);
    flash(`已选第 ${index + 1} 句为起点，再点一句设为结束`, 1800);
    return;
  }
  const start = rangePending;
  rangePending = null;
  applyLyricRange(start, index, { fromList: true });
}

function setPickerMode(mode) {
  if (mode !== 'focus' && mode !== 'range') mode = 'focus';
  if (pickerMode === mode) return;
  pickerMode = mode;
  rangePending = null;
  syncPickerState(true);
}

function openRangePicker() {
  const count = qsa('.pick', els.pickList).length;
  if (count < 2) {
    flash('至少需要两句歌词才能截取范围', 2200);
    return;
  }
  pickerMode = 'range';
  rangePending = null;
  els.focusDisclosure.open = true;
  if (desktopMQ.matches) {
    selectDesktopTab('content');
  } else {
    selectMobileTab('content', { save: true });
  }
  syncPickerState(true);
  requestAnimationFrame(() => {
    if (!desktopMQ.matches && els.editorPanel) {
      const er = els.editorPanel.getBoundingClientRect();
      const fr = els.focusDisclosure.getBoundingClientRect();
      const target = els.editorPanel.scrollTop + (fr.top - er.top) - 8;
      const reduced = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
      els.editorPanel.scrollTo({ top: Math.max(0, target), behavior: reduced ? 'auto' : 'smooth' });
    } else if (typeof els.focusDisclosure.scrollIntoView === 'function') {
      els.focusDisclosure.scrollIntoView({ block: 'nearest' });
    }
  });
}

/* ---------- 预览上的点按与拖动 ----------
 * 点一下：切换重点句。
 * 上下滑过歌词：快速选择要展示的歌词范围（卡片超高可滚动时先长按歌词再滑）。
 * 景深模板里左右拖：移动取景，移动不到 DRAG_SLOP 像素仍算点按。 */

const gesture = {
  id: null, mode: '', startX: 0, startY: 0, startCrop: 0,
  startIdx: -1, endIdx: -1, hits: null, moved: false, holdTimer: 0, suppressClick: false,
};

function canDragCrop() {
  return state.template === 'depth' && lastRes && lastRes.crop && lastRes.crop.range > 0;
}

function syncPreviewCursor() {
  els.preview.classList.toggle('can-drag', state.template === 'depth');
  els.preview.classList.toggle('range-direct', canDirectRangeSelect());
}

function clearHold() {
  if (gesture.holdTimer) { clearTimeout(gesture.holdTimer); gesture.holdTimer = 0; }
}

function activateRangeGesture(ev) {
  if (gesture.id == null) return;
  if (gesture.mode === 'range') return;
  clearHold();
  gesture.mode = 'range';
  gesture.moved = true;
  rangePending = null;
  hideRangeOverlay();
  if (state.lyricRange) {
    // Re-selecting: bring the full lyric list back on screen, then pick against its hit boxes.
    state.lyricRange = null;
    renderPreview();
  }
  const hits = lastRes && Array.isArray(lastRes.hits) ? lastRes.hits.slice() : [];
  const near = hitNearestY(ev.clientY, hits);
  const startHit = hits.find((h) => h.index === gesture.startIdx) || near;
  if (!startHit) {
    gesture.id = null;
    gesture.mode = '';
    return;
  }
  gesture.startIdx = startHit.index;
  gesture.endIdx = near ? near.index : startHit.index;
  gesture.hits = hits;
  try { els.preview.setPointerCapture(ev.pointerId); } catch { /* ignore */ }
  els.preview.classList.add('range-dragging');
  showRangeOverlay(gesture.startIdx, gesture.endIdx, hits);
  if (navigator.vibrate) { try { navigator.vibrate(8); } catch { /* ignore */ } }
}

function updateRangeGesture(ev) {
  if (!gesture.hits) return;
  const near = hitNearestY(ev.clientY, gesture.hits);
  if (!near) return;
  if (near.index !== gesture.endIdx) {
    gesture.endIdx = near.index;
    showRangeOverlay(gesture.startIdx, gesture.endIdx, gesture.hits);
  }
}

function applyCropDrag(dx, clientX) {
  if (!lastRes || !lastRes.crop) return;
  const rect = els.preview.getBoundingClientRect();
  if (!rect.width) return;
  const { S } = lastRes.crop;
  const x0 = clamp(gesture.startCrop + (dx * lastRes.width) / rect.width, lastRes.width - S, 0);
  state.depthX = clamp((lastRes.width / 2 - x0) / S, 0, 1);
  syncCrop();
  markInteraction();
  requestRender();
}

function bindPreviewPointer() {
  const cv = els.preview;

  // A held finger on a scrollable card arms range selection; block the page scroll once it is active.
  cv.addEventListener('touchmove', (e) => {
    if (gesture.mode === 'range' && e.cancelable) e.preventDefault();
  }, { passive: false });

  cv.addEventListener('pointerdown', (e) => {
    if (e.pointerType === 'mouse' && e.button !== 0) return;
    if (gesture.id !== null) return;
    const hit = hitAt(e);
    gesture.id = e.pointerId;
    gesture.mode = '';
    gesture.startX = e.clientX;
    gesture.startY = e.clientY;
    gesture.startIdx = hit ? hit.index : -1;
    gesture.endIdx = -1;
    gesture.hits = null;
    gesture.moved = false;
    gesture.startCrop = lastRes && lastRes.crop ? lastRes.crop.x0 : 0;
    clearHold();
    if (hit && e.pointerType !== 'mouse' && !canDirectRangeSelect() && safeGroups().length > 1) {
      gesture.holdTimer = setTimeout(() => {
        gesture.holdTimer = 0;
        if (gesture.id === e.pointerId && !gesture.moved) activateRangeGesture(e);
      }, LONG_PRESS_MS);
    }
  });

  cv.addEventListener('pointermove', (e) => {
    if (gesture.id === e.pointerId) {
      const dx = e.clientX - gesture.startX;
      const dy = e.clientY - gesture.startY;
      if (gesture.mode === 'range') {
        updateRangeGesture(e);
        return;
      }
      if (gesture.mode === 'crop') {
        applyCropDrag(dx, e.clientX);
        return;
      }
      if (gesture.moved) return;
      if (Math.hypot(dx, dy) < DRAG_SLOP) return;
      clearHold();
      gesture.moved = true;
      const vertical = Math.abs(dy) >= Math.abs(dx);
      const onLyric = gesture.startIdx >= 0;
      if (onLyric && (vertical || !canDragCrop()) && safeGroups().length > 1) {
        activateRangeGesture(e);
        return;
      }
      if (canDragCrop()) {
        gesture.mode = 'crop';
        try { cv.setPointerCapture(e.pointerId); } catch { /* ignore */ }
        cv.classList.add('dragging');
        applyCropDrag(dx, e.clientX);
        return;
      }
      gesture.id = null;
      gesture.moved = false;
      return;
    }
    if (e.pointerType && e.pointerType !== 'mouse') return;
    cv.classList.toggle('can-pick', !!hitAt(e));
  });

  const end = (e) => {
    if (gesture.id !== e.pointerId) return;
    clearHold();
    const mode = gesture.mode;
    const startIdx = gesture.startIdx;
    const endIdx = gesture.endIdx;
    const canceled = e.type === 'pointercancel';
    gesture.id = null;
    gesture.mode = '';
    gesture.hits = null;
    gesture.moved = false;
    if (mode === 'range') {
      hideRangeOverlay();
      cv.classList.remove('range-dragging');
      if (!canceled) {
        gesture.suppressClick = true;
        setTimeout(() => { gesture.suppressClick = false; }, 360);
        applyLyricRange(startIdx, endIdx);
        if (!desktopMQ.matches && mobileUI.drawerOpen) setMobileDrawer(false);
      }
    } else if (mode === 'crop') {
      cv.classList.remove('dragging');
      if (!canceled) {
        gesture.suppressClick = true;
        setTimeout(() => { gesture.suppressClick = false; }, 360);
        touch();
      }
    }
  };
  cv.addEventListener('pointerup', end);
  cv.addEventListener('pointercancel', end);
  cv.addEventListener('pointerleave', () => cv.classList.remove('can-pick'));
  cv.addEventListener('click', (e) => {
    if (gesture.suppressClick) { gesture.suppressClick = false; return; }
    if (!desktopMQ.matches && mobileUI.drawerOpen) {
      setMobileDrawer(false);
      return;
    }
    const h = hitAt(e);
    if (h) toggleFocus(h.index);
  });
}

function toggleFocus(index) {
  const set = new Set(state.focus);
  if (set.has(index)) set.delete(index); else set.add(index);
  state.focus = normFocus([...set]);
  syncPickerState(true);
  touch();
}

/* ====================================================================
 * 模板缩略图
 * ==================================================================== */

let thumbTimer = 0;
let thumbToken = 0;
let thumbCanvas = null;
let thumbDirty = true;

function templateThumbsVisible() {
  // On phones the template panel only exists on the "模板" tab; don't repaint five hidden canvases
  // after every keystroke or slider move while editing other panels.
  return desktopMQ.matches || (meta.mobileTab === 'template' && mobileUI.drawerOpen);
}

function scheduleThumbs() {
  thumbDirty = true;
  clearTimeout(thumbTimer);
  thumbTimer = setTimeout(() => { thumbTimer = 0; renderThumbs(); }, THUMB_DELAY);
}

async function renderThumbs() {
  if (document.hidden || !templateThumbsVisible()) return;
  const token = ++thumbToken;
  thumbDirty = false;
  if (!thumbCanvas) thumbCanvas = document.createElement('canvas');
  for (const t of TEMPLATE_ORDER) {
    if (token !== thumbToken) { thumbDirty = true; return; }
    const tile = els.tileBtns.find((b) => b.dataset.t === t);
    const target = tile && tile.querySelector('canvas');
    if (target) {
      try {
        const info = TEMPLATE_INFO[t];
        renderCard(thumbCanvas, { ...state, template: t, ratio: info.defaultRatio }, assets, {
          scale: THUMB_SCALE,
          purpose: 'thumb',
        });
        const ctx = target.getContext('2d');
        ctx.clearRect(0, 0, target.width, target.height);
        ctx.imageSmoothingQuality = 'high';
        const h = (thumbCanvas.height * target.width) / thumbCanvas.width;
        ctx.drawImage(thumbCanvas, 0, 0, target.width, h);
      } catch (err) {
        console.warn('[歌词卡片] 模板缩略图失败', t, err);
      }
    }
    // Yield to input/layout between tiles so scrolling the template panel stays smooth.
    await delay(0);
  }
}

/* ====================================================================
 * 界面与导航同步（桌面双栏 + 手机固定舞台与底部导航）
 * ==================================================================== */

function touch(o = {}) {
  markInteraction();
  requestRender();
  scheduleSave();
  if (o.thumbs !== false) scheduleThumbs();
  if (o.fonts) scheduleFonts();
}

function setPressed(container, value) {
  for (const b of qsa('button[data-v]', container)) {
    b.setAttribute('aria-pressed', String(b.dataset.v === String(value)));
  }
}

function onSeg(container, fn) {
  container.addEventListener('click', (e) => {
    const b = e.target.closest('button[data-v]');
    if (b && !b.disabled && container.contains(b)) fn(b.dataset.v);
  });
}

function setSwitch(btn, on) {
  btn.setAttribute('aria-checked', String(!!on));
}

function setValue(input, value) {
  if (input.value !== value) input.value = value;
}

function syncLyricsActions() {
  els.clearLyricsBtn.disabled = !state.lyrics.trim();
  // 显示注音 only matters once the lyrics have furigana markup.
  els.rubyRow.hidden = !hasRuby(state.lyrics);
}

function syncRatio() {
  const info = TEMPLATE_INFO[state.template];
  for (const b of qsa('button[data-v]', els.ratioSeg)) b.disabled = !info.ratios.includes(b.dataset.v);
  setPressed(els.ratioSeg, ratioFor(state.template, state.ratio));
  els.ratioHelp.hidden = info.ratios.includes('auto');
}

function syncDark() {
  const mode = modeOf(state.dark[state.template]);
  setPressed(els.darkSeg, mode);
  els.darkHelp.textContent = DARK_HELP[mode];
}

/** 景深 crop slider: shows the chosen point, or the cover's own focus while on auto. */
function syncCrop() {
  const auto = state.depthX === null;
  const x = auto ? (assets.analysis ? assets.analysis.focus.x : 0.5) : state.depthX;
  setValue(els.fCrop, String(Math.round(x * 100)));
  els.cropAuto.disabled = auto;
  els.cropAuto.textContent = auto ? '自动中' : '恢复自动';
}

function syncTemplateUI() {
  const t = state.template;
  const sup = TEMPLATE_INFO[t].supports;
  for (const b of els.tileBtns) b.setAttribute('aria-pressed', String(b.dataset.t === t));
  syncRatio();
  syncDark();
  els.blurRow.hidden = !sup.blur;
  if (sup.blur) setPressed(els.blurSeg, state.blur[t]);
  els.cropRow.hidden = !sup.crop;
  if (sup.crop) syncCrop();
  els.photoCoverRow.hidden = !sup.photoCover;
  if (sup.photoCover) setSwitch(els.swPhotoCover, state.showPhotoCover);
  for (const block of els.extraBlocks) {
    block.hidden = sup[block.dataset.x] === false;
  }
}

function syncExtras() {
  for (const block of els.extraBlocks) {
    const key = block.dataset.x;
    const on = !!state.extras[key];
    block.classList.toggle('on', on);
    setSwitch(block.querySelector('.switch'), on);
  }
  for (const fields of Object.values(EXTRA_FIELDS)) {
    for (const [id, key] of fields) setValue($(id), state.extras[key]);
  }
}

function syncFontChips() {
  for (const chip of qsa('.chip[data-v]', els.fontChips)) {
    chip.setAttribute('aria-pressed', String(chip.dataset.v === state.font));
  }
  els.customChip.hidden = !assets.customFont;
  if (assets.customFont) {
    const name = meta.customFontName || '导入的字体';
    els.customChip.querySelector('.chip-label').textContent = name;
    els.customChip.title = name;
  }
}

function syncScaleUI() {
  const pct = Math.round(state.scale * 100);
  els.fScale.value = String(pct);
  els.scaleOut.textContent = `${pct}%`;
  els.scaleReset.classList.toggle('can-reset', pct !== 100);
}

function syncModeHelp() {
  els.modeHelp.textContent = MODE_HELP[state.parseMode] || '';
}

function clearDrawerInlineSize() {
  els.editorPanel.style.flex = '';
  els.editorPanel.style.height = '';
  els.editorPanel.style.maxHeight = '';
  els.editorPanel.style.transform = '';
  els.preview.style.transform = '';
}

function drawerHeightLimits(tabName) {
  const layoutH = (els.layout && els.layout.clientHeight) || Math.max(360, window.innerHeight - 116);
  const maxFracH = Math.max(220, Math.round(layoutH * DRAWER_MAX_FRAC));
  if (tabName === 'content') return { minH: DRAWER_PEEK, maxH: maxFracH };
  const panelEl = tabName === 'template' ? els.panelTemplate : $(`panel-${tabName}`);
  const contentH = panelEl ? (DRAWER_PEEK + panelEl.scrollHeight) : maxFracH;
  const maxH = Math.min(maxFracH, Math.max(contentH, 180));
  return { minH: DRAWER_PEEK, maxH: Math.max(DRAWER_MIN_OPEN + 20, maxH) };
}

function syncNavigation({ scrollPanel = false } = {}) {
  const desktop = desktopMQ.matches;

  if (desktop) {
    document.body.classList.remove('mobile-compact-preview', 'mobile-drawer-closed', 'is-dragging-drawer');
    els.editorPanel.classList.remove('dragging-drawer');
    clearDrawerInlineSize();
    els.panelTemplate.hidden = false;
    for (const b of els.tabBtns) {
      const on = b.dataset.tab === meta.tab;
      b.setAttribute('aria-selected', String(on));
      b.tabIndex = on ? 0 : -1;
      $(`panel-${b.dataset.tab}`).hidden = !on;
    }
    syncPickerState();
    return;
  }

  // Phone layout: bottom nav drives draggable, pause-anywhere bottom drawer
  const cur = MOBILE_TABS.includes(meta.mobileTab) ? meta.mobileTab : 'content';
  meta.mobileTab = cur;
  els.panelTemplate.hidden = cur !== 'template';
  for (const name of TABS) {
    $(`panel-${name}`).hidden = cur !== name;
  }
  for (const b of els.mobileTabBtns) {
    const on = mobileUI.drawerOpen && b.dataset.mtab === cur;
    b.setAttribute('aria-selected', String(on));
  }

  const compact = mobileUI.drawerOpen && cur === 'content' && mobileUI.drawerHeight === null;
  document.body.classList.toggle('mobile-drawer-closed', !mobileUI.drawerOpen);
  document.body.classList.toggle('mobile-compact-preview', compact);

  if (mobileUI.drawerOpen && mobileUI.drawerHeight !== null) {
    const { maxH } = drawerHeightLimits(cur);
    const clampedH = clamp(Math.round(mobileUI.drawerHeight), DRAWER_MIN_OPEN, maxH);
    mobileUI.drawerHeight = clampedH;
    els.editorPanel.style.flex = '0 0 auto';
    els.editorPanel.style.height = `${clampedH}px`;
    els.editorPanel.style.maxHeight = 'none';
  } else {
    clearDrawerInlineSize();
  }

  els.drawerCollapseBtn.setAttribute('aria-expanded', String(mobileUI.drawerOpen));
  els.drawerCollapseBtn.setAttribute(
    'aria-label',
    mobileUI.drawerOpen ? '拖动调节高度或轻点收起设置面板' : '上拉或轻点展开设置面板',
  );

  if (scrollPanel && els.editorPanel) els.editorPanel.scrollTop = 0;
  syncPickerState();
}

function setMobileDrawer(open, height = null) {
  if (desktopMQ.matches) return;
  mobileUI.drawerOpen = !!open;
  mobileUI.drawerHeight = open ? (typeof height === 'number' ? height : null) : null;
  els.editorPanel.classList.remove('dragging-drawer');
  syncNavigation();
  requestRender();
  if (open && meta.mobileTab === 'template' && thumbDirty) scheduleThumbs();
}

function selectDesktopTab(name, { save = true } = {}) {
  if (!TABS.includes(name)) name = 'content';
  meta.tab = name;
  meta.mobileTab = name;
  syncNavigation();
  if (save) scheduleSave();
}

function selectMobileTab(name, { save = true, toggle = false } = {}) {
  if (!MOBILE_TABS.includes(name)) name = 'content';
  if (toggle && mobileUI.drawerOpen && meta.mobileTab === name) {
    setMobileDrawer(false);
    return;
  }
  meta.mobileTab = name;
  if (TABS.includes(name)) meta.tab = name;
  mobileUI.drawerOpen = true;
  mobileUI.drawerHeight = null;
  syncNavigation({ scrollPanel: true });
  requestRender();
  if (name === 'template' && thumbDirty) scheduleThumbs();
  if (save) scheduleSave();
}

function onTabKey(e) {
  const i = TABS.indexOf(meta.tab);
  let n;
  if (e.key === 'ArrowRight') n = (i + 1) % TABS.length;
  else if (e.key === 'ArrowLeft') n = (i - 1 + TABS.length) % TABS.length;
  else if (e.key === 'Home') n = 0;
  else if (e.key === 'End') n = TABS.length - 1;
  else return;
  e.preventDefault();
  selectDesktopTab(TABS[n]);
  $(`tab-${TABS[n]}`).focus();
}

function normalizeSignature(value) {
  return String(value || '').trim().replace(/\s+/g, ' ').slice(0, 24);
}

function signatureName() {
  return normalizeSignature(state.signature) || 'Nova';
}

function syncSignatureUI() {
  const text = `by ${signatureName()}`;
  if (els.wmSignature) els.wmSignature.textContent = text;
  if (els.swWatermark) els.swWatermark.setAttribute('aria-label', `角落署名 ${text}`);
}

function syncAll() {
  syncPreviewCursor();
  setValue(els.fTitle, state.title);
  setValue(els.fArtist, state.artist);
  setValue(els.fLyrics, state.lyrics);
  syncLyricsActions();
  setPressed(els.modeSeg, state.parseMode);
  syncModeHelp();
  setPressed(els.lineGapSeg, state.lineGap);
  setPressed(els.alignSeg, state.align);
  syncSignatureUI();
  setSwitch(els.swWatermark, state.watermark);
  setSwitch(els.swPhotoCover, state.showPhotoCover);
  setSwitch(els.swTrans, state.showTrans);
  setSwitch(els.swRuby, state.showRuby);
  syncScaleUI();
  syncFontChips();
  syncExtras();
  syncTemplateUI();
  syncSwatches();
  syncZoomUI();
  syncNavigation();
  syncPickerState();
}

/* ---------- 重点句列表与快捷条 ---------- */

let pickerKey = null;
let pickerStateKey = '';

function refreshPicker(groups) {
  const key = groups.map((g) => g.o).join('\u0001');
  if (key !== pickerKey) {
    pickerKey = key;
    rangePending = null;
    els.pickList.textContent = '';
    if (!groups.length) {
      const p = document.createElement('p');
      p.className = 'helper';
      p.textContent = '填入歌词后，可以在这里选重点句。';
      els.pickList.appendChild(p);
    } else {
      const frag = document.createDocumentFragment();
      groups.forEach((g, i) => {
        const b = document.createElement('button');
        b.type = 'button';
        b.className = 'pick';
        b.dataset.i = String(i);
        const o = stripRuby(g.o), t = stripRuby(g.t);
        b.title = t ? `${o}\n${t}` : o;
        const text = document.createElement('span');
        text.className = 'pick-text';
        text.textContent = o.replace(/\s*\n\s*/g, ' ');
        const tag = document.createElement('span');
        tag.className = 'pick-tag';
        tag.setAttribute('aria-hidden', 'true');
        b.append(text, tag);
        frag.appendChild(b);
      });
      els.pickList.appendChild(frag);
    }
    syncPickerState(true);
    return;
  }
  syncPickerState();
}

function syncPickerState(force = false) {
  const range = normalizedLyricRange();
  const rows = qsa('.pick', els.pickList);
  const count = rows.length;
  const mobileDrawerOpen = !desktopMQ.matches && mobileUI.drawerOpen;
  const direct = canDirectRangeSelect();
  const rangeKey = range ? `${range.start}-${range.end}` : '';
  const key = `${state.focus.join(',')}|${rangeKey}|${mobileDrawerOpen ? 1 : 0}|${direct ? 1 : 0}|${pickerMode}|${rangePending ?? ''}|${count}`;
  if (force) pickerStateKey = '';
  if (key === pickerStateKey) return;
  pickerStateKey = key;

  const set = new Set(state.focus);
  const rangeMode = pickerMode === 'range';
  setPressed(els.pickModeSeg, pickerMode);
  els.pickList.setAttribute('aria-label', rangeMode ? '点选歌词显示范围的起止句' : '选择重点句');
  for (const b of rows) {
    const i = Number(b.dataset.i);
    const tag = b.lastElementChild;
    b.classList.remove('in-range', 'range-endpoint', 'range-pending');
    if (rangeMode) {
      b.removeAttribute('aria-pressed');
      let label = '';
      if (rangePending === i) {
        b.classList.add('range-pending');
        label = '起点';
      } else if (range && i >= range.start && i <= range.end) {
        b.classList.add('in-range');
        if (range.start === range.end) {
          b.classList.add('range-endpoint');
          label = '仅此句';
        } else if (i === range.start) {
          b.classList.add('range-endpoint');
          label = '起点';
        } else if (i === range.end) {
          b.classList.add('range-endpoint');
          label = '终点';
        } else {
          label = '显示中';
        }
      }
      tag.hidden = !label;
      tag.textContent = label;
    } else {
      const on = set.has(i);
      b.setAttribute('aria-pressed', String(on));
      tag.hidden = false;
      tag.textContent = on ? '重点' : '普通';
    }
  }
  const n = state.focus.length;
  if (rangeMode) {
    els.pickClear.textContent = '显示全部';
    els.pickClear.disabled = !range && rangePending === null;
  } else {
    els.pickClear.textContent = '清除';
    els.pickClear.disabled = n === 0;
  }
  els.pickRangeBtn.disabled = count < 2;
  els.pickRangeBtn.textContent = range ? '重选范围' : '选歌词范围';

  if (range) {
    const base = range.start === range.end
      ? `只显示第 ${range.start + 1} 句`
      : `显示第 ${range.start + 1}–${range.end + 1} 句`;
    els.focusBadge.textContent = n ? `${base} · ${n} 句重点` : base;
  } else {
    els.focusBadge.textContent = n ? `已选 ${n} 句` : '未选';
  }
  els.focusBadge.classList.toggle('has-focus', n > 0 || !!range);
  els.clearRange.hidden = !range;
  els.quickClearFocus.hidden = n === 0;

  if (rangeMode) {
    if (rangePending !== null) {
      els.pickerHelp.textContent = `已选第 ${rangePending + 1} 句为起点，再点一句设为结束；点同一句两次只显示该句。`;
    } else if (range) {
      els.pickerHelp.textContent = `正在显示${rangeText(range)}，再点两句可以重新选择。`;
    } else {
      els.pickerHelp.textContent = '先点开始句，再点结束句；点同一句两次只显示该句。';
    }
  } else {
    els.pickerHelp.textContent = '不选时每句同等显示，也可直接点预览图。';
  }

  let hint;
  if (range) {
    hint = n ? `显示${rangeText(range)} · ${n} 句重点` : `显示${rangeText(range)}`;
  } else if (mobileDrawerOpen) {
    hint = n ? `已选 ${n} 句重点 · 轻点预览看大图` : '点句设重点 · 轻点预览看大图';
  } else {
    hint = n ? `已选 ${n} 句重点` : '点句设重点';
  }
  els.focusHint.textContent = hint;
}

/* ---------- 色板 ---------- */

const customSwatch = { el: null, input: null, face: null };

function makeCustomSwatch() {
  const el = document.createElement('div');
  el.className = 'swatch swatch-custom';
  el.title = '自选颜色';
  const face = document.createElement('span');
  face.innerHTML = PLUS_SVG;
  const input = document.createElement('input');
  input.type = 'color';
  input.value = '#5daee6';
  input.setAttribute('aria-label', '自选颜色');
  input.addEventListener('input', () => {
    state.seed = input.value.toUpperCase();
    onSeedChanged();
  });
  el.append(face, input);
  Object.assign(customSwatch, { el, input, face });
}

function buildSwatches() {
  els.swatches.textContent = '';
  assets.seeds.forEach((seed, i) => {
    const hex = seed.toUpperCase();
    const b = document.createElement('button');
    b.type = 'button';
    b.className = 'swatch';
    b.dataset.seed = hex;
    const role = { base: '主色', accent: '强调色', vivid: '封面里的颜色', neutral: '封面里的无彩色' }[assets.analysis?.swatches[i]?.role] || '封面里的颜色';
    b.setAttribute('aria-label', `${role} ${hex}`);
    b.title = `${role} ${hex}`;
    const face = document.createElement('span');
    let p80 = hex;
    let t80 = hex;
    try {
      const sc = makeScheme(hex, 'tonal');
      p80 = sc.p(80);
      t80 = sc.t(80);
    } catch { /* fallback */ }
    face.style.setProperty('--c1', hex);
    face.style.setProperty('--c2', p80);
    face.style.setProperty('--c3', t80);
    b.appendChild(face);
    els.swatches.appendChild(b);
  });
  els.swatches.appendChild(customSwatch.el);
  syncSwatches();
}

function syncSwatches() {
  if (!customSwatch.el) return;
  const cur = String(state.seed).toUpperCase();
  let matched = false;
  for (const b of qsa('.swatch[data-seed]', els.swatches)) {
    const on = b.dataset.seed === cur;
    matched = matched || on;
    b.setAttribute('aria-pressed', String(on));
  }
  customSwatch.el.classList.toggle('is-on', !matched);
  customSwatch.face.style.background = matched ? '' : cur;
  if (!matched && customSwatch.input.value.toUpperCase() !== cur) customSwatch.input.value = cur.toLowerCase();
  if (els.eyedropDot) els.eyedropDot.style.background = cur;
  if (els.eyedropHex) els.eyedropHex.textContent = cur;
}

function setEyedropperOpen(open) {
  if (!els.eyedropBox) return;
  const on = !!open;
  els.eyedropBox.hidden = !on;
  els.eyedropBtn.setAttribute('aria-expanded', String(on));
  if (on) {
    if (coverSource) drawSquareCrop(els.eyedropCanvas, coverSource);
    requestAnimationFrame(() => els.eyedropBox.scrollIntoView({ block: 'nearest', behavior: 'smooth' }));
  } else if (els.eyedropLoupe) {
    els.eyedropLoupe.hidden = true;
  }
}

function sampleEyedropper(clientX, clientY, showLoupe) {
  const cv = els.eyedropCanvas;
  const ctx = cv && cv.getContext('2d', { willReadFrequently: true });
  if (!ctx) return;
  const rect = cv.getBoundingClientRect();
  if (!rect.width || !rect.height) return;
  const nx = clamp((clientX - rect.left) / rect.width, 0, 0.999);
  const ny = clamp((clientY - rect.top) / rect.height, 0, 0.999);
  const px = Math.floor(nx * cv.width);
  const py = Math.floor(ny * cv.height);
  const x0 = Math.max(0, px - 1), y0 = Math.max(0, py - 1);
  const w = Math.min(cv.width - x0, 3), h = Math.min(cv.height - y0, 3);
  try {
    const data = ctx.getImageData(x0, y0, w, h).data;
    let r = 0, g = 0, b = 0, n = 0;
    for (let i = 0; i < data.length; i += 4) { r += data[i]; g += data[i + 1]; b += data[i + 2]; n += 1; }
    if (!n) return;
    const hex = rgbToHex([r / n, g / n, b / n]);
    if (els.eyedropLoupe) {
      els.eyedropLoupe.hidden = !showLoupe;
      els.eyedropLoupe.style.left = `${(nx * 100).toFixed(1)}%`;
      els.eyedropLoupe.style.top = `${(ny * 100).toFixed(1)}%`;
      els.eyedropLoupe.style.background = hex;
    }
    if (state.seed !== hex) {
      state.seed = hex;
      onSeedChanged();
    }
  } catch (err) {
    console.warn('[歌词卡片] 封面吸色失败', err);
  }
}

function onSeedChanged() {
  syncSwatches();
  applyTheme();
  touch();
}

/* ====================================================================
 * 事件绑定
 * ==================================================================== */

function selectTemplate(t) {
  if (!TEMPLATE_INFO[t] || t === state.template) return;
  state.template = t;
  state.ratio = TEMPLATE_INFO[t].defaultRatio;
  syncTemplateUI();
  syncPreviewCursor();
  touch({ thumbs: false });
}

async function pasteLyricsFromClipboard() {
  if (!navigator.clipboard || typeof navigator.clipboard.readText !== 'function') {
    els.fLyrics.focus();
    toast('当前环境不支持一键读取，请长按歌词框粘贴。');
    return;
  }
  try {
    const text = await navigator.clipboard.readText();
    if (!text || !text.trim()) {
      toast('剪贴板里没有文字。');
      return;
    }
    state.lyrics = text.slice(0, 40000);
    state.focus = [];
    state.lyricRange = null;
    setValue(els.fLyrics, state.lyrics);
    syncLyricsActions();
    touch({ fonts: true });
    toast('已粘贴歌词');
  } catch {
    els.fLyrics.focus();
    toast('浏览器未授权读取剪贴板，请直接长按歌词框粘贴。');
  }
}

function bindEditor() {
  // 模板与比例
  els.tiles.addEventListener('click', (e) => {
    const b = e.target.closest('.tile');
    if (b) selectTemplate(b.dataset.t);
  });
  onSeg(els.ratioSeg, (v) => {
    if (!RATIOS.includes(v) || !TEMPLATE_INFO[state.template].ratios.includes(v)) return;
    state.ratio = v;
    syncRatio();
    touch({ thumbs: false });
  });

  // 桌面标签 & 手机底部导航
  els.tabs.addEventListener('click', (e) => {
    const b = e.target.closest('[role="tab"]');
    if (b) selectDesktopTab(b.dataset.tab);
  });
  els.tabs.addEventListener('keydown', onTabKey);

  els.mobileNav.addEventListener('click', (e) => {
    const b = e.target.closest('[role="tab"]');
    if (b) selectMobileTab(b.dataset.mtab, { toggle: true });
  });

  // 手机端：点击迷你预览条收起抽屉看完整预览；点击预览区空白背景也可收起抽屉
  els.miniPreviewBtn.addEventListener('click', () => setMobileDrawer(false));
  els.stage.addEventListener('click', (e) => {
    if (!desktopMQ.matches && mobileUI.drawerOpen && e.target === els.stage) {
      setMobileDrawer(false);
    }
  });

  // 手机端抽屉顶栏把手：纯 GPU transform 跟手拖动（拖动期零重排、零 Canvas 重绘），松手停在当前高度并定格高清重绘
  let drawerDrag = null;
  const applyDragFrame = () => {
    if (!drawerDrag) return;
    drawerDrag.raf = 0;
    const d = drawerDrag;
    const shiftY = Math.max(0, d.maxH - d.curH);
    els.editorPanel.style.transform = `translate3d(0, ${shiftY.toFixed(1)}px, 0)`;

    if (d.baseW > 0 && d.aspect > 0) {
      const availH = Math.max(88, d.layoutH - d.curH - d.footerH - 22);
      const fitW = availH / d.aspect;
      const minW = Math.min(d.stageW, 108);
      const targetW = clamp(fitW, minW, d.stageW);
      const targetH = targetW * d.aspect;
      const targetCenterY = targetH <= availH
        ? (d.layoutTop + 8 + availH / 2)
        : (d.layoutTop + 10 + targetH / 2);
      const scale = targetW / d.baseW;
      const ty = targetCenterY - d.baseCenterY;
      els.preview.style.transform = `translate3d(0, ${ty.toFixed(1)}px, 0) scale(${scale.toFixed(4)})`;
    }
  };

  els.drawerBar.addEventListener('pointerdown', (e) => {
    if (desktopMQ.matches || (e.pointerType === 'mouse' && e.button !== 0)) return;
    const startH = Math.round(els.editorPanel.getBoundingClientRect().height);
    drawerDrag = {
      id: e.pointerId,
      startY: e.clientY,
      lastY: e.clientY,
      lastT: performance.now(),
      vy: 0,
      startH,
      curH: startH,
      wasOpen: mobileUI.drawerOpen,
      wasCompact: document.body.classList.contains('mobile-compact-preview'),
      moved: false,
      raf: 0,
      maxH: 0,
      layoutTop: 0,
      layoutH: 0,
      footerH: 36,
      stageW: 0,
      baseW: 0,
      baseCenterY: 0,
      aspect: 1.5,
    };
    try { els.drawerBar.setPointerCapture(e.pointerId); } catch { /* ignore */ }
  });
  els.drawerBar.addEventListener('pointermove', (e) => {
    if (!drawerDrag || e.pointerId !== drawerDrag.id) return;
    const rawDy = e.clientY - drawerDrag.startY;
    if (!drawerDrag.moved && Math.abs(rawDy) < 5) return;
    if (!drawerDrag.moved) {
      drawerDrag.moved = true;
      // Activate compositor-only overlay mode once; zero DOM layout reflows after this frame
      document.body.classList.add('is-dragging-drawer');
      if (!drawerDrag.wasOpen) document.body.classList.remove('mobile-drawer-closed');
      if (drawerDrag.wasCompact) document.body.classList.remove('mobile-compact-preview');
      const limits = drawerHeightLimits(meta.mobileTab);
      drawerDrag.maxH = drawerDrag.wasCompact ? limits.maxH : Math.max(limits.maxH, drawerDrag.startH);
      if (drawerDrag.wasCompact) {
        drawerDrag.startH = Math.min(drawerDrag.startH, drawerDrag.maxH);
      }
      els.editorPanel.classList.add('dragging-drawer');
      els.editorPanel.style.flex = 'none';
      els.editorPanel.style.height = `${drawerDrag.maxH}px`;
      els.editorPanel.style.maxHeight = 'none';
      // If coming from compact Content mode, preview was hidden — render it once before measuring
      if (drawerDrag.wasCompact) renderPreview();
      const lr = els.layout.getBoundingClientRect();
      const pr = els.preview.getBoundingClientRect();
      const fr = els.pane.querySelector('.preview-footer')?.getBoundingClientRect();
      drawerDrag.layoutTop = lr.top;
      drawerDrag.layoutH = lr.height;
      drawerDrag.footerH = fr ? Math.max(24, fr.height) : 36;
      drawerDrag.stageW = Math.max(180, els.stage.clientWidth || (lr.width - 28));
      drawerDrag.baseW = pr.width;
      drawerDrag.baseCenterY = pr.top + pr.height / 2;
      drawerDrag.aspect = (pr.width > 0 && pr.height > 0)
        ? (pr.height / pr.width)
        : (lastRes ? lastRes.height / lastRes.width : 1.5);
      drawerDrag.curH = clamp(drawerDrag.startH - rawDy, DRAWER_PEEK, drawerDrag.maxH);
      applyDragFrame();
      return;
    }
    const now = performance.now();
    const dt = Math.max(1, now - drawerDrag.lastT);
    drawerDrag.vy = (e.clientY - drawerDrag.lastY) / dt;
    drawerDrag.lastY = e.clientY;
    drawerDrag.lastT = now;

    drawerDrag.curH = clamp(drawerDrag.startH - rawDy, DRAWER_PEEK, drawerDrag.maxH);
    if (!drawerDrag.raf) drawerDrag.raf = requestAnimationFrame(applyDragFrame);
  });
  const endDrawerDrag = (e) => {
    if (!drawerDrag || e.pointerId !== drawerDrag.id) return;
    const d = drawerDrag;
    drawerDrag = null;
    if (d.raf) cancelAnimationFrame(d.raf);
    document.body.classList.remove('is-dragging-drawer');
    els.editorPanel.classList.remove('dragging-drawer');
    els.editorPanel.style.transform = '';
    els.preview.style.transform = '';

    if (e.type === 'pointercancel') {
      syncNavigation();
      requestRender();
      return;
    }
    if (!d.moved) {
      // Tap on handle toggles collapsed <-> default open
      setMobileDrawer(!d.wasOpen, null);
      return;
    }
    const closeByFlick = d.vy > 0.75 && d.curH < 170;
    const closeByPos = d.curH < DRAWER_MIN_OPEN || (!d.wasOpen && d.curH < 64);
    if (closeByPos || closeByFlick) {
      setMobileDrawer(false);
    } else if (meta.mobileTab === 'content' && d.curH >= d.maxH - 24) {
      setMobileDrawer(true, null);
    } else {
      setMobileDrawer(true, Math.round(d.curH));
    }
  };
  els.drawerBar.addEventListener('pointerup', endDrawerDrag);
  els.drawerBar.addEventListener('pointercancel', endDrawerDrag);
  els.drawerCollapseBtn.addEventListener('click', (e) => {
    if (e.detail === 0) setMobileDrawer(!mobileUI.drawerOpen, null);
  });

  // 内容编辑
  els.fTitle.addEventListener('input', () => {
    state.title = els.fTitle.value;
    touch({ fonts: true });
  });
  els.fArtist.addEventListener('input', () => {
    state.artist = els.fArtist.value;
    touch({ fonts: true });
  });
  els.fLyrics.addEventListener('input', () => {
    state.lyrics = els.fLyrics.value;
    state.lyricRange = null;
    rangePending = null;
    syncLyricsActions();
    touch({ fonts: true });
  });
  els.importMediaBtn.addEventListener('click', () => els.mediaInput.click());
  els.mediaInput.addEventListener('change', () => {
    const file = els.mediaInput.files && els.mediaInput.files[0];
    els.mediaInput.value = '';
    if (file) importMediaOrLyricsFile(file);
  });
  els.pasteLyricsBtn.addEventListener('click', pasteLyricsFromClipboard);
  els.clearLyricsBtn.addEventListener('click', () => {
    state.lyrics = '';
    state.focus = [];
    state.lyricRange = null;
    rangePending = null;
    setValue(els.fLyrics, '');
    syncLyricsActions();
    touch({ fonts: true });
    els.fLyrics.focus();
  });

  els.coverBtn.addEventListener('click', () => els.coverInput.click());
  els.coverInput.addEventListener('change', () => {
    const file = els.coverInput.files && els.coverInput.files[0];
    els.coverInput.value = '';
    if (file) loadCoverBlob(file);
  });

  onSeg(els.modeSeg, (v) => {
    if (!PARSE_MODES.includes(v) || v === state.parseMode) return;
    state.parseMode = v;
    state.focus = [];
    state.lyricRange = null;
    rangePending = null;
    setPressed(els.modeSeg, v);
    syncModeHelp();
    touch();
  });

  // 歌词显示（重点句 / 起止句范围）
  const clearAllFocus = () => {
    state.focus = [];
    syncPickerState();
    touch();
  };
  onSeg(els.pickModeSeg, (v) => setPickerMode(v));
  els.pickList.addEventListener('click', (e) => {
    const b = e.target.closest('.pick');
    if (!b) return;
    const i = Number(b.dataset.i);
    if (pickerMode === 'range') chooseRangeRow(i);
    else toggleFocus(i);
  });
  els.pickClear.addEventListener('click', () => {
    if (pickerMode === 'range') clearLyricRange();
    else clearAllFocus();
  });
  els.quickClearFocus.addEventListener('click', clearAllFocus);
  els.clearRange.addEventListener('click', clearLyricRange);
  els.pickRangeBtn.addEventListener('click', openRangePicker);

  // 预览缩放（固定档位：100% / 150% / 200%）
  els.zoomIn.addEventListener('click', () => stepPreviewZoom(1));
  els.zoomOut.addEventListener('click', () => stepPreviewZoom(-1));
  els.zoomReadout.addEventListener('click', () => setPreviewZoom(1));

  bindPreviewPointer();

  // 配色
  els.swatches.addEventListener('click', (e) => {
    const b = e.target.closest('.swatch[data-seed]');
    if (!b) return;
    state.seed = b.dataset.seed;
    onSeedChanged();
  });
  els.eyedropBtn.addEventListener('click', () => setEyedropperOpen(els.eyedropBox.hidden));
  els.eyedropDone.addEventListener('click', () => setEyedropperOpen(false));
  let eyedropId = null;
  els.eyedropCanvas.addEventListener('pointerdown', (e) => {
    if (e.pointerType === 'mouse' && e.button !== 0) return;
    eyedropId = e.pointerId;
    try { els.eyedropCanvas.setPointerCapture(e.pointerId); } catch { /* ignore */ }
    sampleEyedropper(e.clientX, e.clientY, true);
  });
  els.eyedropCanvas.addEventListener('pointermove', (e) => {
    if (eyedropId !== e.pointerId) return;
    sampleEyedropper(e.clientX, e.clientY, true);
  });
  const endEyedrop = (e) => {
    if (eyedropId !== e.pointerId) return;
    eyedropId = null;
    if (els.eyedropLoupe) els.eyedropLoupe.hidden = true;
  };
  els.eyedropCanvas.addEventListener('pointerup', endEyedrop);
  els.eyedropCanvas.addEventListener('pointercancel', endEyedrop);

  onSeg(els.darkSeg, (v) => {
    if (!DARK_MODES.includes(v)) return;
    state.dark[state.template] = v;
    syncDark();
    touch();
  });
  onSeg(els.blurSeg, (v) => {
    const t = state.template;
    if (!BLUR_LEVELS.includes(v) || !TEMPLATE_INFO[t].supports.blur) return;
    state.blur[t] = v;
    setPressed(els.blurSeg, v);
    touch();
  });
  els.fCrop.addEventListener('input', () => {
    state.depthX = clamp(Number(els.fCrop.value) / 100, 0, 1);
    syncCrop();
    touch({ thumbs: false });
  });
  els.cropAuto.addEventListener('click', () => {
    state.depthX = null;
    syncCrop();
    touch();
  });
  els.swPhotoCover.addEventListener('click', () => {
    state.showPhotoCover = !state.showPhotoCover;
    setSwitch(els.swPhotoCover, state.showPhotoCover);
    touch();
  });

  // 文字
  els.fontChips.addEventListener('click', (e) => {
    const chip = e.target.closest('.chip[data-v]');
    if (!chip || chip.hidden) return;
    if (chip.dataset.v === 'custom' && !assets.customFont) return;
    state.font = chip.dataset.v;
    syncFontChips();
    touch({ fonts: true });
  });
  els.fontBtn.addEventListener('click', () => els.fontInput.click());
  els.fontInput.addEventListener('change', () => {
    const file = els.fontInput.files && els.fontInput.files[0];
    els.fontInput.value = '';
    importFont(file);
  });
  els.fScale.addEventListener('input', () => {
    state.scale = clamp(Number(els.fScale.value) / 100, 0.8, 1.3);
    syncScaleUI();
    touch();
  });
  els.scaleReset.addEventListener('click', () => {
    if (Math.round(state.scale * 100) === 100) return;
    state.scale = 1;
    syncScaleUI();
    touch();
    flash('字号已恢复 100%');
  });
  onSeg(els.lineGapSeg, (v) => {
    if (!LINE_GAPS.includes(v) || v === state.lineGap) return;
    state.lineGap = v;
    setPressed(els.lineGapSeg, v);
    touch();
  });
  onSeg(els.alignSeg, (v) => {
    if (!ALIGNS.includes(v)) return;
    state.align = v;
    setPressed(els.alignSeg, v);
    touch();
  });
  els.swTrans.addEventListener('click', () => {
    state.showTrans = !state.showTrans;
    setSwitch(els.swTrans, state.showTrans);
    touch();
  });
  els.swRuby.addEventListener('click', () => {
    state.showRuby = !state.showRuby;
    setSwitch(els.swRuby, state.showRuby);
    touch();
  });

  // 附加
  for (const block of els.extraBlocks) {
    const key = block.dataset.x;
    block.querySelector('.switch').addEventListener('click', () => {
      state.extras[key] = !state.extras[key];
      block.classList.toggle('on', state.extras[key]);
      setSwitch(block.querySelector('.switch'), state.extras[key]);
      if (key === 'qr' && state.extras.qr) loadQrAndRender({ warnOffline: true });
      touch();
    });
  }
  for (const fields of Object.values(EXTRA_FIELDS)) {
    for (const [id, key] of fields) {
      $(id).addEventListener('input', (e) => {
        state.extras[key] = e.target.value;
        if (key === 'dateText') meta.dateEdited = true;
        if (key === 'link' && state.extras.qr && e.target.value.trim()) loadQrAndRender({ warnOffline: true });
        touch();
      });
    }
  }
}

/* ---------- 拖放、粘贴封面与导入本地音乐 / 歌词文件 ---------- */

const SHORT_LYRIC_LIMIT = 6;
const MAX_MEDIA_BYTES = 512 * 1024 * 1024;
const lpick = {
  open: false,
  opener: null,
  lines: [],
  selected: new Set(),
  durStr: '',
  firstAnyTime: '',
  syncProgress: false,
};

async function readTextSmart(blob) {
  const buf = await blob.arrayBuffer();
  try {
    return new TextDecoder('utf-8', { fatal: true }).decode(buf);
  } catch {
    try { return new TextDecoder('gb18030').decode(buf); }
    catch { return new TextDecoder('utf-8').decode(buf); }
  }
}

function inferFromFileName(name) {
  const base = String(name || '').replace(/\.[a-z0-9]+$/i, '').trim();
  const sep = base.indexOf(' - ');
  if (sep > 0) {
    return {
      artist: base.slice(0, sep).trim().slice(0, 120),
      title: base.slice(sep + 3).trim().slice(0, 120),
    };
  }
  return { artist: '', title: base.slice(0, 120) };
}

function syncLyricPickerUI() {
  const sel = [...lpick.selected].sort((a, b) => a - b);
  const count = sel.length;
  els.lyricPickClear.disabled = count === 0;
  els.lyricPickApply.disabled = count === 0;
  els.lyricPickApply.textContent = count ? `填入已选 ${count} 句` : '请点选要分享的歌词';

  const firstTimed = sel.map((i) => lpick.lines[i]).find((l) => l && l.timeSec !== null);
  const curStr = firstTimed ? formatClock(firstTimed.timeSec) : (lpick.firstAnyTime || state.extras.cur);
  const durStr = lpick.durStr || state.extras.dur;
  els.lyricTimePreview.textContent = `${curStr} / ${durStr}`;
}

function openLyricPicker(lines, { title = '', artist = '', durSec = null, opener = null } = {}) {
  if (exp.open) closeExport();
  lpick.open = true;
  lpick.opener = opener || document.activeElement;
  lpick.lines = lines;
  lpick.selected = new Set();

  const firstAny = lines.find((l) => l.timeSec !== null);
  lpick.firstAnyTime = firstAny ? formatClock(firstAny.timeSec) : '';
  lpick.durStr = Number.isFinite(durSec) && durSec > 0 ? formatClock(durSec) : '';
  lpick.syncProgress = !!state.extras.progress;

  const songHead = [title, artist].filter(Boolean).join(' · ');
  els.lyricPickSub.textContent = songHead
    ? `${songHead} · 共 ${lines.length} 句（轻点多选，可跳句）`
    : `共 ${lines.length} 句 · 轻点多选，可跳过中间句`;

  els.lyricPickList.textContent = '';
  const frag = document.createDocumentFragment();
  lines.forEach((item, idx) => {
    const btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'lpick-item';
    btn.dataset.i = String(idx);
    btn.setAttribute('aria-pressed', 'false');

    const body = document.createElement('span');
    body.className = 'lpick-body';
    const orig = document.createElement('span');
    orig.className = 'lpick-orig';
    orig.textContent = stripRuby(item.o).replace(/\s*\n\s*/g, ' ');
    body.appendChild(orig);
    if (item.t && item.t.trim()) {
      const trans = document.createElement('span');
      trans.className = 'lpick-trans';
      trans.textContent = stripRuby(item.t).replace(/\s*\n\s*/g, ' ');
      body.appendChild(trans);
    }
    btn.appendChild(body);

    if (item.timeSec !== null) {
      const time = document.createElement('span');
      time.className = 'lpick-time';
      time.textContent = formatClock(item.timeSec);
      btn.appendChild(time);
    }
    frag.appendChild(btn);
  });
  els.lyricPickList.appendChild(frag);

  const hasTime = lines.some((l) => l.timeSec !== null);
  const supportsProg = !!TEMPLATE_INFO[state.template]?.supports?.progress;
  els.lyricTimeRow.hidden = !(hasTime && supportsProg);
  setSwitch(els.swSyncProgress, lpick.syncProgress);
  syncLyricPickerUI();

  document.body.classList.remove('dragging');
  els.lyricPickDlg.hidden = false;
  document.body.classList.add('modal-open');
  setInert(true);
  document.addEventListener('keydown', onDialogKey, true);
  els.lyricPickList.scrollTop = 0;
  els.lyricPickClose.focus();
}

function closeLyricPicker() {
  if (!lpick.open) return;
  lpick.open = false;
  document.removeEventListener('keydown', onDialogKey, true);
  els.lyricPickDlg.hidden = true;
  document.body.classList.remove('modal-open');
  setInert(false);
  els.lyricPickList.textContent = '';
  lpick.lines = [];
  lpick.selected.clear();
  const opener = lpick.opener;
  lpick.opener = null;
  if (opener && opener.isConnected && opener.getClientRects().length > 0) opener.focus();
}

function applyLyricPicker() {
  const sel = [...lpick.selected].sort((a, b) => a - b);
  if (!sel.length) return;
  const picked = sel.map((i) => lpick.lines[i]).filter(Boolean);
  const out = serializePickedLines(picked);
  state.lyrics = out.text.slice(0, 40000);
  if (out.parseMode) state.parseMode = out.parseMode;
  state.focus = [];
  state.lyricRange = null;

  const firstTimed = picked.find((l) => l.timeSec !== null);
  if (firstTimed) state.extras.cur = formatClock(firstTimed.timeSec);
  if (lpick.durStr) state.extras.dur = lpick.durStr;
  if (!els.lyricTimeRow.hidden) state.extras.progress = lpick.syncProgress;

  closeLyricPicker();
  if (!desktopMQ.matches) setMobileDrawer(false);
  syncAll();
  touch({ fonts: true });
  flash(`已填入 ${picked.length} 句歌词`);
}

function bindLyricPicker() {
  els.lyricPickClose.addEventListener('click', closeLyricPicker);
  els.lyricPickDlg.addEventListener('click', (e) => {
    if (e.target === els.lyricPickDlg) closeLyricPicker();
  });
  els.lyricPickList.addEventListener('click', (e) => {
    const btn = e.target.closest('.lpick-item');
    if (!btn) return;
    const idx = Number(btn.dataset.i);
    if (!Number.isInteger(idx)) return;
    if (lpick.selected.has(idx)) {
      lpick.selected.delete(idx);
      btn.setAttribute('aria-pressed', 'false');
    } else {
      lpick.selected.add(idx);
      btn.setAttribute('aria-pressed', 'true');
    }
    syncLyricPickerUI();
  });
  els.lyricPickClear.addEventListener('click', () => {
    lpick.selected.clear();
    for (const btn of qsa('.lpick-item[aria-pressed="true"]', els.lyricPickList)) {
      btn.setAttribute('aria-pressed', 'false');
    }
    syncLyricPickerUI();
  });
  els.swSyncProgress.addEventListener('click', () => {
    lpick.syncProgress = !lpick.syncProgress;
    setSwitch(els.swSyncProgress, lpick.syncProgress);
  });
  els.lyricPickApply.addEventListener('click', applyLyricPicker);
}

async function importMediaOrLyricsFile(file) {
  if (!file) return false;
  if (isImageFile(file)) return loadCoverBlob(file);
  if (file.size > MAX_MEDIA_BYTES) {
    toast('文件太大，请选择 500 MB 以内的音乐或歌词文件。', true);
    return false;
  }

  if (isLyricFile(file)) {
    let raw = '';
    try { raw = await readTextSmart(file); }
    catch { toast('歌词文件读取失败，请重试。', true); return false; }
    const parsed = parseTimedLyrics(raw, state.parseMode);
    if (!parsed.lines.length) {
      toast('这个文件里没有识别到有效歌词。', true);
      return false;
    }
    if (parsed.title) state.title = parsed.title.slice(0, 120);
    if (parsed.artist) state.artist = parsed.artist.slice(0, 120);
    if (Number.isFinite(parsed.durationSec) && parsed.durationSec > 0) {
      state.extras.dur = formatClock(parsed.durationSec);
    }

    if (parsed.lines.length <= SHORT_LYRIC_LIMIT) {
      const out = serializePickedLines(parsed.lines);
      state.lyrics = out.text.slice(0, 40000);
      if (out.parseMode) state.parseMode = out.parseMode;
      state.focus = [];
      state.lyricRange = null;
      const firstTimed = parsed.lines.find((l) => l.timeSec !== null);
      if (firstTimed) state.extras.cur = formatClock(firstTimed.timeSec);
      syncAll();
      touch({ fonts: true });
      toast(`已导入 ${parsed.lines.length} 句歌词`);
      return true;
    }

    syncAll();
    touch({ fonts: true });
    openLyricPicker(parsed.lines, {
      title: state.title,
      artist: state.artist,
      durSec: parsed.durationSec,
      opener: els.importMediaBtn,
    });
    return true;
  }

  if (isAudioFile(file)) {
    let info;
    try {
      info = await extractAudioMetadata(file);
    } catch (err) {
      console.warn('[歌词卡片] 音频解析失败', err);
      toast('暂无法读取这个音频文件，请确认是 .m4a、.mp3 或 .flac 格式。', true);
      return false;
    }

    let gotCover = false;
    if (info.coverBlob) {
      gotCover = await loadCoverBlob(info.coverBlob, { user: false, persist: true });
    }
    const inferred = inferFromFileName(file.name);
    const nextTitle = info.title || (!state.title ? inferred.title : '');
    const nextArtist = info.artist || (!state.artist ? inferred.artist : '');
    if (nextTitle) state.title = nextTitle.slice(0, 120);
    if (nextArtist) state.artist = nextArtist.slice(0, 120);

    const parsed = info.lyrics ? parseTimedLyrics(info.lyrics, state.parseMode) : { lines: [], durationSec: null, title: '', artist: '' };
    if (!state.title && parsed.title) state.title = parsed.title.slice(0, 120);
    if (!state.artist && parsed.artist) state.artist = parsed.artist.slice(0, 120);

    const durSec = info.durationSec || parsed.durationSec || null;
    if (Number.isFinite(durSec) && durSec > 0) {
      state.extras.dur = formatClock(durSec);
    }

    if (!parsed.lines.length) {
      syncAll();
      touch({ fonts: true });
      if (gotCover || nextTitle || nextArtist) {
        toast('已提取封面与歌曲信息（该音频未内嵌歌词）');
      } else {
        toast('该音频内未找到内嵌封面或歌词。', true);
      }
      return true;
    }

    if (parsed.lines.length <= SHORT_LYRIC_LIMIT) {
      const out = serializePickedLines(parsed.lines);
      state.lyrics = out.text.slice(0, 40000);
      if (out.parseMode) state.parseMode = out.parseMode;
      state.focus = [];
      state.lyricRange = null;
      const firstTimed = parsed.lines.find((l) => l.timeSec !== null);
      if (firstTimed) state.extras.cur = formatClock(firstTimed.timeSec);
      syncAll();
      touch({ fonts: true });
      toast('已导入歌曲信息与歌词');
      return true;
    }

    syncAll();
    touch({ fonts: true });
    openLyricPicker(parsed.lines, {
      title: state.title,
      artist: state.artist,
      durSec,
      opener: els.importMediaBtn,
    });
    return true;
  }

  toast('请拖入图片，或 .m4a、.mp3、.flac、.lrc、.ttml 文件。', true);
  return false;
}

function hasFiles(e) {
  const types = e.dataTransfer && e.dataTransfer.types;
  return !!types && Array.from(types).includes('Files');
}

function anyModalOpen() {
  return exp.open || lpick.open;
}

function bindCoverIntake() {
  let depth = 0;
  const clear = () => { depth = 0; document.body.classList.remove('dragging'); };

  document.addEventListener('dragenter', (e) => {
    if (!hasFiles(e)) return;
    e.preventDefault();
    depth += 1;
    if (!anyModalOpen()) document.body.classList.add('dragging');
  });
  document.addEventListener('dragover', (e) => {
    if (!hasFiles(e)) return;
    e.preventDefault();
    e.dataTransfer.dropEffect = anyModalOpen() ? 'none' : 'copy';
  });
  document.addEventListener('dragleave', (e) => {
    if (!hasFiles(e)) return;
    depth = Math.max(0, depth - 1);
    if (!depth) document.body.classList.remove('dragging');
  });
  document.addEventListener('drop', (e) => {
    if (!hasFiles(e)) return;
    e.preventDefault();
    clear();
    if (anyModalOpen()) return;
    const files = Array.from(e.dataTransfer.files || []);
    const media = files.find((f) => isAudioFile(f) || isLyricFile(f));
    if (media) { importMediaOrLyricsFile(media); return; }
    const img = files.find(isImageFile);
    if (img) loadCoverBlob(img);
    else toast('请拖入图片，或 .m4a、.mp3、.flac、.lrc、.ttml 文件。', true);
  });
  window.addEventListener('blur', clear);

  document.addEventListener('paste', (e) => {
    const data = e.clipboardData;
    if (!data || anyModalOpen()) return;
    let file = null;
    for (const f of Array.from(data.files || [])) {
      if (isImageFile(f)) { file = f; break; }
    }
    if (!file) {
      for (const item of Array.from(data.items || [])) {
        if (item.kind === 'file' && item.type.startsWith('image/')) { file = item.getAsFile(); break; }
      }
    }
    if (!file) return;
    const t = e.target;
    const inField = t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.isContentEditable);
    if (inField && data.getData('text/plain')) return;
    e.preventDefault();
    loadCoverBlob(file);
  });
}

/* ====================================================================
 * 导出
 * ==================================================================== */

const exp = { open: false, opener: null, token: 0, blob: null, url: '', file: null, name: '', dataUrl: '' };
// Keep the last generated export (without its object URL) so reopening the dialog or returning to
// the same settings is instant; the key covers every visual input, including the cover bitmap.
const exportCache = { key: '', blob: null, file: null, name: '', width: 0, height: 0, dataUrl: '' };

function exportKey() {
  return `${coverRev}|${JSON.stringify(state)}`;
}

function canvasToBlob(canvas) {
  return new Promise((resolve) => {
    try { canvas.toBlob((b) => resolve(b), 'image/png'); } catch { resolve(null); }
  });
}

function blobToDataUrl(blob) {
  return new Promise((resolve) => {
    try {
      const reader = new FileReader();
      reader.onload = () => resolve(typeof reader.result === 'string' ? reader.result : '');
      reader.onerror = () => resolve('');
      reader.readAsDataURL(blob);
    } catch {
      resolve('');
    }
  });
}

function revokeExport() {
  if (exp.url) URL.revokeObjectURL(exp.url);
  exp.url = '';
  exp.blob = null;
  exp.file = null;
  exp.dataUrl = '';
}

function setInert(on) {
  for (const el of els.background) {
    if (!el) continue;
    el.inert = on;
    if (on) el.setAttribute('aria-hidden', 'true'); else el.removeAttribute('aria-hidden');
  }
}

function inAppBrowserName(ua = navigator.userAgent || '') {
  if (/\bMicroMessenger\b/i.test(ua)) return '微信';
  if (/\bQQ\/\d|\bQzone\b/i.test(ua)) return 'QQ';
  if (/\bBiliApp\b|\bBilibili\b/i.test(ua)) return 'B站';
  if (/\bWeibo\b/i.test(ua)) return '微博';
  if (/\b(aweme|BytedanceWebview|baiduboxapp|DingTalk|Lark)\b/i.test(ua)) return '当前应用';
  return '';
}

function nudgeExportImg() {
  els.exportImg.classList.remove('img-nudge');
  void els.exportImg.offsetWidth;
  els.exportImg.classList.add('img-nudge');
  setTimeout(() => els.exportImg.classList.remove('img-nudge'), 900);
}

function safeCanShare(file) {
  try {
    return typeof navigator.canShare === 'function' && typeof navigator.share === 'function' && navigator.canShare({ files: [file] });
  } catch {
    return false;
  }
}

function canCopyImage() {
  return typeof window.ClipboardItem === 'function' && !!navigator.clipboard && typeof navigator.clipboard.write === 'function';
}

function layoutActions(probeFile) {
  if (nativeBridge) {
    els.saveBtn.className = 'btn btn-lg';
    els.shareBtn.className = 'btn-tonal btn-lg';
    els.shareBtn.textContent = '分享图片';
    els.saveBtn.hidden = false;
    els.shareBtn.hidden = false;
    els.copyBtn.hidden = true;
    els.exportGrid.dataset.n = '1';
    els.exportActions.insertBefore(els.saveBtn, els.exportGrid);
    els.exportGrid.insertBefore(els.shareBtn, els.exportGrid.firstChild);
    return;
  }
  const canShare = safeCanShare(probeFile);
  const canCopy = canCopyImage();
  const touchOnly = window.matchMedia('(pointer: coarse) and (hover: none)').matches;
  const sharePrimary = canShare && touchOnly;
  els.shareBtn.hidden = !canShare;
  els.copyBtn.hidden = !canCopy;
  els.exportGrid.dataset.n = String((canShare ? 1 : 0) + (canCopy ? 1 : 0));

  els.saveBtn.className = (sharePrimary ? 'btn-tonal' : 'btn') + ' btn-lg';
  els.shareBtn.className = (sharePrimary ? 'btn' : 'btn-tonal') + ' btn-lg';
  if (sharePrimary) {
    els.exportActions.insertBefore(els.shareBtn, els.exportGrid);
    els.exportGrid.insertBefore(els.saveBtn, els.exportGrid.firstChild);
  } else {
    els.exportActions.insertBefore(els.saveBtn, els.exportGrid);
    els.exportGrid.insertBefore(els.shareBtn, els.exportGrid.firstChild);
  }
}

function setExportBusy(busy) {
  els.exportStage.setAttribute('aria-busy', String(busy));
  for (const b of [els.saveBtn, els.shareBtn, els.copyBtn]) b.disabled = busy || !exp.blob;
  if (busy) els.exportInfo.textContent = '正在生成…';
}

function applyExportResult(blob, info, key) {
  revokeExport();
  exp.blob = blob;
  exp.name = info.name || safeFileName(state.title);
  exp.url = URL.createObjectURL(blob);
  try { exp.file = new File([blob], exp.name, { type: 'image/png' }); } catch { exp.file = null; }
  exp.dataUrl = info.dataUrl || '';
  els.exportImg.src = exp.url;
  els.exportInfo.textContent = `PNG · ${info.width} × ${info.height}`;
  exportCache.key = key;
  exportCache.blob = blob;
  exportCache.file = exp.file;
  exportCache.name = exp.name;
  exportCache.width = info.width;
  exportCache.height = info.height;
  exportCache.dataUrl = exp.dataUrl;
  setExportBusy(false);
}

async function generateExport() {
  const token = ++exp.token;
  const key = exportKey();
  setExportBusy(true);
  try {
    await loadFontsNeeded(160);
    if (token !== exp.token) return;
    if (state.extras.qr && state.extras.link.trim() && TEMPLATE_INFO[state.template].supports.qr !== false) {
      await ensureQrLib();
      if (token !== exp.token) return;
    }
    // Let the dialog paint its opening frame before the heavy render starts.
    await new Promise((resolve) => requestAnimationFrame(() => requestAnimationFrame(resolve)));
    if (token !== exp.token) return;
    const canvas = document.createElement('canvas');
    const res = renderCard(canvas, state, assets, { scale: EXPORT_SCALE, purpose: 'export' });
    const blob = await canvasToBlob(canvas);
    canvas.width = canvas.height = 1;
    if (token !== exp.token) return;
    if (!blob) throw new Error('toBlob returned null');

    // In the native page show a blob: URL immediately; the data URL Android needs is encoded
    // lazily on save/share and cached. In a plain browser keep the data URL for long-press save.
    let previewSrc = '';
    let dataUrl = '';
    if (!nativeBridge && blob.size <= MAX_DATA_URL_BYTES) {
      dataUrl = await blobToDataUrl(blob);
      previewSrc = dataUrl;
    }
    if (token !== exp.token) return;

    revokeExport();
    exp.blob = blob;
    exp.name = safeFileName(state.title);
    exp.url = URL.createObjectURL(blob);
    try { exp.file = new File([blob], exp.name, { type: 'image/png' }); } catch { exp.file = null; }
    exp.dataUrl = dataUrl;
    els.exportImg.src = previewSrc || exp.url;
    els.exportInfo.textContent = `PNG · ${res.pixelWidth} × ${res.pixelHeight}`;
    exportCache.key = key;
    exportCache.blob = blob;
    exportCache.file = exp.file;
    exportCache.name = exp.name;
    exportCache.width = res.pixelWidth;
    exportCache.height = res.pixelHeight;
    exportCache.dataUrl = dataUrl;
    setExportBusy(false);
  } catch (err) {
    console.error('[歌词卡片] 导出失败', err);
    if (token !== exp.token) return;
    revokeExport();
    els.exportImg.removeAttribute('src');
    els.exportInfo.textContent = '生成失败';
    setExportBusy(false);
    toast('图片生成失败，请关闭重试或换一张小一点的封面。', true);
  }
}

async function nativeExportDataUrl() {
  if (exp.dataUrl) return exp.dataUrl;
  if (!exp.blob) return '';
  const blob = exp.blob;
  const dataUrl = await blobToDataUrl(blob);
  if (dataUrl && exp.blob === blob) {
    exp.dataUrl = dataUrl;
    if (exportCache.blob === blob) exportCache.dataUrl = dataUrl;
  }
  return dataUrl;
}

function focusables(root = els.dialog) {
  return qsa('button, [href], input, select, textarea, [tabindex]', root)
    .filter((el) => !el.disabled && !el.hidden && el.tabIndex >= 0 && el.getClientRects().length > 0);
}

function onDialogKey(e) {
  const activeRoot = lpick.open ? els.lyricDialog : els.dialog;
  if (e.key === 'Escape') {
    e.preventDefault();
    e.stopPropagation();
    if (lpick.open) closeLyricPicker();
    else closeExport();
    return;
  }
  if (e.key !== 'Tab') return;
  const list = focusables(activeRoot);
  if (!list.length) { e.preventDefault(); activeRoot.focus(); return; }
  const first = list[0];
  const last = list[list.length - 1];
  const active = document.activeElement;
  const inside = activeRoot.contains(active);
  if (e.shiftKey && (active === first || !inside)) {
    e.preventDefault();
    last.focus();
  } else if (!e.shiftKey && (active === last || !inside)) {
    e.preventDefault();
    first.focus();
  }
}

function openExport(opener) {
  if (exp.open) return;
  exp.open = true;
  exp.opener = opener || document.activeElement;
  document.body.classList.remove('dragging');
  els.exportDlg.hidden = false;
  document.body.classList.add('modal-open');
  setInert(true);
  document.addEventListener('keydown', onDialogKey, true);
  setSwitch(els.swWatermark, state.watermark);
  setSwitch(els.swPhotoCover, state.showPhotoCover);
  let probe = null;
  try { probe = new File([''], 'a.png', { type: 'image/png' }); } catch { /* ignore */ }
  layoutActions(probe);
  els.exportImg.removeAttribute('src');
  const inApp = inAppBrowserName();
  if (els.exportHint) {
    els.exportHint.textContent = nativeBridge
      ? '保存到相册，或直接分享'
      : (inApp ? `${inApp}内可长按上方图片保存` : '长按图片也能直接保存');
  }
  els.exportInfo.textContent = '';
  els.exportClose.focus();
  const key = exportKey();
  if (exportCache.key === key && exportCache.blob) {
    applyExportResult(exportCache.blob, exportCache, key);
    return;
  }
  generateExport();
}

function closeExport() {
  if (!exp.open) return;
  exp.open = false;
  exp.token += 1;
  document.removeEventListener('keydown', onDialogKey, true);
  els.exportDlg.hidden = true;
  document.body.classList.remove('modal-open');
  setInert(false);
  els.exportImg.removeAttribute('src');
  revokeExport();
  const opener = exp.opener;
  exp.opener = null;
  if (opener && opener.isConnected && opener.getClientRects().length > 0) opener.focus();
}

async function saveExport() {
  if (!exp.blob || !exp.url) return;
  if (nativeBridge) {
    try {
      const dataUrl = await nativeExportDataUrl();
      if (!dataUrl) { toast('保存失败，请重试', true); return; }
      const result = nativeBridge.saveImage(dataUrl, exp.name);
      if (result === 'ok') {
        toast('已保存到相册');
      } else if (result === 'permission') {
        toast('没有相册写入权限，请用“分享图片”发送或保存', true);
      } else {
        toast('保存失败，请重试', true);
      }
    } catch (err) {
      console.warn('[歌词卡片] 保存失败', err);
      toast('保存失败，请重试', true);
    }
    return;
  }
  const inApp = inAppBrowserName();
  if (inApp) {
    // QQ/WeChat/Bilibili in-app WebViews intercept <a href="blob:..." download> and either
    // silently drop it or hand the unreachable blob: URL to an external viewer (black screen).
    if (exp.file && safeCanShare(exp.file)) {
      try {
        await navigator.share({ files: [exp.file], title: state.title || 'Lyrics 4U' });
        return;
      } catch (err) {
        if (err && err.name === 'AbortError') return;
      }
    }
    nudgeExportImg();
    toast(`${inApp}内置浏览器不支持直接下载，请长按上方图片保存，或点右上角用系统浏览器打开。`, true);
    return;
  }
  const a = document.createElement('a');
  a.href = exp.url;
  a.download = exp.name;
  a.rel = 'noopener';
  a.hidden = true;
  document.body.appendChild(a);
  a.click();
  a.remove();
  toast('已保存');
}

async function shareExport() {
  if (!exp.blob) { toast('这台设备不能直接分享，请用“保存图片”。', true); return; }
  if (nativeBridge) {
    try {
      const dataUrl = await nativeExportDataUrl();
      if (!dataUrl) { toast('分享未成功，可先“保存图片”再从相册发送。', true); return; }
      const result = nativeBridge.shareImage(dataUrl, exp.name);
      if (result !== 'ok') toast('无法调起分享，请先保存图片', true);
    } catch (err) {
      console.warn('[歌词卡片] 分享失败', err);
      toast('分享未成功，可先“保存图片”再从相册发送。', true);
    }
    return;
  }
  if (!exp.file) { toast('这台设备不能直接分享，请用“保存图片”。', true); return; }
  try {
    await navigator.share({ files: [exp.file], title: state.title || 'Lyrics 4U' });
  } catch (err) {
    if (err && err.name === 'AbortError') return;
    console.warn('[歌词卡片] 分享失败', err);
    toast('分享未成功，可先“保存图片”再从相册发送。', true);
  }
}

async function copyExport() {
  if (!exp.blob) return;
  try {
    await navigator.clipboard.write([new ClipboardItem({ 'image/png': exp.blob })]);
    toast('已复制图片');
  } catch (err) {
    console.warn('[歌词卡片] 复制失败', err);
    toast('复制未成功，请改用“保存图片”。', true);
  }
}

function bindExport() {
  els.exportBtn.addEventListener('click', () => openExport(els.exportBtn));
  els.exportClose.addEventListener('click', closeExport);
  els.exportDlg.addEventListener('click', (e) => {
    if (e.target === els.exportDlg) closeExport();
  });
  els.swWatermark.addEventListener('click', () => {
    state.watermark = !state.watermark;
    setSwitch(els.swWatermark, state.watermark);
    syncSignatureUI();
    touch({ thumbs: false });
    generateExport();
  });
  els.saveBtn.addEventListener('click', saveExport);
  els.shareBtn.addEventListener('click', shareExport);
  els.copyBtn.addEventListener('click', copyExport);
}

/* ====================================================================
 * 重新开始
 * ==================================================================== */

let resetArmed = false;
let resetTimer = 0;

function disarmReset() {
  clearTimeout(resetTimer);
  resetArmed = false;
  els.resetBtn.textContent = '清除所有';
  els.resetBtn.classList.remove('confirm');
}

function onResetClick() {
  if (!resetArmed) {
    resetArmed = true;
    els.resetBtn.textContent = '再点一次';
    els.resetBtn.classList.add('confirm');
    resetTimer = setTimeout(disarmReset, 3000);
    return;
  }
  disarmReset();
  resetAll();
}

async function resetAll() {
  coverToken += 1;
  clearTimeout(saveTimer);
  const keepSignature = signatureName();
  replaceState(defaultState());
  state.signature = keepSignature;
  Object.assign(meta, defaultMeta());
  mobileUI.drawerOpen = true;
  mobileUI.drawerHeight = null;
  removeUserFont();
  assets.cover = defaults.cover;
  setAnalysis(defaults.analysis);
  coverSource = defaults.source;
  coverRev += 1;
  state.seed = assets.seeds[assets.analysis.defaultIndex] || assets.seeds[0];
  pickerKey = null;
  themeSeed = '';

  syncAll();
  setEyedropperOpen(false);
  drawCoverThumb(coverSource);
  buildSwatches();
  applyTheme();
  touch({ fonts: true });
  toast('已清空全部内容');

  await store.clearAll();
  scheduleSave();
}

/* ====================================================================
 * 离线缓存
 * ==================================================================== */

function registerServiceWorker() {
  if (!('serviceWorker' in navigator)) return;
  const host = location.hostname;
  const local = host === 'localhost' || host === '127.0.0.1' || host === '[::1]' || host === '::1';
  if (location.protocol !== 'https:' && !local) return;

  const params = new URLSearchParams(location.search);
  if (params.has('nosw')) {
    navigator.serviceWorker.getRegistrations()
      .then((list) => Promise.all(list.map((r) => r.unregister())))
      .then(() => (window.caches ? caches.keys() : []))
      .then((keys) => Promise.all(keys.filter((k) => k.startsWith('lyric-card')).map((k) => caches.delete(k))))
      .catch(() => {});
    return;
  }
  if (params.has('test')) return;

  const go = () => {
    const swUrl = new URL('../sw.js', import.meta.url);
    const scope = new URL('../', import.meta.url).href;
    navigator.serviceWorker.register(swUrl.href, { scope }).catch((err) => {
      console.warn('[歌词卡片] 离线缓存没有启用', err);
    });
  };
  if (document.readyState === 'complete') go();
  else window.addEventListener('load', go, { once: true });
}

/* ====================================================================
 * 启动
 * ==================================================================== */

async function restoreFiles(seedWasSaved) {
  const [coverBlob, fontRec] = await Promise.all([
    nativeBridge ? Promise.resolve(null) : store.loadCover(),
    store.loadFont(),
  ]);
  if (fontRec && (await registerFont(fontRec.buffer))) {
    assets.customFont = true;
    meta.customFontName = fontRec.name || '导入的字体';
  } else if (fontRec) {
    store.clearFont();
  }
  if (!assets.customFont && state.font === 'custom') state.font = 'sans';
  if (coverBlob) {
    await loadCoverBlob(coverBlob, { user: false, persist: false, keepSeed: seedWasSaved });
  }
}

function bindGlobal() {
  els.resetBtn.addEventListener('click', onResetClick);
  const backBtn = $('backBtn');
  if (backBtn) {
    if (nativeBridge) {
      backBtn.addEventListener('click', () => {
        try { nativeBridge.close(); } catch (err) { console.warn('[歌词卡片] 返回失败', err); }
      });
    } else {
      backBtn.hidden = true;
    }
  }

  if (typeof ResizeObserver === 'function') new ResizeObserver(onResize).observe(els.stage);
  window.addEventListener('resize', onResize);
  desktopMQ.addEventListener('change', () => { syncNavigation(); requestRender(); });
  if (darkMQ && darkMQ.addEventListener) darkMQ.addEventListener('change', updateThemeColorMeta);

  if (document.fonts && document.fonts.addEventListener) {
    document.fonts.addEventListener('loadingdone', () => { requestRender(); scheduleThumbs(); });
  }

  window.addEventListener('pagehide', flushSave);
  document.addEventListener('visibilitychange', () => { if (document.hidden) flushSave(); });
}

async function boot() {
  cacheEls();
  makeCustomSwatch();
  if (!nativeBridge) document.querySelector('.appbar h1').title = `版本 ${APP_VERSION}`;

  bindEditor();
  bindCoverIntake();
  bindExport();
  bindLyricPicker();
  bindGlobal();

  injectFontCss();
  if (!nativeBridge) registerServiceWorker();

  const saved = applySaved(store.loadSettings());
  if (state.extras.qr) loadQrAndRender();

  const source = makeDefaultCover();
  defaults.source = source;
  defaults.cover = prepareCover(source);
  defaults.analysis = analyzeCover(source);

  assets.cover = defaults.cover;
  setAnalysis(defaults.analysis);
  coverSource = source;
  coverRev += 1;
  if (!saved.seed) state.seed = assets.seeds[assets.analysis.defaultIndex] || assets.seeds[0];

  const restoring = restoreFiles(saved.seed).catch((err) => {
    console.warn('[歌词卡片] 恢复上次的封面或字体失败', err);
  });
  await Promise.race([restoring, delay(400)]);

  syncAll();
  setEyedropperOpen(false);
  drawCoverThumb(coverSource);
  buildSwatches();
  applyTheme();
  renderPreview();
  scheduleThumbs();
  scheduleFonts();

  await restoring;
  syncAll();
  buildSwatches();
  applyTheme();
  requestRender();
  scheduleThumbs();
  scheduleFonts();
  await initNativeHost();
  console.info(`[歌词卡片] v${APP_VERSION}`);
}

/* ====================================================================
 * Nova 原生宿主
 * ==================================================================== */

let nativeLyricsSnapshot = '';
let nativeCoverSource = null;

function readNativePayload() {
  if (!nativeBridge || typeof nativeBridge.getPayload !== 'function') return null;
  try {
    const raw = nativeBridge.getPayload();
    return raw ? JSON.parse(raw) : null;
  } catch (err) {
    console.warn('[歌词卡片] 读取歌曲信息失败', err);
    return null;
  }
}

function applyNativeSong(payload) {
  if (!payload || typeof payload !== 'object') return;
  state.title = String(payload.title || '').slice(0, 200);
  state.artist = String(payload.artist || '').slice(0, 200);
  state.lyrics = String(payload.lyrics || '').slice(0, 40000);
  nativeLyricsSnapshot = state.lyrics;
  state.parseMode = 'single';
  state.focus = [];
  state.lyricRange = null;
  state.signature = normalizeSignature(payload.nickname) || 'Nova';
  state.extras.cur = '';
  state.extras.dur = '';
  const durationMs = Number(payload.durationMs);
  const positionMs = Number(payload.positionMs);
  if (Number.isFinite(durationMs) && durationMs > 0) {
    state.extras.dur = formatClock(durationMs / 1000);
  }
  if (Number.isFinite(positionMs) && positionMs >= 0) {
    state.extras.cur = formatClock(positionMs / 1000);
  }
}

async function applyNativeCover(payload, opts = {}) {
  if (!payload || !payload.coverUrl) return false;
  if (opts.keepUserCover && nativeCoverSource && coverSource !== nativeCoverSource) return false;
  try {
    const res = await fetch(payload.coverUrl, { cache: 'no-store' });
    if (!res.ok) return false;
    const blob = await res.blob();
    if (blob && blob.size > 0) {
      const ok = await loadCoverBlob(blob, { user: false, persist: false });
      if (ok) nativeCoverSource = coverSource;
      return ok;
    }
  } catch (err) {
    console.warn('[歌词卡片] 当前歌曲封面加载失败', err);
  }
  return false;
}

window.NovaLyricCard = {
  applyNativeLyrics(raw) {
    const text = String(raw ?? '').slice(0, 40000);
    // 原生补发歌词只覆盖尚未被用户修改过的歌词框。
    if (state.lyrics && state.lyrics !== nativeLyricsSnapshot) return;
    if (text === state.lyrics && text === nativeLyricsSnapshot) return;
    state.lyrics = text;
    nativeLyricsSnapshot = text;
    state.focus = [];
    state.lyricRange = null;
    syncAll();
    touch({ fonts: true });
  },
  applyNativeSignature(raw) {
    const next = normalizeSignature(raw) || 'Nova';
    if (next === signatureName()) return;
    state.signature = next;
    syncSignatureUI();
    touch({ thumbs: false });
  },
  async refreshNativeCover() {
    const payload = readNativePayload();
    if (!payload) return false;
    const ok = await applyNativeCover(payload, { keepUserCover: true });
    if (!ok) return false;
    syncAll();
    scheduleThumbs();
    scheduleFonts();
    return true;
  },
};

async function initNativeHost() {
  if (!nativeBridge) return;
  const payload = readNativePayload();
  // 原生页只展示当前歌曲：清掉浏览器上次留下的歌名、歌词与焦点句。
  state.title = '';
  state.artist = '';
  state.lyrics = '';
  state.focus = [];
  state.parseMode = 'single';
  state.lyricRange = null;
  state.signature = 'Nova';
  nativeLyricsSnapshot = '';
  if (payload) applyNativeSong(payload);
  if (!desktopMQ.matches) {
    mobileUI.drawerOpen = false;
    mobileUI.drawerHeight = null;
  }
  syncAll();
  if (payload) await applyNativeCover(payload);
  syncAll();
  buildSwatches();
  applyTheme();
  requestRender();
  scheduleThumbs();
  scheduleFonts();
  if (window.__novaPendingLyrics != null) {
    const pending = window.__novaPendingLyrics;
    window.__novaPendingLyrics = null;
    window.NovaLyricCard.applyNativeLyrics(pending);
  }
}

let readyResolve;
const ready = new Promise((resolve) => { readyResolve = resolve; });

boot().then(readyResolve, (err) => {
  console.error('[歌词卡片] 启动失败', err);
  try { toast('页面未正常启动，请刷新重试。', true); } catch { /* ignore */ }
  readyResolve();
});

if (new URLSearchParams(location.search).has('test')) {
  window.__lc = {
    state,
    assets,
    meta,
    mobileUI,
    exp,
    exportCache,
    ready,
    selectMobileTab,
    setMobileDrawer,
    openExport,
    closeExport,
    applyNativeSignature: (name) => window.NovaLyricCard.applyNativeSignature(name),
    exportKey,
    nativeExportDataUrl,
    get lastRes() { return lastRes; },
    get stageScrollable() { return stageScrollable; },
    get previewZoom() { return previewZoom; },
    get pickerMode() { return pickerMode; },
    get rangePending() { return rangePending; },
    get thumbDirty() { return thumbDirty; },
    importFile: (file) => importMediaOrLyricsFile(file),
    loadCoverBlob: (blob) => loadCoverBlob(blob, { user: true, persist: false }),
    rerender: () => renderPreview(),
  };
}
