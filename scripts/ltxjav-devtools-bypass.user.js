// ==UserScript==
// @name         ltxjav 开发者工具检测绕过
// @namespace    https://ltxjav.com/
// @version      1.0.0
// @description  禁用 ltxjav.com 播放页的 lxd 防调试检测，使打开 DevTools 时仍可正常加载视频流
// @match        https://ltxjav.com/embed/*
// @match        https://*.ltxjav.com/embed/*
// @run-at       document-start
// @grant        none
// ==/UserScript==

/*
 * 原理说明：
 * 1. /embed/{slug} 页面内联脚本会调用 player.js 暴露的 window.lxd(onInspect, delay)。
 *    lxd 会启动一个 Worker，Worker 先 postMessage(1) 再执行 debugger;。
 *    当 DevTools 打开时 Worker 被 debugger 暂停，主线程等待约 2~3 秒后触发 onInspect(true)，
 *    移除播放器并显示 “Please close the developer tools to watch this video.”。
 * 2. 本脚本在 document-start 阶段用访问器属性占住 window.lxd：
 *    - setter 吞掉 player.js 对 lxd 的赋值（真实检测函数不会生效）；
 *    - getter 返回一个立即完成的空函数；
 *    内联脚本执行 `window.lxd ? lxd(...) : Promise.resolve()` 时得到已 resolve 的 Promise，
 *    随后正常请求 /p/t/{slug} 获取视频源并播放，onInspect 永远不会被调用。
 * 3. 仅影响 window.lxd，不修改 lxq（取流逻辑）以及页面其它脚本。
 */
(function () {
  'use strict';

  var fakeLxd = function () {
    return Promise.resolve();
  };

  try {
    Object.defineProperty(window, 'lxd', {
      configurable: false,
      enumerable: true,
      get: function () {
        return fakeLxd;
      },
      set: function () {
        /* 忽略 player.js 注入的真实检测函数 */
      }
    });
  } catch (e) {
    // 属性已被其它脚本占用时退化为直接覆盖
    try {
      window.lxd = fakeLxd;
    } catch (e2) {}
  }
})();
