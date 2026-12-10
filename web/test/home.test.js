// A Início do site é a do app: o mix do momento (as músicas ouvidas perto desta hora), um mix por
// gênero que a pessoa anda ouvindo (ou "Seu mix"), "Porque você curte", "Seus gêneros".
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { genreGroups, Mixes, momentSongs, partOf } from '../src/core/mixes.js';
import { edit, normalize } from '../src/core/vault.js';

const H = 3_600_000;
// 10 h da manhã, hora local, num dia qualquer.
const now = new Date(2026, 11, 10, 10, 0, 0).getTime();
const play = (i, a, at, g = null) => ({ i, t: `Song ${i}`, a, g, at, l: 200_000, d: 210_000, c: true, k: false, pp: null });

function vault() {
  const plays = [];
  // Manhãs: reggaeton; noites: rock (dias diferentes).
  for (let day = 1; day <= 6; day++) {
    for (let k = 0; k < 4; k++) plays.push(play(`r${k}`, `Reg ${k}`, now - day * 24 * H + k * 600_000, 'Reggaeton'));
    for (let k = 0; k < 4; k++) plays.push(play(`k${k}`, `Rock ${k}`, now - day * 24 * H + 10 * H + k * 600_000, 'Rock'));
  }
  return normalize({ likes: [], plays, lists: [], gen: { c: true, ids: ['pop', 'mpb'], at: now - H } });
}

test('o mix do momento só tem o que se ouve perto desta hora', () => {
  const ids = momentSongs(vault(), now).map((s) => s.videoId);
  assert.deepEqual(ids.sort(), ['r0', 'r1', 'r2', 'r3']);
  assert.equal(partOf(3), 'late');
  assert.equal(partOf(10), 'morning');
  assert.equal(partOf(15), 'afternoon');
  assert.equal(partOf(21), 'evening');
});

test('um mix por gênero que a pessoa anda ouvindo, com as músicas dela desse gênero', () => {
  const groups = genreGroups(vault(), now);
  assert.deepEqual(groups.map((g) => g.name).sort(), ['Reggaeton', 'Rock']);
  const rock = groups.find((g) => g.name === 'Rock');
  assert.deepEqual(rock.songs.map((s) => s.videoId).sort(), ['k0', 'k1', 'k2', 'k3']);
});

test('a Início nas seções do app', () => {
  const m = new Mixes({ api: {}, sync: { data: vault() }, clock: () => now });
  const plan = m.plan();
  assert.ok(!plan.made.some((p) => p.kind === 'moment'), 'menos de 5 músicas nesta hora: sem o do momento');
  const v = vault();
  v.plays.push(play('r4', 'Reg 4', now - 2 * 24 * H, 'Reggaeton'));
  const plan2 = new Mixes({ api: {}, sync: { data: v }, clock: () => now }).plan();
  assert.equal(plan2.made[0].kind, 'moment');
  assert.equal(plan2.made[0].part, 'morning');
  assert.deepEqual(plan2.made.slice(1).map((p) => p.kind), ['foryou', 'foryou']);
  assert.deepEqual(plan2.genres.map((p) => p.id), ['genre:pop', 'genre:mpb']);
  assert.ok(plan2.because.length > 0);
  assert.equal(plan2.discover, true);
});

test('o mix das suas músicas sai mesmo sem o YouTube responder', async () => {
  const v = vault();
  v.plays.push(play('r4', 'Reg 4', now - 2 * 24 * H, 'Reggaeton'));
  const api = { radio: async () => { throw new Error('403'); } };
  const m = new Mixes({ api, sync: { data: v }, clock: () => now });
  const mix = await m.get('moment');
  assert.deepEqual(mix.tracks.map((s) => s.videoId).sort(), ['r0', 'r1', 'r2', 'r3', 'r4']);
  const rock = await m.get('foryou:rock');
  assert.equal(rock.genre, 'Rock');
  assert.equal(rock.tracks.length, 4);
});

test('escolher os gêneros grava no cofre como o app', () => {
  const v = edit.genres(vault(), ['rock', 'rock', 'jazz'], now);
  assert.deepEqual(normalize(v).gen, { c: true, ids: ['rock', 'jazz'], at: now });
});
