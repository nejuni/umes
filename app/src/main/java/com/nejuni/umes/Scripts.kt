package com.nejuni.umes

import org.json.JSONArray
import org.json.JSONObject

/** Plain JavaScript run inside pages. Android has no isolated worlds, so names are prefixed. */
object Scripts {
    const val BRIDGE = "__umesBridge"

    /** Reports whether anything audible or visible is playing. Event driven, no polling. */
    val MEDIA = """
        (function(){
          if (window.__umesMedia) return; window.__umesMedia = true;
          var live = new Set(), last = false;
          function report(){
            live.forEach(function(m){ if (m.paused || m.ended || !m.isConnected) live.delete(m); });
            var now = live.size > 0;
            if (now !== last && window.$BRIDGE) { last = now; window.$BRIDGE.postMessage(now ? "play" : "quiet"); }
          }
          function seen(e){
            var m = e.target; if (!(m instanceof HTMLMediaElement)) return;
            if (!m.paused && !(m.muted && m.autoplay)) live.add(m); else live.delete(m);
            report();
          }
          ["playing","pause","ended","emptied","volumechange"].forEach(function(n){ document.addEventListener(n, seen, true); });
        })();
    """.trimIndent()

    val PAUSE_MEDIA = """
        (function(){ window.__umesPaused = [];
          document.querySelectorAll("video,audio").forEach(function(m){
            if (!m.paused) { window.__umesPaused.push(m); m.pause(); } }); })();
    """.trimIndent()

    val RESUME_MEDIA = """
        (function(){ (window.__umesPaused || []).forEach(function(m){ var p = m.play(); if (p) p.catch(function(){}); });
          window.__umesPaused = []; })();
    """.trimIndent()

    /** Remembers editable areas the user typed into. */
    val TYPING = """
        (function(){
          if (window.__umesTyping) return; window.__umesTyping = new Set();
          document.addEventListener("input", function(e){
            var t = e.target; if (t && t.isContentEditable) window.__umesTyping.add(t); }, true);
          document.addEventListener("submit", function(){ window.__umesTyping.clear(); }, true);
        })();
    """.trimIndent()

    /** Returns what must survive sleep: unsent text, sessionStorage, and the scroll places. */
    val PROBE = """
        (function(){
          var typed = false;
          document.querySelectorAll("input,textarea").forEach(function(f){
            var t = (f.type || "").toLowerCase();
            if (["hidden","submit","button","checkbox","radio","range","color","search"].indexOf(t) >= 0) return;
            if (f.value && f.value !== f.defaultValue) typed = true;
          });
          (window.__umesTyping || new Set()).forEach(function(n){ if (n.isConnected && n.textContent.trim()) typed = true; });
          var store = null;
          try {
            var o = {}, size = 0;
            for (var i = 0; i < sessionStorage.length; i++) {
              var k = sessionStorage.key(i), v = sessionStorage.getItem(k); size += k.length + v.length; o[k] = v;
            }
            if (size > 0 && size <= 524288) store = o;
          } catch (e) {}
          var best = null, area = 0, all = document.getElementsByTagName("*");
          for (var j = 0; j < all.length && j < 4000; j++) {
            var el = all[j];
            if (el === document.documentElement || el === document.body || el.scrollTop <= 0) continue;
            var a = el.clientWidth * el.clientHeight; if (a > area) { area = a; best = el; }
          }
          function path(n){
            var parts = [];
            while (n && n.nodeType === 1 && n !== document.documentElement) {
              var i = 1, s = n; while ((s = s.previousElementSibling)) i++;
              parts.unshift(n.tagName.toLowerCase() + ":nth-child(" + i + ")"); n = n.parentElement;
            }
            return "html>" + parts.join(">");
          }
          return { typed: typed, origin: location.origin, store: store,
                   x: window.scrollX, y: window.scrollY,
                   inner: best ? path(best) : null, innerTop: best ? best.scrollTop : 0 };
        })();
    """.trimIndent()

    fun restoreStorage(origin: String, store: JSONObject) = """
        (function(){
          if (window !== window.top || location.origin !== ${JSONObject.quote(origin)} || window.__umesStored) return;
          window.__umesStored = true;
          var o = $store;
          try { Object.keys(o).forEach(function(k){ if (sessionStorage.getItem(k) === null) sessionStorage.setItem(k, o[k]); }); } catch (e) {}
        })();
    """.trimIndent()

    fun restorePlace(x: Double, y: Double, inner: String?, innerTop: Double) = """
        (function(){
          var stop = false, end = Date.now() + 8000;
          ["touchstart","wheel","keydown"].forEach(function(n){ addEventListener(n, function(){ stop = true; }, {once:true, passive:true}); });
          (function go(){
            if (stop) return;
            var done = true;
            if ($y > 0 || $x > 0) { scrollTo($x, $y); if (Math.abs(window.scrollY - $y) > 2) done = false; }
            var sel = ${if (inner == null) "null" else JSONObject.quote(inner)};
            if (sel) { var el = document.querySelector(sel);
              if (el) { el.scrollTop = $innerTop; if (Math.abs(el.scrollTop - $innerTop) > 2) done = false; } else done = false; }
            if (!done && Date.now() < end) setTimeout(go, 250);
          })();
        })();
    """.trimIndent()

    /**
     * One stylesheet for ad boxes plus the elements the user hid, chosen by host.
     * One rule per selector, so one bad selector cannot disable the rest.
     */
    fun styles(common: String, noAds: Collection<String>, perSite: Map<String, Collection<String>>): String {
        val sites = JSONObject()
        perSite.forEach { (site, selectors) -> sites.put(site, JSONArray(selectors.sorted())) }
        return """
            (function(){
              var common = ${JSONObject.quote(common)}, noAds = ${JSONArray(noAds.sorted())}, sites = $sites;
              var host = location.hostname;
              function under(s){ return host === s || host.endsWith("." + s); }
              var rules = [];
              if (common && !noAds.some(under)) rules.push(common);
              Object.keys(sites).forEach(function(s){ if (under(s)) rules = rules.concat(sites[s]); });
              if (!rules.length) return;
              function add(){
                var root = document.head || document.documentElement; if (!root) return false;
                if (document.getElementById("__umesHide")) return true;
                var el = document.createElement("style"); el.id = "__umesHide";
                el.textContent = rules.map(function(x){ return x + "{display:none!important}"; }).join(String.fromCharCode(10));
                root.appendChild(el); return true;
              }
              if (!add()) document.addEventListener("DOMContentLoaded", add, {once:true});
            })();
        """.trimIndent()
    }

    /** The next tap hides the tapped element and reports a selector for it. */
    val PICKER = """
        (function(){
          if (window.__umesPicking) return; window.__umesPicking = true;
          function path(n){
            if (n.id) return "#" + CSS.escape(n.id);
            var parts = [];
            while (n && n.nodeType === 1 && n !== document.body) {
              if (n.id) { parts.unshift("#" + CSS.escape(n.id)); return parts.join(">"); }
              var i = 1, s = n; while ((s = s.previousElementSibling)) i++;
              parts.unshift(n.tagName.toLowerCase() + ":nth-child(" + i + ")"); n = n.parentElement;
            }
            return "body>" + parts.join(">");
          }
          function pick(e){
            e.preventDefault(); e.stopPropagation();
            document.removeEventListener("click", pick, true); window.__umesPicking = false;
            var t = e.target; if (t === document.body || t === document.documentElement) return;
            var sel = path(t); t.style.setProperty("display", "none", "important");
            if (window.$BRIDGE) window.$BRIDGE.postMessage("hide:" + sel);
          }
          document.addEventListener("click", pick, true);
        })();
    """.trimIndent()
}
