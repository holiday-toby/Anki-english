"use strict";

// Times are stored as timestamps so a rating is due on any later visit after its interval.
(() => {
    const minute = 60_000;
    const day = 24 * 60 * minute;

    function intervals(previous) {
        const days = (previous?.delay ?? 0) / day;
        return {
            again: 10 * minute,
            hard: Math.max(1, Math.round(days * 1.2)) * day,
            good: Math.max(3, Math.round(days * 2)) * day,
            easy: Math.max(7, Math.round(days * 3)) * day,
        };
    }

    function rate(previous, rating, now) {
        const delay = intervals(previous)[rating];
        return { due: now + delay, delay };
    }

    function selectWord(words, progress, unit, now) {
        let due;
        let unseen;
        for (const word of words) {
            if (unit !== null && word.unit !== unit) continue;
            const record = progress[word.id];
            if (!record) unseen ??= word;
            else if (record.due <= now && (!due || progress[due.id].due > record.due)) due = word;
        }
        return due ?? (unit === null ? undefined : unseen);
    }

    function summarize(words, progress, unit, now) {
        let due = 0;
        let learned = 0;
        let total = 0;
        let next = Infinity;
        for (const word of words) {
            if (unit !== null && word.unit !== unit) continue;
            total++;
            const record = progress[word.id];
            if (!record) continue;
            learned++;
            if (record.due <= now) due++;
            else next = Math.min(next, record.due);
        }
        return { due, learned, total, next };
    }

    globalThis.Review = { day, minute, intervals, rate, selectWord, summarize };
})();
