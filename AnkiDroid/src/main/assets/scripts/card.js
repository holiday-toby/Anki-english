var resizeDone = false;

/*
  Handle image resizing if the image exceeds the window dimensions.

  If we are using the Chrome engine, add the "chrome" class to the
  body and defer image resizing to pure CSS. The Chrome engine can
  handle image resizing on its own, but for older versions of WebView,
  we do it here.

  If we are resizing with JavaScript, we also account for the CSS zoom
  level applied to the image. If an image is scaled with CSS zoom, the
  dimensions given to us by the browser will not be scaled
  accordingly, giving us only the original dimensions. We have to
  fetch the zoom value and scale the dimensions with it before
  checking if the image exceeds the window bounds.

  If the WebView loads too early on Android <= 2.3 (which happens on
  the first card or regularly with WebView switching enabled), then
  the window dimensions returned to us are 0x0. In this case, we skip
  image resizing and try again after we know the window has fully
  loaded with a method call initiated from Java (onPageFinished).
*/
var resizeImages = function () {
    if (navigator.userAgent.indexOf("Chrome") > -1) {
        document.body.className = document.body.className + " chrome";
    } else {
        if (window.innerWidth === 0 || window.innerHeight === 0) {
            return;
        }
        var maxWidth = window.innerWidth * 0.9;
        var maxHeight = window.innerHeight * 0.9;
        var ratio = 0;
        var images = document.getElementsByTagName("img");
        for (var i = 0; i < images.length; i++) {
            var img = images[i];
            var scale = 1;
            var zoom = window.getComputedStyle(img).getPropertyValue("zoom");
            if (!isNaN(zoom)) {
                scale = zoom;
            }
            var width = img.width * scale;
            var height = img.height * scale;
            if (width > maxWidth) {
                img.width = maxWidth;
                img.height = height * (maxWidth / width);
                width = img.width;
                height = img.height;
                img.style.zoom = 1;
            }
            if (height > maxHeight) {
                img.width = width * (maxHeight / height);
                img.height = maxHeight;
                img.style.zoom = 1;
            }
        }
    }
    resizeDone = true;
};

/* Tell the app that we no longer want to focus the WebView and should instead return keyboard
 * focus to a native answer input method.
 * Naming subject to change.
 */
function _relinquishFocus() {
    // Clicking on a hint set the Android mouse cursor to a text entry bar, even after navigating
    // away. This fixes the issue.
    document.body.style.cursor = "default";
    window.location.href = "signal:relinquishFocus";
}

/* Tell the app that the input box got focus. See also
 * AbstractFlashcardViewer and CompatV15 */
function taFocus() {
    window.location.href = "signal:typefocus";
}

/*  Call displayCardAnswer() and answerCard() from anki deck template using javascript
 *  See also AbstractFlashcardViewer.
 */
function showAnswer() {
    window.location.href = "signal:show_answer";
}
function buttonAnswerEase1() {
    window.location.href = "signal:answer_ease1";
}
function buttonAnswerEase2() {
    window.location.href = "signal:answer_ease2";
}
function buttonAnswerEase3() {
    window.location.href = "signal:answer_ease3";
}
function buttonAnswerEase4() {
    window.location.href = "signal:answer_ease4";
}

/* Reload card.html */
function reloadPage() {
    window.location.href = "signal:reload_card_html";
}

/* Inform the app of the current 'type in the answer' value */
function taChange(itag) {
    //#5944 - percent wasn't encoded, but Mandarin was.
    var encodedVal = encodeURI(itag.value);
    window.location.href = "typechangetext:" + encodedVal;
}

/* Look at the text entered into the input box and send the text on a return */
function taKey(itag, e) {
    var keycode;
    if (window.event) {
        keycode = window.event.keyCode;
    } else if (e) {
        keycode = e.which;
    } else {
        return true;
    }

    if (keycode == 13) {
        //#5944 - percent wasn't encoded, but Mandarin was.
        var encodedVal = encodeURI(itag.value);
        window.location.href = "typeentertext:" + encodedVal;
        return false;
    } else {
        return true;
    }
}

// Only the exact built-in vocabulary presentation receives this per-load marker from Reviewer.
function setReviewerAudioState(token, state) {
    const meta = document.head.querySelector('meta[name="anki-review-audio"]');
    if (!meta || meta.content !== token) return;
    const button = document.querySelector('.shanghai-audio a[role="button"][data-reviewer-audio]');
    if (!button) return;
    const label = {
        IDLE: "英音 · 朗读",
        LOADING: "英音 · 加载中",
        PLAYING: "英音 · 播放中",
        ERROR: "英音失败 · 重试",
    }[state];
    if (!label || button.getAttribute("aria-label") === label) return;
    button.setAttribute("aria-label", label);
    button.querySelector("[role=status] > span").textContent = label;
}

document.addEventListener("DOMContentLoaded", function () {
    const meta = document.head.querySelector('meta[name="anki-review-audio"]');
    if (!meta) return;
    const button = document.querySelector('.shanghai-audio a.replay-button[href="playsound:q:0"]');
    if (!button) return;
    button.setAttribute("role", "button");
    button.dataset.reviewerAudio = "";
    button.href += "#" + meta.content;
    button.querySelector("span")?.setAttribute("aria-hidden", "true");
    const status = document.createElement("span");
    status.setAttribute("role", "status");
    status.appendChild(document.createElement("span"));
    button.appendChild(status);
    const style = document.createElement("style");
    style.textContent =
        ".shanghai-audio a[data-reviewer-audio]{width:min(12em,100%)}" +
        ".shanghai-audio a[data-reviewer-audio]::after{content:none}" +
        ".shanghai-audio a[data-reviewer-audio] [role=status]{display:grid;min-width:0}" +
        ".shanghai-audio a[data-reviewer-audio] [role=status]>span,.shanghai-audio a[data-reviewer-audio] [role=status]::before{grid-area:1/1;align-self:center;display:block}" +
        '.shanghai-audio a[data-reviewer-audio] [role=status]::before{content:"英音失败 · 重试";visibility:hidden}';
    document.head.appendChild(style);
    setReviewerAudioState(meta.content, "IDLE");
    // An anchor already generates one click on Enter. Give Space the native button release behavior.
    button.addEventListener("keydown", function (event) {
        if (event.key === " ") event.preventDefault();
        if (event.key === " " || event.key === "Enter") event.stopPropagation();
    });
    button.addEventListener("keyup", function (event) {
        if (event.key === " ") {
            event.preventDefault();
            event.stopPropagation();
            button.click();
        }
    });
    button.addEventListener("click", function (event) {
        event.stopPropagation();
    });
});

// A fresh paired question and answer share a WebView origin and a native per-load token.
// Storage holds only one token and its CSS-pixel scroll offset. Unpaired loads keep the
// renderer's usual top/answer anchors, including user-authored templates.
function readPairedQuestionScroll() {
    var meta = document.head.querySelector('meta[name="anki-review-viewport"]');
    if (!meta) return null;
    var marker = /^(front|back):([0-9a-f-]{36})$/.exec(meta.content);
    if (!marker) return null;
    var key = "ankidroid.reviewer.questionScroll";
    var prefix = marker[2] + ":";
    try {
        if (marker[1] === "front") {
            sessionStorage.setItem(key, prefix + "0");
            function remember() {
                try {
                    var active = sessionStorage.getItem(key);
                    if (active && active.indexOf(prefix) === 0) {
                        sessionStorage.setItem(key, prefix + window.scrollY);
                    }
                } catch (_) {
                    // Storage may have become unavailable since the question loaded.
                }
            }
            window.addEventListener("scroll", remember, { passive: true });
            window.addEventListener("pagehide", remember);
            return null;
        }
        var saved = sessionStorage.getItem(key);
        if (!saved || saved.indexOf(prefix) !== 0) return null;
        sessionStorage.removeItem(key);
        var value = saved.slice(prefix.length);
        var y = Number(value);
        return value.trim() !== "" && Number.isFinite(y) && y >= 0 ? y : null;
    } catch (_) {
        return null;
    }
}

var pairedQuestionScroll = readPairedQuestionScroll();
var pairedScrollRestored = false;

window.onload = function () {
    /* If the WebView loads too early on Android <= 4.3 (which happens
       on the first card or regularly with WebView switching enabled),
       the window dimensions returned to us will be default built-in
       values. In this case, issuing a scroll event will force the
       browser to recalculate the dimensions and give us the correct
       values, so we do this every time. This lets us resize images
       correctly. */
    if (pairedQuestionScroll === null) window.scrollTo(0, 0);
    resizeImages();
    if (pairedQuestionScroll === null) {
        window.location.href = "#answer";
    } else if (!pairedScrollRestored) {
        pairedScrollRestored = true;
        window.scrollTo(0, pairedQuestionScroll);
    }
};

function _runHook(arr) {
    var promises = [];

    for (var i = 0; i < arr.length; i++) {
        promises.push(arr[i]());
    }

    return Promise.all(promises);
}

var onUpdateHook = [];
var onShownHook = [];

var onPageFinished = function () {
    if (!resizeDone) {
        resizeImages();
        /* Re-anchor ordinary cards after image resize. A paired answer keeps the reader's position. */
        if (pairedQuestionScroll === null) window.location.href = "#answer";
    }

    var card = document.querySelector(".card");

    var typedElement = document.getElementsByName("typed")[0];

    _runHook(onUpdateHook)
        .then(() => {
            if (window.MathJax != null) {
                /* Anki-Android adds mathjax-needs-to-render" as a class to the card when
                   it detects both \( and \) or \[ and \].

                   This does not control *loading* MathJax, but rather controls whether or not MathJax
                   renders content.  We hide all the content until MathJax renders, because otherwise
                   the content loads, and has to reflow after MathJax renders, and it's unsightly.
                   However, if we hide all the content every time, folks don't like the repainting after
                   every question or answer.  This is a middle-ground, where there is no repainting due to
                   MathJax on non-MathJax cards, and on MathJax cards, there is a small flicker, but there's
                   no reflowing because the content only shows after MathJax has rendered. */

                if (card.classList.contains("mathjax-needs-to-render")) {
                    return MathJax.startup.promise
                        .then(() => MathJax.typesetPromise([card]))
                        .then(() => card.classList.remove("mathjax-needs-to-render"));
                }
            }
        })
        .then(() => card.classList.add("mathjax-rendered"))
        .then(() => {
            // Focus if the element contains the attribute
            if (typedElement && typedElement.getAttribute("data-focus") === "true") {
                typedElement.focus();
            }
        })
        .then(_runHook(onShownHook));
};

/* Add function 2 hook to function 1.
 * Function 2 should be `(arg: Object) => void`;  `arg` will be an Object returned from `JSON.parse`
 */
function addHook(fn1, fn2) {
    if (fn1 === "ankiSearchCard") {
        searchCardHook.push(fn2);
    }
    if (fn1 === "ankiSttResult") {
        speechToTextHook.push(fn2);
    }
}

let searchCardHook = [];
function ankiSearchCard(result) {
    if (!searchCardHook) {
        return;
    }

    result = JSON.parse(result);
    for (var i = 0; i < searchCardHook.length; i++) {
        searchCardHook[i](result);
    }
}

// hook for getting speech to text result in callback method
let speechToTextHook = [];
function ankiSttResult(result) {
    if (!speechToTextHook) {
        return;
    }
    result = JSON.parse(result);
    result.value = JSON.parse(result.value);
    for (var i = 0; i < speechToTextHook.length; i++) {
        speechToTextHook[i](result);
    }
}

function showHint() {
    var hints = document.querySelectorAll("a.hint");
    for (var i = 0; i < hints.length; i++) {
        if (hints[i].style.display != "none") {
            hints[i].click();
            break;
        }
    }
}

function showAllHints() {
    document.querySelectorAll("a.hint").forEach(el => {
        el.click();
    });
}

function userAction(number) {
    try {
        let userJs = globalThis[`userJs${number}`];
        if (userJs != null) {
            userJs();
        } else {
            window.location.href = `missing-user-action:${number}`;
        }
    } catch (e) {
        alert(e);
    }
}
