// 生成 Nova 内置的 GlowMusic WebGL2 歌词舞台资源。
//
// 来源：https://github.com/yulongc659-del/GlowMusic （MIT）的 ios-stage 离线舞台，
// 由 `npm install && node ios-stage/build.mjs` 产出单文件 `ios-stage/dist/stage-ios.html`。
// 本脚本只做一件事：在舞台主脚本之前注入一层桥垫片，把 iOS 的
// `window.webkit.messageHandlers.amBridge.postMessage(msg)` 转发到 Android 的
// `AmStageNative.postMessage(JSON.stringify(msg))`，不改动舞台本身的任何逻辑。
//
// 用法：
//   node tools/glow_stage/build_stage.mjs <stage-ios.html 路径>
// 默认读取 C:\build\GlowMusic\ios-stage\dist\stage-ios.html，输出到
// app/src/main/assets/glow_stage/stage.html。
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const repo = resolve(here, '..', '..');
const source = process.argv[2] || 'C:/build/GlowMusic/ios-stage/dist/stage-ios.html';
const target = resolve(repo, 'app/src/main/assets/glow_stage/stage.html');

const SHIM = `<script>(function () {
  var post = function (message) {
    try { window.AmStageNative.postMessage(JSON.stringify(message || {})); } catch (e) {}
  };
  window.webkit = window.webkit || {};
  window.webkit.messageHandlers = window.webkit.messageHandlers || {};
  window.webkit.messageHandlers.amBridge = { postMessage: post };
})();</script>`;

let html = readFileSync(source, 'utf8');
const sIdx = html.indexOf('<script>');
const eIdx = html.lastIndexOf('</script>');
if (sIdx < 0 || eIdx < 0 || eIdx < sIdx) throw new Error('stage-ios.html 中找不到内联主脚本');
if (html.includes('AmStageNative')) throw new Error('来源文件已经注入过桥垫片');
html = html.slice(0, sIdx) + SHIM + '\n' + html.slice(sIdx, eIdx + '</script>'.length) + html.slice(eIdx + '</script>'.length);

mkdirSync(dirname(target), { recursive: true });
writeFileSync(target, html);
console.log(`written ${target} (${Buffer.byteLength(html)} bytes)`);