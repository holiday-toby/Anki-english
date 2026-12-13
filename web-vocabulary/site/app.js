"use strict";

(() => {
    const words = globalThis.VOCABULARY;
    const review = globalThis.Review;
    const key = "shanghai-vocabulary-v1";
    const allUnits = [...new Set(words.map(word => word.unit))].sort((a, b) => a - b);
    const tones = new Map(words.map((word, index) => [word.id, index % 5]));
    const get = id => document.getElementById(id);
    const wordCard = get("word-card");
    const wordNode = get("word");
    const wordUnit = get("word-unit");
    const play = get("play");
    const reveal = get("reveal");
    const ratings = get("ratings");
    const ratingButtons = [...ratings.querySelectorAll("button")];
    const meaning = get("meaning");
    const complete = get("complete");
    const announcement = get("announcement");
    const dialog = get("unit-dialog");
    const reviewMode = get("review-mode");
    const nextUnit = get("next-unit");
    const player = new Audio();
    player.preload = "none";

    let storageUnavailable = false;
    let state = readState();
    let current;
    let revealed = false;

    function readState() {
        try {
            const saved = JSON.parse(localStorage.getItem(key));
            const progress = Object.create(null);
            for (const word of words) {
                const record = saved?.progress?.[word.id];
                if (
                    Number.isFinite(record?.due) &&
                    Number.isFinite(record?.delay) &&
                    record.delay > 0
                ) {
                    progress[word.id] = record;
                }
            }
            const unit = allUnits.includes(saved?.unit) ? saved.unit : allUnits[0];
            return { unit, review: saved?.review === true, progress };
        } catch {
            storageUnavailable = true;
            return { unit: allUnits[0], review: false, progress: Object.create(null) };
        }
    }

    function saveState() {
        try {
            localStorage.setItem(key, JSON.stringify(state));
        } catch {
            storageUnavailable = true;
            announcement.textContent = "浏览器无法保存进度，关闭页面后本次记录会丢失。";
        }
    }

    const unitName = unit => `Unit ${String(unit).padStart(2, "0")}`;
    const duration = delay =>
        delay >= review.day ? `${delay / review.day} 天` : `${delay / review.minute} 分钟`;
    const nextDate = new Intl.DateTimeFormat("zh-CN", {
        month: "numeric",
        day: "numeric",
        hour: "2-digit",
        minute: "2-digit",
        hourCycle: "h23",
    });

    function buildUnits(container) {
        return allUnits.map(unit => {
            const button = document.createElement("button");
            button.type = "button";
            button.className = "unit-button";
            button.textContent = String(unit).padStart(2, "0");
            button.addEventListener("click", () => {
                if (dialog.open) dialog.close();
                switchScope(unit, false);
            });
            container.append(button);
            return button;
        });
    }

    const unitButtons = buildUnits(get("unit-grid"));
    const dialogButtons = buildUnits(get("dialog-grid"));
    get("deck-total").textContent = `${allUnits.length} 个单元 · ${words.length} 个词`;

    function renderSummary(now) {
        const scope = state.review ? null : state.unit;
        const summary = review.summarize(words, state.progress, scope, now);
        const all = scope === null ? summary : review.summarize(words, state.progress, null, now);
        const title = get("scope-title");
        title.textContent = scope === null ? "到期复习" : unitName(scope);
        title.lang = scope === null ? "zh-CN" : "en-GB";
        get("review-count").textContent = all.due;
        reviewMode.setAttribute("aria-pressed", state.review);
        get("scope-counts").textContent =
            scope === null
                ? `待复习 ${summary.due} 个 · 已学 ${summary.learned} / ${summary.total}`
                : `已学 ${summary.learned} / ${summary.total} · 待复习 ${summary.due} 个`;
        const progress = get("scope-progress");
        progress.max = summary.total;
        progress.value = summary.learned;
        progress.setAttribute("aria-label", scope === null ? "全部词汇学习进度" : "单元学习进度");

        const totals = new Map(allUnits.map(unit => [unit, { learned: 0, total: 0 }]));
        for (const word of words) {
            const total = totals.get(word.unit);
            total.total++;
            if (state.progress[word.id]) total.learned++;
        }
        allUnits.forEach((unit, index) => {
            const { learned, total } = totals.get(unit);
            for (const button of [unitButtons[index], dialogButtons[index]]) {
                button.setAttribute("aria-pressed", unit === scope);
                button.setAttribute("aria-label", `${unitName(unit)}，已学 ${learned} / ${total}`);
                button.dataset.progress =
                    learned === total ? "finished" : learned ? "started" : "new";
            }
        });
        return summary;
    }

    function stopAudio() {
        player.pause();
        player.removeAttribute("src");
        player.load();
        play.classList.remove("playing");
        play.setAttribute("aria-label", "播放英音");
    }

    function showAnswer(value) {
        revealed = value;
        meaning.hidden = !value;
        reveal.hidden = value;
        reveal.setAttribute("aria-expanded", value);
        ratings.hidden = !value;
        if (!value) return;
        const intervals = review.intervals(state.progress[current.id]);
        for (const button of ratingButtons) {
            button.querySelector("small").textContent = duration(intervals[button.dataset.rating]);
        }
    }

    function advance({ focus = false, reset = false } = {}) {
        const now = Date.now();
        const scope = state.review ? null : state.unit;
        const summary = renderSummary(now);
        const record = current && state.progress[current.id];
        const stillAvailable = record ? record.due <= now : scope !== null;
        if (!reset && current && stillAvailable && (scope === null || current.unit === scope))
            return;
        const next = review.selectWord(words, state.progress, scope, now);
        stopAudio();
        current = next;
        wordCard.hidden = !current;
        get("study-actions").hidden = !current;
        complete.hidden = !!current;
        showAnswer(false);
        if (current) {
            wordNode.textContent = current.word;
            get("ipa").textContent = current.ipa;
            wordUnit.textContent = unitName(current.unit);
            wordUnit.hidden = !state.review;
            wordCard.dataset.tone = tones.get(current.id);
            meaning.textContent = current.meaning;
            if (focus) wordNode.focus({ preventScroll: true });
            return;
        }
        const heading = get("complete-title");
        heading.textContent = state.review ? "目前没有到期的单词" : "本单元学完了";
        get("complete-detail").textContent = Number.isFinite(summary.next)
            ? `下次复习时间为 ${nextDate.format(summary.next)}。`
            : "学过的单词到期后会出现在这里。";
        nextUnit.textContent = state.review
            ? "返回单元学习"
            : state.unit < allUnits.at(-1)
              ? "学习下一单元"
              : "选择其他单元";
        if (focus) heading.focus({ preventScroll: true });
    }

    function switchScope(unit, isReview) {
        state.unit = unit;
        state.review = isReview;
        announcement.textContent = "";
        saveState();
        advance({ focus: true, reset: true });
    }

    function openUnits() {
        dialog.showModal();
        dialogButtons[allUnits.indexOf(state.unit)].focus();
    }

    function revealAnswer() {
        if (!current || revealed) return;
        showAnswer(true);
        ratingButtons[0].focus({ preventScroll: true });
    }

    function grade(rating) {
        if (!revealed || !current) return;
        const now = Date.now();
        if (!storageUnavailable) state.progress = readState().progress;
        const record = state.progress[current.id];
        if (record?.due > now) {
            advance({ focus: true });
            return;
        }
        const updated = review.rate(record, rating, now);
        state.progress[current.id] = updated;
        announcement.textContent = `${current.word} · ${duration(updated.delay)}后复习`;
        saveState();
        advance({ focus: true });
    }

    async function playWord() {
        if (!current) return;
        const id = current.id;
        if (!player.paused) {
            player.pause();
            return;
        }
        if (!player.getAttribute("src")) player.src = `./audio/${current.audio}`;
        player.currentTime = 0;
        try {
            await player.play();
        } catch (error) {
            if (current?.id === id && error.name !== "AbortError")
                announcement.textContent = "暂时无法播放这段发音。";
        }
    }

    player.addEventListener("playing", () => {
        play.classList.add("playing");
        play.setAttribute("aria-label", "停止播放英音");
    });
    for (const event of ["pause", "ended"]) {
        player.addEventListener(event, () => {
            play.classList.remove("playing");
            play.setAttribute("aria-label", "播放英音");
        });
    }
    play.addEventListener("click", playWord);
    get("open-units").addEventListener("click", openUnits);
    reviewMode.addEventListener("click", () => switchScope(state.unit, !state.review));
    reveal.addEventListener("click", revealAnswer);
    nextUnit.addEventListener("click", () => {
        if (state.review) switchScope(state.unit, false);
        else if (state.unit < allUnits.at(-1)) switchScope(state.unit + 1, false);
        else openUnits();
    });
    for (const button of ratingButtons)
        button.addEventListener("click", () => grade(button.dataset.rating));

    document.addEventListener("keydown", event => {
        if (
            event.repeat ||
            event.ctrlKey ||
            event.altKey ||
            event.metaKey ||
            dialog.open ||
            !current
        )
            return;
        if (!revealed && event.key === "Enter" && !event.target.closest("button, a")) {
            event.preventDefault();
            revealAnswer();
        } else if (revealed && /^[1-4]$/.test(event.key)) {
            event.preventDefault();
            grade(ratingButtons[Number(event.key) - 1].dataset.rating);
        }
    });

    window.addEventListener("storage", event => {
        if (event.key !== key) return;
        state.progress = readState().progress;
        advance();
    });
    document.addEventListener("visibilitychange", () => {
        if (document.visibilityState === "visible") advance();
    });
    setInterval(() => advance(), 30_000);
    advance();
    if (storageUnavailable) announcement.textContent = "浏览器无法读取已保存的进度。";

    if (
        window.isSecureContext &&
        ["http:", "https:"].includes(location.protocol) &&
        "serviceWorker" in navigator
    ) {
        navigator.serviceWorker.register("./sw.js").catch(() => {});
    }
})();
