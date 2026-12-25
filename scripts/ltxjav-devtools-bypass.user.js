// ==UserScript==
// @name         ltxjav 开发者工具检测绕过
// @namespace    https://ltxjav.com/
// @version      1.1.0
// @description  禁用 ltxjav.com 的 lxd 防调试检测并解除 F12/右键/查看源码拦截，打开 DevTools 时仍可正常播放
// @match        https://ltxjav.com/*
// @match        https://*.ltxjav.com/*
// @run-at       document-start
// @grant        none
// ==/UserScript==

/*
 * 功能说明：
 * 1. 解除站点在 document 捕获阶段注册的 keydown / contextmenu 拦截：
 *    - 放行 F12、Ctrl/Cmd+Shift+I/J/C/K/E/U、Ctrl/Cmd+U/S（在 window 捕获阶段抢先截停事件，
 *      站点的 document 监听器收不到事件，也不会调用 preventDefault）；
 *    - 恢复右键菜单（可直接右键 → 检查 打开 DevTools）。
 * 2. 绕过 /embed/{slug} 的 lxd 防调试检测（主方案）：
 *    在 document-start 用访问器属性占住 window.lxd，setter 吞掉 player.js 的赋值，
 *    getter 返回 () => Promise.resolve()。内联脚本拿到已完成的 Promise 后直接取流播放，
 *    onInspect 永远不会被调用；lxq 取流逻辑不受影响。
 * 3. 拦截检测 Worker（兜底方案）：
 *    若 lxd 未被主方案拦截（例如脚本注入晚于页面脚本、或站点改版更换全局名），
 *    页面仍会创建一个包含 debugger 与 console.table 计时的 Worker。
 *    这里在 Blob / URL.createObjectURL / Worker 层识别该 Worker 并替换为立即返回 [0, 0]
 *    的假 Worker，使主线程拿不到“被 DevTools 暂停”的结果，从而不会触发 onInspect。
 * 4. 站点改版后若检测机制变化，需重新抓取 /embed/{slug} 与 player.js 核对。
 */
(function () {
  'use strict';

  // ---------- 1. 解除 F12 / 右键 / 查看源码拦截 ----------
  var DEVTOOLS_KEY_CODES = ['KeyI', 'KeyJ', 'KeyC', 'KeyK', 'KeyE', 'KeyU'];

  function isDevtoolsShortcut(e) {
    if (e.key === 'F12' || e.code === 'F12') return true;
    var mod = e.ctrlKey || e.metaKey;
    var more = e.shiftKey || e.altKey;
    if (mod && more && DEVTOOLS_KEY_CODES.indexOf(e.code) !== -1) return true;
    if (mod && !more && (e.code === 'KeyU' || e.code === 'KeyS')) return true;
    return false;
  }

  // window 的捕获阶段早于 document，先截停事件即可让站点的拦截器失效，且不阻止浏览器默认行为
  window.addEventListener('keydown', function (e) {
    if (isDevtoolsShortcut(e)) e.stopImmediatePropagation();
  }, true);

  window.addEventListener('contextmenu', function (e) {
    e.stopImmediatePropagation();
  }, true);

  // ---------- 2. 主方案：占住 window.lxd ----------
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
    try {
      window.lxd = fakeLxd;
    } catch (e2) {}
  }

  // ---------- 3. 兜底方案：拦截带 debugger 的检测 Worker ----------
  try {
    var NativeBlob = window.Blob;
    var NativeWorker = window.Worker;
    var NativeURL = window.URL;

    if (NativeBlob && NativeWorker && NativeURL && NativeURL.createObjectURL) {
      var nativeCreateObjectURL = NativeURL.createObjectURL;
      var detectorURLs = {};

      window.Blob = function (parts, options) {
        var blob = new NativeBlob(parts, options);
        try {
          var text = '';
          if (parts && parts.length) {
            for (var i = 0; i < parts.length; i++) {
              text += String(parts[i]);
            }
          }
          // 检测 Worker 的特征：同时包含 debugger 语句与 console.table 计时
          if (text.indexOf('debugger') !== -1 && text.indexOf('console.table') !== -1) {
            blob.__ltxDetector = true;
          }
        } catch (e) {}
        return blob;
      };
      window.Blob.prototype = NativeBlob.prototype;

      NativeURL.createObjectURL = function (blob) {
        if (blob && blob.__ltxDetector) {
          var fakeUrl = 'blob:ltx-detector-neutralized-' + Math.random().toString(36).slice(2);
          detectorURLs[fakeUrl] = true;
          return fakeUrl;
        }
        return nativeCreateObjectURL.apply(NativeURL, arguments);
      };

      window.Worker = function (url, options) {
        if (detectorURLs[String(url)]) {
          // 返回普通对象而不是 this，避免继承原生 Worker.prototype 上 onmessage 访问器导致 Illegal invocation
          var fake = {
            onmessage: null,
            onerror: null,
            addEventListener: function (type, fn) {
              if (type === 'message') fake.onmessage = fn;
            },
            removeEventListener: function () {},
            dispatchEvent: function () {
              return true;
            },
            postMessage: function () {
              setTimeout(function () {
                if (typeof fake.onmessage === 'function') {
                  fake.onmessage({ data: [0, 0] });
                }
              }, 0);
            },
            terminate: function () {}
          };
          return fake;
        }
        return new NativeWorker(url, options);
      };
      window.Worker.prototype = NativeWorker.prototype;
    }
  } catch (e) {}
})();
