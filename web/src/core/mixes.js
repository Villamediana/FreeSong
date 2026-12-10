// Os mixes da Início, feitos do gosto da pessoa (como os do app): "Porque você curte <artista>" (o rádio
// da música dela mais ouvida desse artista), "Descobertas pra você" (dos rádios das favoritas, só o que
// ela ainda não conhece), um mix por gênero escolhido e "Suas mais ouvidas". O id de um mix diz como
// refazê-lo (a página do mix abre direto, mesmo depois de recarregar). Guardados enquanto a aba vive.
import { artistKey, chosenGenres, daily, GENRES, known, topArtists, topSongs, unwanted } from './taste.js';
import { playSong } from './vault.js';

const DAY = 86_400_000;
const decay = (age, halfDays) => 0.5 ** (Math.max(0, age) / (halfDays * DAY));
/** A parte do dia de uma hora (a mesma divisão do app: madrugada, manhã, tarde, noite). */
export const partOf = (hour) => (hour < 6 ? 'late' : hour < 12 ? 'morning' : hour < 18 ? 'afternoon' : 'evening');
/** Quantas horas entre duas horas do relógio (23 h e 1 h estão a 2 h). */
const hours = (a, b) => Math.min(Math.abs(a - b), 24 - Math.abs(a - b));
/** Músicas do mix: as suas e as novas (dos rádios delas), como no app. */
const OWN = 14;
const NEW = 14;
const SEEDS = 3;

/**
 * As suas músicas ouvidas perto desta hora (em qualquer dia, as de agora valendo mais), a mais
 * ouvida primeiro: o "Pra sua manhã" do app (só o que a hora já conhece; nada de outras horas).
 */
export function momentSongs(v, now, n = 40) {
  const hour = new Date(now).getHours();
  const by = new Map();
  for (const p of v.plays) {
    if (p.k) continue;
    const d = hours(new Date(p.at).getHours(), hour);
    if (d > 2) continue;
    const e = by.get(p.i) ?? { score: 0, p };
    e.score += (p.c ? 1 : 0.6) * (1 - d / 3) * decay(now - p.at, 60);
    by.set(p.i, e);
  }
  return withCovers(v, [...by.values()].sort((a, b) => b.score - a.score).slice(0, n).map((e) => playSong(e.p)));
}

/**
 * Os gêneros que a pessoa anda ouvindo (o celular anota o gênero de cada escuta): até três, o mais
 * ouvido nestes dias primeiro, cada um com as músicas dela desse gênero. Como os "Mix <gênero>" do app.
 */
export function genreGroups(v, now, n = 3) {
  const by = new Map();
  for (const p of v.plays) {
    const name = String(p.g ?? '').trim();
    if (!name || p.k) continue;
    const key = name.toLowerCase();
    const g = by.get(key) ?? { key, names: new Map(), heat: 0, songs: new Map() };
    g.names.set(name, (g.names.get(name) ?? 0) + 1);
    const w = (p.c ? 1 : 0.6) * decay(now - p.at, 5);
    g.heat += w;
    const s = g.songs.get(p.i) ?? { score: 0, p };
    s.score += (p.c ? 1 : 0.6) * decay(now - p.at, 30);
    g.songs.set(p.i, s);
    by.set(key, g);
  }
  return [...by.values()]
    .filter((g) => g.songs.size >= 4)
    .sort((a, b) => (b.heat + 0.1 * b.songs.size) - (a.heat + 0.1 * a.songs.size))
    .slice(0, n)
    .map((g) => ({
      key: g.key,
      name: [...g.names.entries()].sort((a, b) => b[1] - a[1])[0][0],
      songs: withCovers(v, [...g.songs.values()].sort((a, b) => b.score - a.score).map((e) => playSong(e.p))),
    }));
}

/** O id de um mix de gênero das suas músicas ("foryou:sertanejo"; "foryou:" = todas as suas). */
const foryouId = (key) => `foryou:${encodeURIComponent(key ?? '')}`;

export class Mixes {
  constructor({ api, sync, clock = () => Date.now() }) {
    Object.assign(this, { api, sync, clock });
    this.cache = new Map(); // id → Promise<{id, kind, title, artist?, tracks, covers}>
  }

  /**
   * O que a Início mostra agora, nas seções do app (sem as músicas: cada mix carrega quando aparece):
   * [made] "Feitos pra você" (o do momento primeiro, depois um por gênero que você anda ouvindo, ou
   * "Seu mix"), [discover] se há gosto pra "Descobertas pra você", [because] "Porque você curte" e
   * [genres] "Seus gêneros" (os escolhidos).
   */
  plan() {
    const v = this.sync.data;
    const now = this.clock();
    const tops = topSongs(v, now, 30);
    const art = coversOf(v);
    // As capas que já se sabem (das músicas do cofre): o cartão nasce com elas, antes da ponte responder.
    const pics = (songs) => collage(songs.map((s) => ({ ...s, cover: art.get(s.videoId) ?? s.cover })));
    const made = [];
    const moment = momentSongs(v, now, 30);
    if (moment.length >= 5) made.push({ id: 'moment', kind: 'moment', part: partOf(new Date(now).getHours()), covers: pics(moment) });
    const groups = genreGroups(v, now);
    for (const g of groups) made.push({ id: foryouId(g.key), kind: 'foryou', genre: g.name, covers: pics(g.songs) });
    if (!groups.length && tops.length >= 3) made.push({ id: foryouId(''), kind: 'foryou', genre: null, covers: pics(tops) });
    const because = [];
    for (const a of topArtists(v, now, 4)) {
      if (a.best) because.push({ id: `because:${a.best.videoId}:${a.name}`, kind: 'because', artist: a.name, covers: pics([a.best, ...tops.filter((s) => artistKey(s.artist) !== artistKey(a.name))]) });
    }
    const genres = chosenGenres(v).map((g) => ({ id: `genre:${g.id}`, kind: 'genre', genre: g, covers: [] }));
    return { made, because, genres, discover: v.likes.length + v.plays.length >= 5 };
  }

  /** As suas [own] (as do dia na frente) e as novas dos rádios das primeiras, alternando. */
  async mine(v, now, own, salt) {
    const skip = unwanted(v);
    // Entre as melhores (o dobro do que entra), um sorteio do dia; na ordem delas (a melhor primeiro).
    const pool = dedupe(own.filter((s) => !skip.has(s.videoId))).slice(0, OWN * 2);
    const drawn = new Set(daily(pool, now, OWN, salt));
    const mineNow = pool.filter((s) => drawn.has(s));
    const seeds = mineNow.slice(0, SEEDS);
    const radios = await Promise.all(seeds.map((s) => this.api.radio(s.videoId).catch(() => ({ tracks: [] }))));
    const mineAll = known(v);
    const fresh = dedupe(radios.flatMap((r) => r.tracks).filter((s) => !skip.has(s.videoId) && !mineAll.has(s.videoId) && !s.video)).slice(0, NEW);
    return interleave(mineNow, fresh);
  }

  get(id) {
    let p = this.cache.get(id);
    if (!p) {
      p = this.make(id);
      this.cache.set(id, p);
      p.catch(() => this.cache.delete(id));
    }
    return p;
  }

  async make(id) {
    const v = this.sync.data;
    const now = this.clock();
    const skip = unwanted(v);
    const clean = (list) => dedupe(list.filter((s) => !skip.has(s.videoId)));
    if (id.startsWith('because:')) {
      const [, videoId, ...name] = id.split(':');
      const artist = name.join(':');
      // Sem a ponte (o YouTube recusando o servidor), o mix sai das músicas da própria pessoa.
      const r = await this.api.radio(videoId).catch(() => ({ tracks: [] }));
      const radio = clean(r.tracks);
      const tracks = radio.length ? radio : clean(withCovers(v, topSongs(v, now, 60)));
      // O artista do mix na frente, os parecidos depois, alternando (não vira uma lista de um só).
      const his = tracks.filter((s) => artistKey(s.artist) === artistKey(artist));
      const others = tracks.filter((s) => artistKey(s.artist) !== artistKey(artist));
      return finish({ id, kind: 'because', artist, tracks: interleave(his, others) });
    }
    if (id === 'discover') {
      const seeds = daily(topSongs(v, now, 20), now, 3, 7);
      const radios = await Promise.all(seeds.map((s) => this.api.radio(s.videoId).catch(() => ({ tracks: [] }))));
      const mine = known(v);
      const fresh = clean(radios.flatMap((r) => r.tracks)).filter((s) => !mine.has(s.videoId) && !s.video);
      // Nenhum rádio respondeu: sem descobertas agora (o cartão some; a página oferece tentar de novo).
      if (!fresh.length) throw new Error('descobertas');
      return finish({ id, kind: 'discover', tracks: daily(fresh, now, 40, 3) });
    }
    if (id.startsWith('genre:')) {
      const g = GENRES.find((x) => x.id === id.slice(6));
      if (!g) throw new Error('gênero');
      const flavours = ['', 'new', 'top', 'best', 'popular'];
      const slot = Math.floor(now / (6 * 3_600_000));
      const q = [g.query, flavours[slot % flavours.length]].filter(Boolean).join(' ');
      const r = await this.api.search(q, 'songs');
      return finish({ id, kind: 'genre', genre: g, tracks: clean(r.items ?? []) });
    }
    if (id === 'moment') {
      return finish({ id, kind: 'moment', part: partOf(new Date(now).getHours()), tracks: await this.mine(v, now, momentSongs(v, now, 40), 11) });
    }
    if (id.startsWith('foryou:')) {
      const key = decodeURIComponent(id.slice(7));
      const g = key ? genreGroups(v, now, 10).find((x) => x.key === key) : null;
      if (key && !g) throw new Error('gênero');
      const own = g ? g.songs : withCovers(v, topSongs(v, now, 60));
      return finish({ id, kind: 'foryou', genre: g?.name ?? null, tracks: await this.mine(v, now, own, 13) });
    }
    if (id === 'top') return finish({ id, kind: 'top', tracks: withCovers(v, topSongs(v, now, 50)) });
    throw new Error('mix');
  }
}

function dedupe(list) {
  const seen = new Set();
  return list.filter((s) => {
    const k = `${String(s.title).toLowerCase()}|${artistKey(s.artist)}`;
    if (seen.has(s.videoId) || seen.has(k)) return false;
    seen.add(s.videoId);
    seen.add(k);
    return true;
  });
}

function interleave(a, b) {
  const out = [];
  for (let i = 0; i < Math.max(a.length, b.length); i++) {
    if (a[i]) out.push(a[i]);
    if (b[i]) out.push(b[i]);
  }
  return dedupe(out);
}

/** As capas que o cofre guarda (das curtidas e das playlists), por música. */
function coversOf(v) {
  const out = new Map();
  for (const l of v.likes) if (l.s.c) out.set(l.s.i, l.s.c);
  for (const l of v.lists) for (const s of l.s) if (s.c && !out.has(s.i)) out.set(s.i, s.c);
  return out;
}

/** [songs] com a capa de verdade quando o cofre a tem (a das escutas é a miniatura do vídeo). */
function withCovers(v, songs) {
  const art = coversOf(v);
  return songs.map((s) => (art.get(s.videoId) ? { ...s, cover: art.get(s.videoId) } : s));
}

/** As capas do cartão: quatro artistas diferentes. */
function finish(mix) {
  return { ...mix, covers: collage(mix.tracks), artists: artistsOf(mix) };
}

function collage(tracks) {
  const covers = [];
  const seen = new Set();
  for (const s of tracks) {
    const k = artistKey(s.artist);
    if (!s.cover || seen.has(k)) continue;
    seen.add(k);
    covers.push(s.cover);
    if (covers.length === 4) break;
  }
  if (covers.length < 4) for (const s of tracks) if (s.cover && !covers.includes(s.cover) && covers.length < 4) covers.push(s.cover);
  return covers;
}

function artistsOf(mix) {
  const artists = [];
  for (const s of mix.tracks) {
    const name = s.artist.split(',')[0].trim();
    if (name && !artists.some((x) => artistKey(x) === artistKey(name)) && artistKey(name) !== artistKey(mix.artist ?? '')) artists.push(name);
    if (artists.length === 3) break;
  }
  return artists;
}
