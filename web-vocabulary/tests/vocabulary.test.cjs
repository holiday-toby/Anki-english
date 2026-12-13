const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');

const root = path.resolve(__dirname, '../..');
const site = path.join(root, 'build/outputs/vocabulary-web');
require(path.join(site, 'words.js'));
require('../site/review.js');

const words = globalThis.VOCABULARY;
const review = globalThis.Review;

test('static build keeps all 840 reviewed rows in order and includes their recordings', () => {
  const source = fs.readFileSync(path.join(root, 'tools/starter-deck/vocabulary.tsv'), 'utf8');
  const rows = source.trimEnd().split(/\r?\n/).filter(line => !line.startsWith('#')).map(line => line.split('\t'));
  assert.equal(words.length, 840);
  assert.deepEqual(words.map(word => [word.word, word.meaning, `Unit ${word.unit}`]), rows);
  assert.equal(new Set(words.map(word => word.id)).size, 840);
  assert.equal(new Set(words.map(word => word.audio)).size, 840);
  assert.deepEqual(words.filter(word => word.word.toLowerCase() === 'miss').map(word => [word.word, word.unit]), [['miss', 21], ['Miss', 29]]);
  for (let unit = 1; unit <= 30; unit++) assert.equal(words.filter(word => word.unit === unit).length, 28);
  for (const word of words) {
    assert.ok(word.ipa.startsWith('/'), word.word);
    const audio = fs.readFileSync(path.join(site, 'audio', word.audio));
    assert.equal(audio.toString('ascii', 0, 4), 'RIFF');
    assert.equal(audio.toString('ascii', 8, 12), 'WAVE');
  }
});

test('rating intervals and due order work within a unit and in due-only review', () => {
  const [first, second, third] = words;
  const other = words.find(word => word.unit === 2);
  const now = Date.UTC(2026, 0, 1);
  const progress = Object.create(null);
  assert.equal(review.selectWord(words, progress, 1, now), first);
  assert.equal(review.selectWord(words, progress, null, now), undefined);
  progress[first.id] = review.rate(undefined, 'again', now);
  progress[second.id] = review.rate(undefined, 'good', now);
  progress[other.id] = review.rate(undefined, 'hard', now);
  assert.equal(progress[first.id].due, now + 10 * review.minute);
  assert.equal(progress[second.id].due, now + 3 * review.day);
  assert.equal(progress[other.id].due, now + review.day);
  assert.equal(review.selectWord(words, progress, 1, now), third);
  assert.equal(review.selectWord(words, progress, null, now + 11 * review.minute), first);
  assert.equal(review.selectWord(words, progress, 2, now + review.day), other);
  progress[first.id] = review.rate(progress[first.id], 'easy', now);
  assert.equal(progress[first.id].due, now + 7 * review.day);
  assert.equal(review.intervals(progress[second.id]).good, 6 * review.day);
  assert.deepEqual(review.summarize(words, progress, 1, now), {
    due: 0, learned: 2, total: 28, next: now + 3 * review.day,
  });
});

test('a completed unit waits for a due word', () => {
  const unit = words.filter(word => word.unit === 30);
  const now = Date.UTC(2026, 0, 1);
  const progress = Object.fromEntries(unit.map(word => [word.id, review.rate(undefined, 'good', now)]));
  assert.equal(review.selectWord(words, progress, 30, now), undefined);
  assert.equal(review.selectWord(words, progress, 30, now + 3 * review.day), unit[0]);
  assert.equal(review.summarize(words, progress, null, now + 3 * review.day).due, 28);
});
