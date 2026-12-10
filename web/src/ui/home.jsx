// A Início, igual à do app: a saudação, "Suas músicas", "Feitos pra você", "Descobertas pra você",
// "Porque você curte", "Seus gêneros" e o botão de escolher os gêneros.
import { useEffect, useMemo, useState } from 'react';
import { artistKey, GENRES, topSongs } from '../core/taste.js';
import { fromV } from '../core/vault.js';
import { Dialog, Icon, useApp, useWatch } from './kit.jsx';
import { Card, Shelf } from './songs.jsx';

function greeting(t) {
  const h = new Date().getHours();
  return h < 5 ? t('goodNight') : h < 12 ? t('goodMorning') : h < 18 ? t('goodAfternoon') : t('goodNight');
}

/** Um mix na Início: carrega as músicas quando aparece; o cartão abre a página dele. */
function MixCard({ plan }) {
  const app = useApp();
  const [mix, setMix] = useState(null);
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    let live = true;
    setFailed(false);
    app.mixes.get(plan.id).then((m) => { if (live) setMix(m); }, () => { if (live) setFailed(true); });
    return () => { live = false; };
  }, [plan.id]);
  // Um mix que não deu pra fazer agora (o YouTube não respondeu) não fica na Início como um cartão vazio.
  if (failed || (mix && !mix.tracks?.length)) return null;
  const title = app.mixTitle(plan);
  const sub = mix?.artists?.length ? app.t('mixWith', mix.artists.join(', ')) : '';
  const covers = mix?.covers?.length ? mix.covers : plan.covers ?? [];
  return (
    <Card
      item={{ kind: 'mix', id: plan.id, title, subtitle: sub || '\u00a0', covers: covers.length >= 4 ? covers : null, cover: covers[0] }}
      onPlay={mix?.tracks?.length ? () => app.playFrom(mix.tracks, 0, { kind: 'mix', id: plan.id, title }) : undefined}
    />
  );
}

/** "Suas músicas": as curtidas e as das playlists, num aleatório que puxa as que você mais ouve. */
function yourMusic(v, now) {
  const seen = new Set();
  const songs = [];
  for (const l of [...v.likes].sort((a, b) => b.at - a.at)) if (!seen.has(l.s.i)) { seen.add(l.s.i); songs.push(fromV(l.s)); }
  for (const p of v.lists) for (const x of p.s) if (!seen.has(x.i)) { seen.add(x.i); songs.push(fromV(x)); }
  const rank = new Map(topSongs(v, now, 400).map((s, i) => [s.videoId, i]));
  // Um sorteio com peso (Efraimidis): as mais ouvidas tendem a vir antes, todas entram uma vez.
  const keyed = songs.map((s) => {
    const r = rank.get(s.videoId);
    const w = r == null ? 1 : 1 + 4 / (1 + r / 10);
    return [Math.log(1 - Math.random()) / w, s];
  }).sort((a, b) => b[0] - a[0]).map((x) => x[1]);
  // O mesmo artista não toca duas seguidas quando dá pra evitar.
  const out = [];
  const left = keyed;
  while (left.length) {
    const prev = out.length ? artistKey(out[out.length - 1].artist) : null;
    const at = left.slice(0, 6).findIndex((s) => artistKey(s.artist) !== prev);
    out.push(left.splice(at < 0 ? 0 : at, 1)[0]);
  }
  return out;
}

function YourMusicHero({ v }) {
  const app = useApp();
  const p = useWatch(app.player);
  const active = p.source?.kind === 'mine' && !!p.current;
  const playing = active && p.playing;
  const go = () => {
    if (active) return app.player.toggle();
    const list = yourMusic(v, Date.now());
    if (list.length) app.playFrom(list, 0, { kind: 'mine', id: 'mine', title: app.t('yourMusic') });
  };
  return (
    <button type="button" className="hero-mine" onClick={go}>
      <span className="hero-mine-title">{app.t('yourMusic')}</span>
      <span className="hero-mine-play"><Icon name={playing ? 'pause' : 'play'} fill size={22} /></span>
    </button>
  );
}

/** "Descobertas pra você": músicas novas (uma fileira de músicas; tocar uma toca a fileira dali). */
function DiscoverRow() {
  const app = useApp();
  const [mix, setMix] = useState(null);
  useEffect(() => {
    let live = true;
    app.mixes.get('discover').then((m) => { if (live) setMix(m); }, () => {});
    return () => { live = false; };
  }, []);
  const songs = mix?.tracks ?? [];
  if (!songs.length) return null;
  const title = app.t('discoverForYou');
  const play = (i) => app.playFrom(songs, i, { kind: 'mix', id: 'discover', title });
  return (
    <Shelf title={title} sub={app.t('discoverSub')}>
      {songs.slice(0, 20).map((s, i) => <Card key={s.videoId} item={{ ...s, subtitle: s.artist }} onOpen={() => play(i)} onPlay={() => play(i)} />)}
    </Shelf>
  );
}

/** Escolher os gêneros (os mesmos do app; vão pro cofre e o celular vê). */
function GenrePicker({ v, onClose }) {
  const app = useApp();
  const [ids, setIds] = useState(() => new Set(v.gen?.c ? v.gen.ids : []));
  const flip = (id) => setIds((x) => { const n = new Set(x); if (n.has(id)) n.delete(id); else n.add(id); return n; });
  return (
    <Dialog title={app.t('pickTitle')} onClose={onClose}>
      {(leave) => (
        <>
          <p className="dialog-sub">{app.t('pickSub')}</p>
          <div className="chips">
            {GENRES.map((g) => (
              <button key={g.id} type="button" className={`chip${ids.has(g.id) ? ' on' : ''}`} aria-pressed={ids.has(g.id)} onClick={() => flip(g.id)}>{g.label[app.lang] ?? g.label.pt}</button>
            ))}
          </div>
          <div className="dialog-actions">
            <button type="button" className="pill on" onClick={() => { app.pickGenres(GENRES.filter((g) => ids.has(g.id)).map((g) => g.id)); leave(); }}>{app.t('pickContinue')}</button>
          </div>
        </>
      )}
    </Dialog>
  );
}

export function Home() {
  const app = useApp();
  const sync = useWatch(app.sync);
  const v = sync.data;
  const [picking, setPicking] = useState(false);
  const plan = useMemo(() => app.mixes.plan(), [sync.status.synced, v.plays.length, v.likes.length, v.gen?.at]);
  const empty = !v.plays.length && !v.likes.length && !v.lists.some((p) => p.s.length);

  if (empty && sync.status.synced) {
    return (
      <div className="page home home-empty">
        <Icon name="spark" size={44} />
        <h1>{app.t('homeEmptyLine')}</h1>
        <a className="pill on" href="#/search"><Icon name="search" size={17} /> {app.t('homeEmptyAction')}</a>
      </div>
    );
  }
  return (
    <div className="page home">
      <div className="hello">
        <h1>{greeting(app.t)}</h1>
        <YourMusicHero v={v} />
      </div>
      {plan.made.length ? (
        <Shelf title={app.t('madeForYou')}>
          {plan.made.map((p) => <MixCard key={p.id} plan={p} />)}
        </Shelf>
      ) : null}
      {plan.discover ? <DiscoverRow /> : null}
      {plan.because.length ? (
        <Shelf title={app.t('becauseRow')}>
          {plan.because.map((p) => <MixCard key={p.id} plan={p} />)}
        </Shelf>
      ) : null}
      {plan.genres.length ? (
        <Shelf title={app.t('genresRow')}>
          {plan.genres.map((p) => <MixCard key={p.id} plan={p} />)}
        </Shelf>
      ) : null}
      <div className="home-genres">
        <button type="button" className="pill" onClick={() => setPicking(true)}><Icon name="tune" size={17} /> {app.t(v.gen?.c && v.gen.ids.length ? 'editGenres' : 'pickGenres')}</button>
      </div>
      {picking ? <GenrePicker v={v} onClose={() => setPicking(false)} /> : null}
    </div>
  );
}
