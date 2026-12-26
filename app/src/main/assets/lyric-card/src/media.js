// 本地音乐与歌词文件解析：M4A(MP4) / MP3(ID3v2) / FLAC 元数据提取，以及 LRC / TTML 歌词解析。
// 纯前端按需切片读取（不把整首音频读入内存），无第三方依赖，兼容浏览器与 Node 测试环境。

import { parseLyrics, stripLrc } from './lyrics.js';

const MAX_BOX_READ = 24 * 1024 * 1024; // 元数据块最大读取上限（24 MB），防止损坏文件撑爆内存
const utf8 = new TextDecoder('utf-8');
const utf16le = new TextDecoder('utf-16le');
const utf16be = new TextDecoder('utf-16be');
const latin1 = new TextDecoder('iso-8859-1');

/* ====================================================================
 * 文件类型判断与时间格式化
 * ==================================================================== */

export function isAudioFile(file) {
  if (!file) return false;
  const name = String(file.name || '');
  if (/\.(m4a|mp4|mp3|flac|aac)$/i.test(name)) return true;
  const t = String(file.type || '').toLowerCase();
  return t === 'audio/mp4' || t === 'audio/x-m4a' || t === 'audio/mpeg' || t === 'audio/mp3'
    || t === 'audio/flac' || t === 'audio/x-flac' || t === 'audio/aac';
}

export function isLyricFile(file) {
  if (!file) return false;
  return /\.(lrc|ttml)$/i.test(String(file.name || ''));
}

export function formatClock(sec) {
  if (!Number.isFinite(sec) || sec < 0) return '';
  const total = Math.floor(sec);
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const s = total % 60;
  const p = (n) => String(n).padStart(2, '0');
  return h > 0 ? `${h}:${p(m)}:${p(s)}` : `${p(m)}:${p(s)}`;
}

/** 解析 TTML / 通用时间表达式：支持 "01:42.500"、"00:01:42.5"、"102.5s"、"102500ms"。 */
export function parseTimeExpr(raw) {
  const s = String(raw ?? '').trim();
  if (!s) return null;
  let m = s.match(/^(\d+(?:\.\d+)?)ms$/i);
  if (m) return Number(m[1]) / 1000;
  m = s.match(/^(\d+(?:\.\d+)?)s$/i);
  if (m) return Number(m[1]);
  m = s.match(/^(\d+):(\d{1,2}):(\d{1,2}(?:\.\d+)?)$/);
  if (m) return Number(m[1]) * 3600 + Number(m[2]) * 60 + Number(m[3]);
  m = s.match(/^(\d+):(\d{1,2}(?:\.\d+)?)$/);
  if (m) return Number(m[1]) * 60 + Number(m[2]);
  if (/^\d+(?:\.\d+)?$/.test(s)) return Number(s);
  return null;
}

/** 解析 LRC 方括号内的时间：支持 mm:ss.xx、mm:ss:xx、hh:mm:ss.xx、mm:ss。 */
function parseLrcStamp(body) {
  const s = body.trim();
  let m = s.match(/^(\d{1,3})\s*:\s*(\d{1,2})\s*:\s*(\d{1,2})\.(\d{1,3})$/);
  if (m) {
    const frac = Number(m[4]) / (10 ** m[4].length);
    return Number(m[1]) * 3600 + Number(m[2]) * 60 + Number(m[3]) + frac;
  }
  m = s.match(/^(\d{1,3})\s*:\s*(\d{1,2})(?:\s*([.:])\s*(\d{1,3}))?$/);
  if (!m) return null;
  const min = Number(m[1]);
  const sec = Number(m[2]);
  if (!m[4]) return min * 60 + sec;
  // [00:01:42] 若前两段很小且用冒号分隔，仍按 LRC 习惯（mm:ss:cs 百分秒）处理
  const frac = Number(m[4]) / (10 ** m[4].length);
  return min * 60 + sec + frac;
}

/* ====================================================================
 * TTML / LRC / 纯文本 统一结构化歌词解析
 * ==================================================================== */

function decodeXmlEntities(str) {
  return String(str).replace(/&(#x[0-9a-fA-F]+|#\d+|amp|lt|gt|quot|apos);/g, (full, code) => {
    if (code === 'amp') return '&';
    if (code === 'lt') return '<';
    if (code === 'gt') return '>';
    if (code === 'quot') return '"';
    if (code === 'apos') return "'";
    if (code[0] === '#') {
      const n = code[1].toLowerCase() === 'x' ? parseInt(code.slice(2), 16) : parseInt(code.slice(1), 10);
      if (Number.isFinite(n) && n > 0 && n <= 0x10FFFF) {
        try { return String.fromCodePoint(n); } catch { return full; }
      }
    }
    return full;
  });
}

function readAttr(attrStr, names) {
  for (const name of names) {
    const escaped = name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    const m = attrStr.match(new RegExp(`(?:^|\\s)${escaped}\\s*=\\s*(?:"([^"]*)"|'([^']*)')`, 'i'));
    if (m) return decodeXmlEntities(m[1] ?? m[2] ?? '').trim();
  }
  return '';
}

function appendSmartToken(prev, chunk, hadSpaceBetween) {
  if (!chunk) return prev;
  if (!prev) return chunk;
  if (hadSpaceBetween) {
    if (!/\s$/.test(prev) && !/^\s/.test(chunk)) return `${prev} ${chunk}`;
  }
  return prev + chunk;
}

/** 解析单个 TTML <p> 内部的逐字/角色 span，分离原文与内嵌 x-translation 译文。 */
function parseTtmlParagraphInner(innerXml) {
  const roleStack = ['main'];
  let orig = '';
  let trans = '';
  let pendingSpace = false;
  const tokenRe = /<(\/?)([A-Za-z_][\w:.-]*)([^>]*?)(\/?)>|([^<]+)/g;
  let m;

  while ((m = tokenRe.exec(innerXml)) !== null) {
    if (m[5] !== undefined) {
      const rawText = decodeXmlEntities(m[5]);
      // 纯缩进换行不当作词间空格；但同一行里的纯空格（如英文 span 之间）保留词距
      if (!rawText.trim()) {
        if (rawText.includes(' ') && !rawText.includes('\n') && !rawText.includes('\r')) {
          pendingSpace = true;
        }
        continue;
      }
      const cleaned = rawText.replace(/\s+/g, ' ');
      const topRole = roleStack[roleStack.length - 1];
      if (topRole === 'roman') {
        pendingSpace = false;
        continue;
      }
      if (topRole === 'trans') {
        trans = appendSmartToken(trans, cleaned.trim(), pendingSpace || /^\s/.test(rawText));
      } else {
        orig = appendSmartToken(orig, cleaned.trim(), pendingSpace || /^\s/.test(rawText));
      }
      pendingSpace = /\s$/.test(rawText) && !rawText.includes('\n');
      continue;
    }

    const closing = m[1] === '/';
    const local = m[2].split(':').pop().toLowerCase();
    const attrs = m[3] || '';
    const selfClose = m[4] === '/' || local === 'br';

    if (local === 'br') {
      const topRole = roleStack[roleStack.length - 1];
      if (topRole === 'trans' && trans && !trans.endsWith(' ')) trans += ' ';
      else if (topRole !== 'roman' && orig && !orig.endsWith(' ')) orig += ' ';
      pendingSpace = false;
      continue;
    }

    if (local === 'span') {
      if (closing) {
        if (roleStack.length > 1) roleStack.pop();
      } else if (!selfClose) {
        const parent = roleStack[roleStack.length - 1];
        const roleAttr = readAttr(attrs, ['ttm:role', 'role']).toLowerCase();
        let next = parent;
        if (roleAttr === 'x-translation' || roleAttr.endsWith('translation')) next = 'trans';
        else if (roleAttr === 'x-roman' || roleAttr.endsWith('roman')) next = 'roman';
        roleStack.push(next);
      }
    }
  }

  return { o: orig.trim(), t: trans.trim() };
}

function parseTtmlLyrics(xml) {
  let durationSec = null;
  const ttMatch = xml.match(/<tt\b([^>]*)>/i);
  const bodyMatch = xml.match(/<body\b([^>]*)>/i);
  for (const tag of [bodyMatch, ttMatch]) {
    if (tag) {
      const d = parseTimeExpr(readAttr(tag[1], ['dur']));
      if (d !== null && d > 0) { durationSec = d; break; }
    }
  }

  let title = '';
  const titleMatch = xml.match(/<(?:[\w-]+:)?title\b[^>]*>([\s\S]*?)<\/(?:[\w-]+:)?title>/i);
  if (titleMatch) title = decodeXmlEntities(titleMatch[1].replace(/<[^>]+>/g, '')).trim();

  // Apple Music 官方 iTunesMetadata <translations><translation><text for="L1">...</text>
  const keyTrans = new Map();
  const transBlocks = [...xml.matchAll(/<translation\b([^>]*)>([\s\S]*?)<\/translation>/gi)];
  // 优先选中文翻译块，其余语言兜底
  transBlocks.sort((a, b) => {
    const la = readAttr(a[1], ['xml:lang', 'lang']).toLowerCase();
    const lb = readAttr(b[1], ['xml:lang', 'lang']).toLowerCase();
    const za = la.startsWith('zh') ? 0 : 1;
    const zb = lb.startsWith('zh') ? 0 : 1;
    return za - zb;
  });
  for (const block of transBlocks) {
    for (const tm of block[2].matchAll(/<text\b([^>]*)>([\s\S]*?)<\/text>/gi)) {
      const k = readAttr(tm[1], ['for']);
      if (k && !keyTrans.has(k)) {
        const val = decodeXmlEntities(tm[2].replace(/<[^>]+>/g, '')).replace(/\s+/g, ' ').trim();
        if (val) keyTrans.set(k, val);
      }
    }
  }

  const lines = [];
  let maxEnd = 0;
  for (const pm of xml.matchAll(/<p\b([^>]*)>([\s\S]*?)<\/p>/gi)) {
    const attrs = pm[1];
    const begin = parseTimeExpr(readAttr(attrs, ['begin']));
    const end = parseTimeExpr(readAttr(attrs, ['end']));
    if (end !== null && end > maxEnd) maxEnd = end;
    else if (begin !== null && begin > maxEnd) maxEnd = begin;

    const key = readAttr(attrs, ['itunes:key', 'xml:id', 'id']);
    const parsed = parseTtmlParagraphInner(pm[2]);
    const o = parsed.o;
    if (!o) continue;
    const t = parsed.t || (key && keyTrans.get(key)) || '';
    lines.push({ o, t, timeSec: begin });
  }

  if (durationSec === null && maxEnd > 0) durationSec = maxEnd;
  return { format: 'ttml', title, artist: '', durationSec, lines };
}

function parseLrcTimedLyrics(raw) {
  let title = '';
  let artist = '';
  let durationSec = null;
  let offsetSec = 0;

  const entries = [];
  let order = 0;
  const srcLines = String(raw).replace(/^\uFEFF/, '').split(/\r\n|\r|\n/);

  for (const line of srcLines) {
    for (const mm of line.matchAll(/\[\s*([A-Za-z]{1,12})\s*:([^\]]*)\]/g)) {
      const k = mm[1].toLowerCase();
      const v = mm[2].trim();
      if (k === 'ti' && !title) title = v;
      else if (k === 'ar' && !artist) artist = v;
      else if (k === 'length' && durationSec === null) {
        const d = parseTimeExpr(v);
        if (d !== null && d > 0) durationSec = d;
      } else if (k === 'offset') {
        const off = Number(v);
        if (Number.isFinite(off)) offsetSec = off / 1000;
      }
    }

    const stamps = [...line.matchAll(/\[\s*(\d{1,3}\s*:\s*\d{1,2}(?:\s*[.:]\s*\d{1,3})?)\s*\]/g)];
    if (!stamps.length) continue;
    const text = stripLrc(line).replace(/\s+/g, ' ').trim();
    // 跳过空行与国内播放器常见的 "//" 空译文占位符
    if (!text || text === '//') continue;

    for (const st of stamps) {
      const sec = parseLrcStamp(st[1]);
      if (sec === null) continue;
      entries.push({ timeSec: Math.max(0, sec - offsetSec), order: order++, text });
    }
  }

  entries.sort((a, b) => (Math.abs(a.timeSec - b.timeSec) <= 0.04 ? a.order - b.order : a.timeSec - b.timeSec));

  // 相同时间戳（误差 <= 40ms）的相邻两行自动配成「原文 + 译文」双语对
  const lines = [];
  for (let i = 0; i < entries.length; i += 1) {
    const cur = entries[i];
    const next = entries[i + 1];
    if (next && Math.abs(next.timeSec - cur.timeSec) <= 0.04) {
      lines.push({ o: cur.text, t: next.text, timeSec: cur.timeSec });
      i += 1;
    } else {
      lines.push({ o: cur.text, t: '', timeSec: cur.timeSec });
    }
  }

  if (durationSec === null && entries.length) {
    const last = entries[entries.length - 1].timeSec;
    if (last > 0) durationSec = last;
  }

  return { format: 'lrc', title, artist, durationSec, lines };
}

/**
 * 解析任意歌词字符串（TTML / LRC / 纯文本）。
 * 返回 { format, title, artist, durationSec, lines: [{ o, t, timeSec }] }。
 */
export function parseTimedLyrics(raw, fallbackMode = 'bilingual') {
  const s = String(raw ?? '').replace(/^\uFEFF/, '').trim();
  if (!s) return { format: 'plain', title: '', artist: '', durationSec: null, lines: [] };

  if ((s.startsWith('<?xml') || s.startsWith('<tt')) && /<tt[\s>]/i.test(s) && /<p[\s>]/i.test(s)) {
    return parseTtmlLyrics(s);
  }
  if (/\[\s*\d{1,3}\s*:\s*\d{1,2}(?:\s*[.:]\s*\d{1,3})?\s*\]/.test(s)) {
    return parseLrcTimedLyrics(s);
  }

  const groups = parseLyrics(s, fallbackMode);
  return {
    format: 'plain',
    title: '',
    artist: '',
    durationSec: null,
    lines: groups.map((g) => ({ o: g.o, t: g.t, timeSec: null })),
  };
}

/** 把选中的结构化歌词行还原成卡片使用的歌词文本与最佳排列模式。 */
export function serializePickedLines(picked) {
  if (!Array.isArray(picked) || !picked.length) return { text: '', parseMode: null };
  const anyTrans = picked.some((item) => item.t && item.t.trim());
  const anyMultiline = picked.some((item) => item.o.includes('\n') || (item.t && item.t.includes('\n')));
  if (!anyTrans) {
    return {
      text: picked.map((item) => item.o).join('\n'),
      parseMode: 'single',
    };
  }
  if (anyMultiline) {
    return {
      text: picked.map((item) => (item.t ? `${item.o}\n${item.t}` : item.o)).join('\n\n'),
      parseMode: 'blocks',
    };
  }
  // 交替双语：若某一句缺译文，改用空行分段避免后续行错位
  const allHaveTrans = picked.every((item) => item.t && item.t.trim());
  if (allHaveTrans) {
    return {
      text: picked.map((item) => `${item.o}\n${item.t}`).join('\n'),
      parseMode: 'bilingual',
    };
  }
  return {
    text: picked.map((item) => (item.t ? `${item.o}\n${item.t}` : item.o)).join('\n\n'),
    parseMode: 'blocks',
  };
}

/* ====================================================================
 * 二进制切片读取与封面图片识别
 * ==================================================================== */

function makeReader(input) {
  if (input instanceof Uint8Array) {
    return {
      size: input.byteLength,
      async read(offset, length) {
        const start = Math.max(0, Math.min(offset, input.byteLength));
        const end = Math.max(start, Math.min(start + length, input.byteLength));
        return input.subarray(start, end);
      },
    };
  }
  if (input instanceof ArrayBuffer) return makeReader(new Uint8Array(input));
  const size = Number(input.size) || 0;
  return {
    size,
    async read(offset, length) {
      const start = Math.max(0, Math.min(offset, size));
      const end = Math.max(start, Math.min(start + length, size));
      const ab = await input.slice(start, end).arrayBuffer();
      return new Uint8Array(ab);
    },
  };
}

function sniffImageMime(bytes) {
  if (!bytes || bytes.length < 4) return '';
  if (bytes[0] === 0xFF && bytes[1] === 0xD8 && bytes[2] === 0xFF) return 'image/jpeg';
  if (bytes[0] === 0x89 && bytes[1] === 0x50 && bytes[2] === 0x4E && bytes[3] === 0x47) return 'image/png';
  if (bytes.length >= 12 && bytes[0] === 0x52 && bytes[1] === 0x49 && bytes[2] === 0x46 && bytes[3] === 0x46
    && bytes[8] === 0x57 && bytes[9] === 0x45 && bytes[10] === 0x42 && bytes[11] === 0x50) {
    return 'image/webp';
  }
  if (bytes[0] === 0x47 && bytes[1] === 0x49 && bytes[2] === 0x46) return 'image/gif';
  return '';
}

function makeCoverBlob(bytes, declaredMime = '') {
  if (!bytes || bytes.length < 8) return null;
  const mime = sniffImageMime(bytes) || (declaredMime.startsWith('image/') ? declaredMime : 'image/jpeg');
  return new Blob([bytes.slice()], { type: mime });
}

function u32be(b, o) {
  return ((b[o] << 24) | (b[o + 1] << 16) | (b[o + 2] << 8) | b[o + 3]) >>> 0;
}

function u32le(b, o) {
  return ((b[o]) | (b[o + 1] << 8) | (b[o + 2] << 16) | (b[o + 3] << 24)) >>> 0;
}

function fourcc(b, o) {
  return String.fromCharCode(b[o], b[o + 1], b[o + 2], b[o + 3]);
}

/* ====================================================================
 * 1. M4A / MP4 (ISO BMFF) 解析
 * ==================================================================== */

function iterMp4Boxes(buf, start, end) {
  const out = [];
  let pos = start;
  while (pos + 8 <= end) {
    let size = u32be(buf, pos);
    const type = fourcc(buf, pos + 4);
    let head = 8;
    if (size === 1) {
      if (pos + 16 > end) break;
      const hi = u32be(buf, pos + 8);
      const lo = u32be(buf, pos + 12);
      size = hi * 4294967296 + lo;
      head = 16;
    } else if (size === 0) {
      size = end - pos;
    }
    if (size < head || pos + size > end) break;
    out.push({ type, start: pos, dataStart: pos + head, end: pos + size });
    pos += size;
  }
  return out;
}

function readIlstDataAtoms(buf, box) {
  const out = [];
  for (const child of iterMp4Boxes(buf, box.dataStart, box.end)) {
    if (child.type === 'data' && child.end - child.dataStart >= 8) {
      const typeInd = u32be(buf, child.dataStart) & 0xFFFFFF;
      const payload = buf.subarray(child.dataStart + 8, child.end);
      out.push({ typeInd, payload });
    }
  }
  return out;
}

function decodeMp4Text(atom) {
  if (!atom || !atom.payload.length) return '';
  if (atom.typeInd === 2) return utf16be.decode(atom.payload).replace(/\0+$/g, '').trim();
  return utf8.decode(atom.payload).replace(/\0+$/g, '').trim();
}

function parseMoovBuffer(moov) {
  const res = { title: '', artist: '', albumArtist: '', lyrics: '', freeLyrics: '', durationSec: null, coverBlob: null };

  function walk(start, end) {
    for (const box of iterMp4Boxes(moov, start, end)) {
      if (box.type === 'mvhd' && res.durationSec === null) {
        const ver = moov[box.dataStart];
        if (ver === 0 && box.end - box.dataStart >= 20) {
          const scale = u32be(moov, box.dataStart + 12);
          const dur = u32be(moov, box.dataStart + 16);
          if (scale > 0 && dur > 0) res.durationSec = dur / scale;
        } else if (ver === 1 && box.end - box.dataStart >= 32) {
          const scale = u32be(moov, box.dataStart + 20);
          const dur = u32be(moov, box.dataStart + 24) * 4294967296 + u32be(moov, box.dataStart + 28);
          if (scale > 0 && dur > 0) res.durationSec = dur / scale;
        }
      } else if (box.type === 'udta') {
        walk(box.dataStart, box.end);
      } else if (box.type === 'meta') {
        // 标准 meta box 前 4 字节是 version+flags（通常为 0），无头变体直接跟子 box
        const maybeZero = box.end - box.dataStart >= 12 && u32be(moov, box.dataStart) === 0;
        walk(box.dataStart + (maybeZero ? 4 : 0), box.end);
      } else if (box.type === 'ilst') {
        for (const item of iterMp4Boxes(moov, box.dataStart, box.end)) {
          const dataAtoms = readIlstDataAtoms(moov, item);
          if (item.type === '\xA9nam' && dataAtoms[0] && !res.title) {
            res.title = decodeMp4Text(dataAtoms[0]);
          } else if (item.type === '\xA9ART' && dataAtoms[0] && !res.artist) {
            res.artist = decodeMp4Text(dataAtoms[0]);
          } else if (item.type === 'aART' && dataAtoms[0] && !res.albumArtist) {
            res.albumArtist = decodeMp4Text(dataAtoms[0]);
          } else if (item.type === '\xA9lyr' && dataAtoms[0] && !res.lyrics) {
            res.lyrics = decodeMp4Text(dataAtoms[0]);
          } else if (item.type === 'covr' && dataAtoms[0] && !res.coverBlob) {
            const ind = dataAtoms[0].typeInd;
            const hint = ind === 14 ? 'image/png' : 'image/jpeg';
            res.coverBlob = makeCoverBlob(dataAtoms[0].payload, hint);
          } else if (item.type === '----' && dataAtoms[0] && !res.freeLyrics) {
            let keyName = '';
            for (const sub of iterMp4Boxes(moov, item.dataStart, item.end)) {
              if (sub.type === 'name' && sub.end - sub.dataStart > 4) {
                keyName = utf8.decode(moov.subarray(sub.dataStart + 4, sub.end)).replace(/\0+/g, '').trim().toLowerCase();
              }
            }
            if (keyName === 'lyrics' || keyName === 'ttml' || keyName === 'unsyncedlyrics' || keyName.includes('lyric')) {
              res.freeLyrics = decodeMp4Text(dataAtoms[0]);
            }
          }
        }
      }
    }
  }

  walk(0, moov.length);
  return {
    title: res.title,
    artist: res.artist || res.albumArtist,
    lyrics: res.lyrics || res.freeLyrics,
    durationSec: res.durationSec,
    coverBlob: res.coverBlob,
  };
}

async function parseM4a(reader) {
  let pos = 0;
  while (pos + 8 <= reader.size) {
    const hdr = await reader.read(pos, 16);
    if (hdr.length < 8) break;
    let size = u32be(hdr, 0);
    const type = fourcc(hdr, 4);
    let head = 8;
    if (size === 1) {
      if (hdr.length < 16) break;
      size = u32be(hdr, 8) * 4294967296 + u32be(hdr, 12);
      head = 16;
    } else if (size === 0) {
      size = reader.size - pos;
    }
    if (size < head) break;
    if (type === 'moov') {
      const payloadLen = size - head;
      if (payloadLen > 0 && payloadLen <= MAX_BOX_READ) {
        const moov = await reader.read(pos + head, payloadLen);
        return parseMoovBuffer(moov);
      }
      break;
    }
    pos += size;
  }
  return { title: '', artist: '', lyrics: '', durationSec: null, coverBlob: null };
}

/* ====================================================================
 * 2. FLAC 解析
 * ==================================================================== */

async function parseFlac(reader) {
  const res = { title: '', artist: '', lyrics: '', durationSec: null, coverBlob: null };
  let albumArtist = '';
  let bestPicRank = 99;
  let pos = 4;

  while (pos + 4 <= reader.size) {
    const hdr = await reader.read(pos, 4);
    if (hdr.length < 4) break;
    const isLast = (hdr[0] & 0x80) !== 0;
    const type = hdr[0] & 0x7F;
    const len = (hdr[1] << 16) | (hdr[2] << 8) | hdr[3];
    pos += 4;
    if (pos + len > reader.size) break;

    if (type === 0 && len >= 18) {
      const info = await reader.read(pos, 18);
      const sampleRate = (info[10] << 12) | (info[11] << 4) | (info[12] >> 4);
      const totalHi = info[13] & 0x0F;
      const totalLo = u32be(info, 14);
      const totalSamples = totalHi * 4294967296 + totalLo;
      if (sampleRate > 0 && totalSamples > 0) res.durationSec = totalSamples / sampleRate;
    } else if (type === 4 && len > 8 && len <= MAX_BOX_READ) {
      const block = await reader.read(pos, len);
      let p = 0;
      const vendorLen = u32le(block, p);
      p += 4 + vendorLen;
      if (p + 4 <= block.length) {
        const count = u32le(block, p);
        p += 4;
        for (let i = 0; i < count && p + 4 <= block.length; i += 1) {
          const clen = u32le(block, p);
          p += 4;
          if (p + clen > block.length) break;
          const str = utf8.decode(block.subarray(p, p + clen));
          p += clen;
          const eq = str.indexOf('=');
          if (eq <= 0) continue;
          const k = str.slice(0, eq).trim().toUpperCase();
          const v = str.slice(eq + 1).trim();
          if (!v) continue;
          if (k === 'TITLE' && !res.title) res.title = v;
          else if (k === 'ARTIST' && !res.artist) res.artist = v;
          else if (k === 'ALBUMARTIST' && !albumArtist) albumArtist = v;
          else if ((k === 'LYRICS' || k === 'UNSYNCEDLYRICS' || k === 'TTML') && !res.lyrics) res.lyrics = v;
        }
      }
    } else if (type === 6 && len > 32 && len <= MAX_BOX_READ) {
      const pic = await reader.read(pos, len);
      let p = 0;
      const picType = u32be(pic, p); p += 4;
      const mimeLen = u32be(pic, p); p += 4;
      if (p + mimeLen + 4 <= pic.length) {
        const mime = latin1.decode(pic.subarray(p, p + mimeLen)).trim();
        p += mimeLen;
        const descLen = u32be(pic, p); p += 4 + descLen + 16; // skip width/height/depth/colors
        if (p + 4 <= pic.length) {
          const dataLen = u32be(pic, p); p += 4;
          if (p + dataLen <= pic.length) {
            const rank = picType === 3 ? 0 : 1;
            if (rank < bestPicRank) {
              const blob = makeCoverBlob(pic.subarray(p, p + dataLen), mime);
              if (blob) { res.coverBlob = blob; bestPicRank = rank; }
            }
          }
        }
      }
    }

    pos += len;
    if (isLast) break;
  }

  if (!res.artist) res.artist = albumArtist;
  return res;
}

/* ====================================================================
 * 3. MP3 (ID3v2 + MPEG 帧时长) 解析
 * ==================================================================== */

function synchsafe32(b, o) {
  return ((b[o] & 0x7F) << 21) | ((b[o + 1] & 0x7F) << 14) | ((b[o + 2] & 0x7F) << 7) | (b[o + 3] & 0x7F);
}

function removeUnsync(bytes) {
  let count = 0;
  for (let i = 0; i + 1 < bytes.length; i += 1) {
    if (bytes[i] === 0xFF && bytes[i + 1] === 0x00) count += 1;
  }
  if (!count) return bytes;
  const out = new Uint8Array(bytes.length - count);
  let w = 0;
  for (let i = 0; i < bytes.length; i += 1) {
    out[w++] = bytes[i];
    if (bytes[i] === 0xFF && i + 1 < bytes.length && bytes[i + 1] === 0x00) i += 1;
  }
  return out.subarray(0, w);
}

function findTerminator(bytes, start, wide) {
  if (wide) {
    for (let i = start; i + 1 < bytes.length; i += 2) {
      if (bytes[i] === 0 && bytes[i + 1] === 0) return i;
    }
    return bytes.length;
  }
  for (let i = start; i < bytes.length; i += 1) {
    if (bytes[i] === 0) return i;
  }
  return bytes.length;
}

function decodeId3String(bytes, enc) {
  if (!bytes || !bytes.length) return '';
  if (enc === 1) {
    if (bytes.length >= 2 && bytes[0] === 0xFE && bytes[1] === 0xFF) {
      return utf16be.decode(bytes.subarray(2)).replace(/\0+$/g, '').trim();
    }
    const body = (bytes.length >= 2 && bytes[0] === 0xFF && bytes[1] === 0xFE) ? bytes.subarray(2) : bytes;
    return utf16le.decode(body).replace(/\0+$/g, '').trim();
  }
  if (enc === 2) return utf16be.decode(bytes).replace(/\0+$/g, '').trim();
  if (enc === 3) return utf8.decode(bytes).replace(/\0+$/g, '').trim();
  // enc === 0 (ISO-8859-1)：不少旧文件实际存 UTF-8，若合法 UTF-8 优先用 UTF-8
  try {
    return new TextDecoder('utf-8', { fatal: true }).decode(bytes).replace(/\0+$/g, '').trim();
  } catch {
    return latin1.decode(bytes).replace(/\0+$/g, '').trim();
  }
}

function estimateMpegDuration(headBuf, audioBytes) {
  for (let i = 0; i + 4 < headBuf.length; i += 1) {
    if (headBuf[i] !== 0xFF || (headBuf[i + 1] & 0xE0) !== 0xE0) continue;
    const b1 = headBuf[i + 1], b2 = headBuf[i + 2], b3 = headBuf[i + 3];
    const verBits = (b1 >> 3) & 3;
    const layerBits = (b1 >> 1) & 3;
    const brIdx = (b2 >> 4) & 0x0F;
    const srIdx = (b2 >> 2) & 3;
    if (verBits === 1 || layerBits !== 1 || brIdx === 0 || brIdx === 15 || srIdx === 3) continue; // 聚焦 Layer III

    const isMpeg1 = verBits === 3;
    const srBase = [44100, 48000, 32000][srIdx];
    const sampleRate = verBits === 3 ? srBase : (verBits === 2 ? srBase / 2 : srBase / 4);
    const brTable1 = [0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320];
    const brTable2 = [0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160];
    const kbps = (isMpeg1 ? brTable1 : brTable2)[brIdx];
    const samplesPerFrame = isMpeg1 ? 1152 : 576;
    const mono = ((b3 >> 6) & 3) === 3;
    const sideInfo = isMpeg1 ? (mono ? 17 : 32) : (mono ? 9 : 17);

    // Xing / Info VBR 头
    const xingOff = i + 4 + sideInfo;
    if (xingOff + 12 <= headBuf.length) {
      const tag = fourcc(headBuf, xingOff);
      if ((tag === 'Xing' || tag === 'Info') && (headBuf[xingOff + 7] & 1)) {
        const frames = u32be(headBuf, xingOff + 8);
        if (frames > 0 && sampleRate > 0) return (frames * samplesPerFrame) / sampleRate;
      }
    }
    if (kbps > 0 && audioBytes > 0) return (audioBytes * 8) / (kbps * 1000);
    break;
  }
  return null;
}

async function parseMp3(reader) {
  const res = { title: '', artist: '', lyrics: '', durationSec: null, coverBlob: null };
  let albumArtist = '';
  let bestPicRank = 99;
  let audioOffset = 0;

  const head10 = await reader.read(0, 10);
  if (head10.length === 10 && head10[0] === 0x49 && head10[1] === 0x44 && head10[2] === 0x33) {
    const ver = head10[3];
    const flags = head10[5];
    const tagSize = synchsafe32(head10, 6);
    audioOffset = 10 + tagSize;

    if (tagSize > 0 && tagSize <= MAX_BOX_READ && (ver === 2 || ver === 3 || ver === 4)) {
      let tag = await reader.read(10, tagSize);
      if ((flags & 0x80) && ver <= 3) tag = removeUnsync(tag);

      let p = 0;
      if (flags & 0x40) {
        if (ver === 3 && tag.length >= 4) p += 4 + u32be(tag, 0);
        else if (ver === 4 && tag.length >= 4) p += synchsafe32(tag, 0);
      }

      const headerLen = ver === 2 ? 6 : 10;
      while (p + headerLen <= tag.length) {
        if (tag[p] === 0) break;
        let id = '';
        let fSize = 0;
        let fFlags2 = 0;
        if (ver === 2) {
          id = String.fromCharCode(tag[p], tag[p + 1], tag[p + 2]);
          fSize = (tag[p + 3] << 16) | (tag[p + 4] << 8) | tag[p + 5];
        } else {
          id = fourcc(tag, p);
          fSize = ver === 4 ? synchsafe32(tag, p + 4) : u32be(tag, p + 4);
          fFlags2 = tag[p + 9];
        }
        p += headerLen;
        if (fSize <= 0 || p + fSize > tag.length) break;

        let body = tag.subarray(p, p + fSize);
        p += fSize;

        if (ver === 4 && (fFlags2 & 0x02)) body = removeUnsync(body);
        if (ver === 4 && (fFlags2 & 0x01) && body.length >= 4) body = body.subarray(4);

        if ((id === 'TIT2' || id === 'TT2') && body.length > 1 && !res.title) {
          res.title = decodeId3String(body.subarray(1), body[0]);
        } else if ((id === 'TPE1' || id === 'TP1') && body.length > 1 && !res.artist) {
          res.artist = decodeId3String(body.subarray(1), body[0]);
        } else if ((id === 'TPE2' || id === 'TP2') && body.length > 1 && !albumArtist) {
          albumArtist = decodeId3String(body.subarray(1), body[0]);
        } else if ((id === 'TLEN' || id === 'TLE') && body.length > 1 && res.durationSec === null) {
          const ms = Number(decodeId3String(body.subarray(1), body[0]));
          if (Number.isFinite(ms) && ms > 0) res.durationSec = ms / 1000;
        } else if ((id === 'USLT' || id === 'ULT') && body.length > 4 && !res.lyrics) {
          const enc = body[0];
          const wide = enc === 1 || enc === 2;
          const descEnd = findTerminator(body, 4, wide);
          const textStart = Math.min(body.length, descEnd + (wide ? 2 : 1));
          res.lyrics = decodeId3String(body.subarray(textStart), enc);
        } else if ((id === 'TXXX' || id === 'TXX') && body.length > 2 && !res.lyrics) {
          const enc = body[0];
          const wide = enc === 1 || enc === 2;
          const descEnd = findTerminator(body, 1, wide);
          const desc = decodeId3String(body.subarray(1, descEnd), enc).toUpperCase();
          const valStart = Math.min(body.length, descEnd + (wide ? 2 : 1));
          if (desc === 'LYRICS' || desc === 'UNSYNCEDLYRICS' || desc === 'TTML') {
            res.lyrics = decodeId3String(body.subarray(valStart), enc);
          }
        } else if ((id === 'SYLT' || id === 'SLT') && body.length > 6 && !res.lyrics) {
          const enc = body[0];
          const timeFmt = body[4];
          const wide = enc === 1 || enc === 2;
          let sp = Math.min(body.length, findTerminator(body, 6, wide) + (wide ? 2 : 1));
          const syltLines = [];
          while (sp < body.length) {
            const tEnd = findTerminator(body, sp, wide);
            const txt = decodeId3String(body.subarray(sp, tEnd), enc);
            sp = tEnd + (wide ? 2 : 1);
            if (sp + 4 > body.length) break;
            const stamp = u32be(body, sp);
            sp += 4;
            if (timeFmt === 2 && txt.trim()) {
              syltLines.push(`[${formatClock(stamp / 1000)}.${String(Math.floor((stamp % 1000) / 10)).padStart(2, '0')}]${txt.trim()}`);
            }
          }
          if (syltLines.length) res.lyrics = syltLines.join('\n');
        } else if ((id === 'APIC' || id === 'PIC') && body.length > 8) {
          const enc = body[0];
          const wide = enc === 1 || enc === 2;
          let mime = '';
          let ap = 1;
          if (id === 'PIC') {
            const ext = latin1.decode(body.subarray(1, 4)).toLowerCase();
            mime = ext === 'png' ? 'image/png' : 'image/jpeg';
            ap = 4;
          } else {
            const mEnd = findTerminator(body, 1, false);
            mime = latin1.decode(body.subarray(1, mEnd)).trim().toLowerCase();
            ap = mEnd + 1;
          }
          if (ap < body.length) {
            const picType = body[ap++];
            const dEnd = findTerminator(body, ap, wide);
            const imgStart = Math.min(body.length, dEnd + (wide ? 2 : 1));
            const rank = picType === 3 ? 0 : 1;
            if (rank < bestPicRank && imgStart < body.length) {
              const blob = makeCoverBlob(body.subarray(imgStart), mime);
              if (blob) { res.coverBlob = blob; bestPicRank = rank; }
            }
          }
        }
      }
    }
  }

  if (!res.artist) res.artist = albumArtist;
  if (res.durationSec === null && audioOffset < reader.size) {
    const probe = await reader.read(audioOffset, 4096);
    res.durationSec = estimateMpegDuration(probe, reader.size - audioOffset);
  }
  return res;
}

/* ====================================================================
 * 统一入口：音频容器元数据提取
 * ==================================================================== */

export async function extractAudioMetadata(fileOrBytes) {
  const reader = makeReader(fileOrBytes);
  const head = await reader.read(0, 16);
  if (head.length >= 4 && fourcc(head, 0) === 'fLaC') {
    return parseFlac(reader);
  }
  if (head.length >= 8 && fourcc(head, 4) === 'ftyp') {
    return parseM4a(reader);
  }
  if (head.length >= 3 && head[0] === 0x49 && head[1] === 0x44 && head[2] === 0x33) {
    return parseMp3(reader);
  }
  if (head.length >= 2 && head[0] === 0xFF && (head[1] & 0xE0) === 0xE0) {
    return parseMp3(reader);
  }
  // 某些无 ftyp 前缀的旧 MP4/M4A
  if (head.length >= 8 && (fourcc(head, 4) === 'moov' || fourcc(head, 4) === 'mdat' || fourcc(head, 4) === 'wide')) {
    return parseM4a(reader);
  }
  throw new Error('Unsupported audio container');
}
