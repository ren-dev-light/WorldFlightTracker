package com.ren.worldflighttracker.ui.components

import com.ren.worldflighttracker.domain.model.LiveAtcChannelOption
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Client-side DOM feed extractor, HTML5 player event bridge scripts, and JSON feed parser
 * for [LiveAtcWebController].
 *
 * Security & Compliance note:
 * - Never attempts to solve, click, or bypass Cloudflare / human-verification challenges.
 *   If a passive access check is detected, `WftLiveAtcBridge.onVerificationGate()` immediately
 *   notifies the UI so the official frame is shown directly to the user.
 */
internal object LiveAtcJsScripts {
    private val feedParserJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun buildFeedExtractionJs(safeIcao: String, epochAtStart: Int = 0): String = """
        (function() {
            try {
                var title = (document.title || '');
                var html = (document.documentElement ? document.documentElement.innerHTML : '');
                var bodyTxt = (document.body ? (document.body.innerText || document.body.textContent || '') : '');

                var isGenuineLiveAtcPage =
                    title.indexOf('LiveATC') !== -1 ||
                    bodyTxt.indexOf('LiveATC.net') !== -1 ||
                    bodyTxt.indexOf('Feed Status') !== -1 ||
                    bodyTxt.indexOf('currently no feeds') !== -1 ||
                    bodyTxt.indexOf('No feeds found') !== -1 ||
                    html.indexOf('myHTML5Popup') !== -1 ||
                    html.indexOf('hlisten.php') !== -1 ||
                    html.indexOf('flisten.php') !== -1;

                var hasCfChallenge = !isGenuineLiveAtcPage && (
                    html.indexOf('/cdn-cgi/challenge-platform/') !== -1 ||
                    html.indexOf('cf-turnstile') !== -1 ||
                    html.indexOf('cf-chl-') !== -1 ||
                    html.indexOf('challenges.cloudflare.com') !== -1 ||
                    title.indexOf('Just a moment') !== -1 ||
                    title.indexOf('しばらくお待ち') !== -1 ||
                    title.indexOf('セキュリティ') !== -1 ||
                    title.indexOf('Attention Required') !== -1 ||
                    document.getElementById('challenge-running') !== null ||
                    document.getElementById('challenge-stage') !== null
                );

                if (hasCfChallenge) {
                    WftLiveAtcBridge.onVerificationGate();
                    return 'CF_GATE';
                }

                if (!isGenuineLiveAtcPage) {
                    return 'NOT_READY';
                }

                if (!document.getElementById('wft-clean-dir-css')) {
                    var st = document.createElement('style');
                    st.id = 'wft-clean-dir-css';
                    st.textContent = 'body{max-width:100%!important;overflow-x:hidden!important;} table{max-width:100%!important;} iframe[src*="doubleclick"],ins.adsbygoogle{display:none!important;}';
                    var targetHead = document.head || document.documentElement;
                    if (targetHead) targetHead.appendChild(st);
                }

                var defaultIcao = '$safeIcao'.toLowerCase();
                var anchors = Array.prototype.slice.call(document.querySelectorAll('a, area, button, input[type="button"]'));
                var results = [];
                var seenKeys = {};
                var listenIdx = 0;

                function findFeedHeaderAndMeta(el) {
                    var feedTitle = '';
                    var blockText = '';
                    var tr = el.closest ? el.closest('tr') : null;
                    if (tr && tr.parentElement) {
                        var rows = Array.prototype.slice.call(tr.parentElement.children);
                        var myPos = rows.indexOf(tr);
                        var startPos = Math.max(0, myPos - 7);
                        var endPos = Math.min(rows.length - 1, myPos + 5);
                        for (var i = myPos; i >= startPos; i--) {
                            var r = rows[i];
                            var blueTd = r.querySelector ? r.querySelector('td[bgcolor="lightblue"], td[style*="lightblue"], th[bgcolor="lightblue"], td.td0') : null;
                            if (blueTd) {
                                feedTitle = (blueTd.innerText || blueTd.textContent || '').trim();
                                startPos = i;
                                break;
                            }
                        }
                        for (var j = startPos; j <= endPos; j++) {
                            blockText += ' ' + (rows[j].innerText || rows[j].textContent || '');
                        }
                    }
                    if (!feedTitle) {
                        var container = el.closest ? (el.closest('table') || el.parentElement) : el.parentElement;
                        if (container) {
                            var b = container.querySelector ? container.querySelector('td[bgcolor="lightblue"], strong, b') : null;
                            if (b) feedTitle = (b.innerText || b.textContent || '').trim();
                            blockText = (container.innerText || container.textContent || '');
                        }
                    }
                    feedTitle = feedTitle.replace(/\s+/g, ' ').trim();
                    var isUp = !(/Feed Status:\s*DOWN/i.test(blockText));
                    var listMatch = blockText.match(/Listeners:\s*(\d+)/i);
                    var listeners = listMatch ? parseInt(listMatch[1], 10) : 0;
                    var freqMatches = blockText.match(/\b1[123]\d\.\d{1,3}\b/g) || [];
                    var uniqFreqs = [];
                    for (var f = 0; f < freqMatches.length && uniqFreqs.length < 2; f++) {
                        if (uniqFreqs.indexOf(freqMatches[f]) === -1) uniqFreqs.push(freqMatches[f]);
                    }
                    return {
                        title: feedTitle,
                        isUp: isUp,
                        listeners: isNaN(listeners) ? 0 : listeners,
                        freqs: uniqFreqs.join(' / '),
                        rawBlock: blockText
                    };
                }

                for (var k = 0; k < anchors.length; k++) {
                    var a = anchors[k];
                    var txt = ((a.innerText || a.textContent || a.value || '') + '').trim();
                    var innerH = (a.innerHTML || '') + '';
                    var onclick = (a.getAttribute('onclick') || '') + '';
                    var href = (a.getAttribute('href') || '') + '';
                    var combined = onclick + ' ' + href;

                    // LiveATC's green [LISTEN] button is often an <img src="/images/listen.gif"> with empty innerText
                    var hasListenImg = /listen\.(gif|png|jpg|jpeg|webp|svg)/i.test(innerH) || /alt=["'][^"']*listen/i.test(innerH);
                    var isPopupOrStream = /myHTML5Popup|myPopup|launchPlayer/i.test(combined) ||
                        /(?:hlisten|flisten)\.php/i.test(combined) ||
                        /\/play\/[a-zA-Z0-9_-]+\.pls/i.test(combined) ||
                        /play\.php\?mount=/i.test(combined);
                    var isListenLabel = hasListenImg || /^LISTEN$/i.test(txt) ||
                        (txt.toUpperCase().indexOf('LISTEN') !== -1 && combined.length > 2);

                    if (!isPopupOrStream && !isListenLabel) continue;
                    if (/archive\.php/i.test(combined)) continue;

                    var mount = '';
                    var icaoCode = defaultIcao;
                    var mPopup = combined.match(/myHTML5Popup\s*\(\s*['"]([^'"]+)['"](?:\s*,\s*['"]([^'"]*)['"])?/i) ||
                                 combined.match(/myPopup\s*\(\s*['"]([^'"]+)['"](?:\s*,\s*['"]([^'"]*)['"])?/i);
                    if (mPopup) {
                        mount = mPopup[1];
                        if (mPopup[2]) icaoCode = mPopup[2];
                    } else {
                        var mHref = combined.match(/(?:hlisten|flisten|play)\.php\?[^'"\s>]*mount=([^&'"\s>]+)/i) ||
                                    combined.match(/\/play\/([a-zA-Z0-9_-]+)\.pls/i);
                        if (mHref) mount = mHref[1];
                    }

                    var meta = findFeedHeaderAndMeta(a);
                    if (!mount && meta.rawBlock) {
                        var mPls = meta.rawBlock.match(/\/play\/([a-zA-Z0-9_-]+)\.pls/i);
                        if (mPls) mount = mPls[1];
                    }

                    // Reject sidebar/footer navigation links without a valid stream mount identifier
                    if (!mount || !/^[a-zA-Z0-9_-]{2,48}$/.test(mount)) continue;

                    var myIdx = listenIdx++;
                    var cleanTitle = meta.title || mount.toUpperCase();
                    if (/^LISTEN$/i.test(cleanTitle)) cleanTitle = mount.toUpperCase();

                    var key = mount.toLowerCase();
                    if (seenKeys[key]) continue;
                    seenKeys[key] = true;

                    var playerUrl = 'https://www.liveatc.net/hlisten.php?mount=' +
                        encodeURIComponent(mount) + '&icao=' + encodeURIComponent(icaoCode || defaultIcao);

                    results.push({
                        id: key,
                        title: cleanTitle,
                        mount: mount,
                        playerUrl: playerUrl,
                        domIdx: myIdx,
                        isUp: meta.isUp,
                        listeners: meta.listeners,
                        freqs: meta.freqs
                    });
                }

                WftLiveAtcBridge.onFeedsJson('$safeIcao', $epochAtStart, JSON.stringify(results));
                return 'OK';
            } catch (e) {
                return 'ERR';
            }
        })();
    """.trimIndent()

    fun buildHtml5PlayerHookJs(autoPlayLiteral: String): String = """
        (function() {
            try {
                var title = (document.title || '');
                var html = (document.documentElement ? document.documentElement.innerHTML : '');
                if (title.indexOf('Just a moment') !== -1 ||
                    title.indexOf('しばらくお待ち') !== -1 ||
                    html.indexOf('/cdn-cgi/challenge-platform/') !== -1 ||
                    document.getElementById('challenge-running') !== null) {
                    WftLiveAtcBridge.onVerificationGate();
                    return;
                }

                if (!document.getElementById('wft-hlisten-css')) {
                    var st = document.createElement('style');
                    st.id = 'wft-hlisten-css';
                    st.textContent = 'html,body{margin:4px!important;padding:0!important;max-width:100%!important;overflow-x:hidden!important;font-family:sans-serif!important;} table,div,audio{max-width:100%!important;} audio{width:100%!important;min-height:44px!important;} iframe[src*="doubleclick"],ins.adsbygoogle{display:none!important;}';
                    var hTarget = document.head || document.documentElement;
                    if (hTarget) hTarget.appendChild(st);
                }

                function bindAudioEvents(a) {
                    if (!a || a.__wftBound) return;
                    a.__wftBound = true;
                    a.addEventListener('playing', function() { WftLiveAtcBridge.onAudioState('PLAYING'); });
                    a.addEventListener('waiting', function() { WftLiveAtcBridge.onAudioState('BUFFERING'); });
                    a.addEventListener('pause', function() { WftLiveAtcBridge.onAudioState('PAUSED'); });
                    a.addEventListener('error', function() { WftLiveAtcBridge.onAudioState('ERROR'); });
                    if (!a.paused && a.currentTime > 0) {
                        WftLiveAtcBridge.onAudioState('PLAYING');
                    }
                }

                document.querySelectorAll('audio').forEach(bindAudioEvents);
                if (!window.__wftAudioObserver && window.MutationObserver) {
                    window.__wftAudioObserver = new MutationObserver(function() {
                        document.querySelectorAll('audio').forEach(bindAudioEvents);
                    });
                    window.__wftAudioObserver.observe(document.documentElement || document.body, { childList: true, subtree: true });
                }

                window.wftPlayLiveAtc = function() {
                    var played = false;
                    try {
                        if (window.jQuery && jQuery('#jquery_jplayer_1').length && jQuery('#jquery_jplayer_1').jPlayer) {
                            jQuery('#jquery_jplayer_1').jPlayer('play');
                            played = true;
                        }
                    } catch (e) {}
                    var jpPlay = document.querySelector('.jp-play');
                    if (jpPlay && jpPlay.offsetParent !== null) {
                        try { jpPlay.click(); played = true; } catch (e) {}
                    }
                    var audios = document.querySelectorAll('audio');
                    for (var i = 0; i < audios.length; i++) {
                        bindAudioEvents(audios[i]);
                        audios[i].muted = false;
                        audios[i].volume = 1.0;
                        var p = audios[i].play();
                        if (p && p.then) {
                            p.then(function() { WftLiveAtcBridge.onAudioState('PLAYING'); })
                             .catch(function() {});
                        }
                        played = true;
                    }
                    return played;
                };

                window.wftPauseLiveAtc = function() {
                    try {
                        if (window.jQuery && jQuery('#jquery_jplayer_1').length && jQuery('#jquery_jplayer_1').jPlayer) {
                            jQuery('#jquery_jplayer_1').jPlayer('pause');
                        }
                    } catch (e) {}
                    var jpPause = document.querySelector('.jp-pause, .jp-stop');
                    if (jpPause && jpPause.offsetParent !== null) {
                        try { jpPause.click(); } catch (e) {}
                    }
                    document.querySelectorAll('audio').forEach(function(a) { a.pause(); });
                    WftLiveAtcBridge.onAudioState('PAUSED');
                };

                window.__wftPaused = !$autoPlayLiteral;
                if ($autoPlayLiteral) {
                    window.wftPlayLiveAtc();
                    setTimeout(function() {
                        if (window.__wftPaused) return;
                        var anyPlaying = false;
                        document.querySelectorAll('audio').forEach(function(a) { if (!a.paused) anyPlaying = true; });
                        if (!anyPlaying) window.wftPlayLiveAtc();
                    }, 600);
                    setTimeout(function() {
                        if (window.__wftPaused) return;
                        var anyPlaying = false;
                        document.querySelectorAll('audio').forEach(function(a) { if (!a.paused) anyPlaying = true; });
                        if (!anyPlaying) window.wftPlayLiveAtc();
                    }, 1500);
                    setTimeout(function() {
                        if (window.__wftPaused) return;
                        var anyPlaying = false;
                        document.querySelectorAll('audio').forEach(function(a) { if (!a.paused) anyPlaying = true; });
                        if (!anyPlaying && window.WftLiveAtcBridge && WftLiveAtcBridge.onAutoPlayBlocked) {
                            WftLiveAtcBridge.onAutoPlayBlocked();
                        }
                    }, 2800);
                }
            } catch (e) {}
        })();
    """.trimIndent()

    fun parseExtractedFeedsJson(icao: String, jsonStr: String): List<LiveAtcChannelOption> {
        if (jsonStr.isBlank()) return emptyList()
        return runCatching {
            val arr = feedParserJson.parseToJsonElement(jsonStr).jsonArray
            arr.mapIndexedNotNull { idx, elem ->
                val obj = elem.jsonObject
                val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (title.isEmpty()) return@mapIndexedNotNull null
                val mount = obj["mount"]?.jsonPrimitive?.contentOrNull?.trim()
                    ?.takeIf { it.matches(Regex("^[A-Za-z0-9_-]{2,48}$")) }
                    ?: return@mapIndexedNotNull null
                val playerUrl = obj["playerUrl"]?.jsonPrimitive?.contentOrNull?.trim()
                    ?.takeIf { it.isNotEmpty() && isAllowedLiveAtcHttpsUri(it) }
                    ?: return@mapIndexedNotNull null
                val domIdx = obj["domIdx"]?.jsonPrimitive?.intOrNull ?: -1
                val isUp = obj["isUp"]?.jsonPrimitive?.booleanOrNull ?: true
                val listeners = obj["listeners"]?.jsonPrimitive?.intOrNull ?: 0
                val freqs = obj["freqs"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                LiveAtcChannelOption(
                    id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "${icao}_$idx",
                    title = title,
                    mount = mount,
                    playerUrl = playerUrl,
                    domListenIndex = domIdx,
                    isUp = isUp,
                    listeners = listeners,
                    frequenciesSummary = freqs
                )
            }
        }.getOrDefault(emptyList())
    }
}
