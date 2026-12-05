import http from 'k6/http';
import exec from 'k6/execution';
import { check, sleep } from 'k6';
import { Counter } from 'k6/metrics';

// ---------------------------------------------------------------------------
// Usage (via env, passed through docker-compose.k6.yml):
//   SCENARIO=register   -> worst case: only registrations (BCrypt + long transaction)
//   SCENARIO=realistic  -> pre-registered users: login -> profile -> decks -> opponents -> battle -> accept
//   POOL=300            -> users pre-registered in setup() for "realistic"
//   RATE_SCALE=1        -> multiplies every rate stage (use 2, 3... to push higher)
//   LEVELS=60,80,100    -> replaces the default levels (to zoom in on the breaking point)
//   PLATEAU=30          -> seconds of each plateau (use 180 for a long, defensible run at one level)
//   SETUP_TIMEOUT=300s  -> time allowed for setup() (pre-registration is slow on a very limited backend)
//   RATE_UNIT=1         -> seconds that LEVELS refer to. 1: levels are iterations per second.
//                          10: levels are iterations per 10 s (LEVELS=5,10 means 0.5 and 1 per second),
//                          needed when the backend is so limited that it sustains about 1 iteration/s.
//   DEFENSE=0|1         -> 1: setup() sets the defense deck of every pool user, so attacks end as PLAYED.
//                          0 (default): attacks create PENDING challenges that the script then accepts.
//   ABORT=1|0           -> 1 (default): stop the run at the first violated threshold (= breaking point).
//                          0: run every level to the end (use it to collect data for all levels).
//   RUN_LABEL=L100-r1   -> suffix of the results folder (use a different one for every run)
//   RUN_DIR=...         -> full results folder name (overrides <date>-<scenario>[-<label>])
//   RESULTS_DIR=/results-> where the results folders are written (mounted by the compose file)
//
// Every request is tagged with level=<target rate> and phase=ramp|plateau, so the summary
// written at the end (handleSummary) only reports the plateaus, one row per level.
// ---------------------------------------------------------------------------

const BASE_URL = __ENV.BASE_URL || 'http://host.docker.internal:8080';
const SCENARIO = __ENV.SCENARIO || 'realistic';
const POOL = parseInt(__ENV.POOL || '300', 10);
const SCALE = parseFloat(__ENV.RATE_SCALE || '1');
// Optional custom levels, e.g. LEVELS=60,80,100,120 (rate per second, before RATE_SCALE)
const LEVELS = __ENV.LEVELS ? __ENV.LEVELS.split(',').map(Number) : null;
const PLATEAU = parseInt(__ENV.PLATEAU || '30', 10);
const RATE_UNIT = parseFloat(__ENV.RATE_UNIT || '1'); // seconds per rate unit (see header)
const SETUP_TIMEOUT = __ENV.SETUP_TIMEOUT || '300s';
const DEFENSE = (__ENV.DEFENSE || '0') === '1';
const ABORT = (__ENV.ABORT || '1') !== '0';
const RUN_LABEL = __ENV.RUN_LABEL || '';
const RESULTS_DIR = __ENV.RESULTS_DIR || '/results';

const RAMP = 20; // seconds of ramp before every plateau
const DEFAULT_LEVELS = SCENARIO === 'register' ? [2, 5, 10, 20, 40] : [5, 10, 20, 40, 80];
const LEVEL_TARGETS = (LEVELS || DEFAULT_LEVELS).map((rate) => Math.round(rate * SCALE));
const UNIQUE_LEVELS = [...new Set(LEVEL_TARGETS)];

// A level is "sustained" when all of these hold (same criteria as the k6 thresholds).
const MAX_ERROR_PCT = 1;
const MAX_P95_MS = 2000;
const MIN_ACHIEVED_RATIO = 0.97; // started iterations / target iterations (proxy for dropped_iterations)

const JSON_HEADERS = { 'Content-Type': 'application/json' };

// How many battle iterations actually reached the battle request, and why others did not.
// If battles_skipped_no_opponent is high, the realistic test is NOT loading the battle endpoint.
const battlesCreated = new Counter('battles_created');
const battlesSkippedNoOpponent = new Counter('battles_skipped_no_opponent');
const battlesSkippedNoDeck = new Counter('battles_skipped_no_deck');
// Battle outcome: PLAYED = match simulated now, PENDING = challenge (no simulation yet).
const battlesPlayed = new Counter('battles_played');
const battlesPending = new Counter('battles_pending');
// 409 BATTLE_ALREADY_PENDING is a business rule, not a server failure.
const battlesConflict = new Counter('battles_conflict_pending');
// Accept flow: challenges received by a player and accepted by it (the server then simulates the match).
const battlesAccepted = new Counter('battles_accepted');
const battlesAcceptRejected = new Counter('battles_accept_rejected');
const battlesResultOk = new Counter('battles_result_ok');
const BATTLE_COUNTERS = [
  'battles_created', 'battles_skipped_no_opponent', 'battles_skipped_no_deck', 'battles_played',
  'battles_pending', 'battles_conflict_pending', 'battles_accepted', 'battles_accept_rejected',
  'battles_result_ok',
];

// Stages: ramp (RAMP s) + plateau (PLATEAU s) for each level, so every level has stable data.
function stagesFor(levels) {
  const out = [];
  for (const rate of levels) {
    out.push({ duration: `${RAMP}s`, target: Math.round(rate * SCALE) });
    out.push({ duration: `${PLATEAU}s`, target: Math.round(rate * SCALE) });
  }
  return out;
}

const scenarios = {
  register: {
    executor: 'ramping-arrival-rate',
    exec: 'registerOnly',
    startRate: 1,
    timeUnit: `${RATE_UNIT}s`, // rate = registrations per RATE_UNIT seconds
    preAllocatedVUs: 50,
    maxVUs: 500,
    stages: stagesFor(LEVELS || DEFAULT_LEVELS),
  },
  realistic: {
    executor: 'ramping-arrival-rate',
    exec: 'realisticFlow',
    startRate: 1,
    timeUnit: `${RATE_UNIT}s`, // rate = full iterations per RATE_UNIT seconds (each ~5 requests)
    preAllocatedVUs: 100,
    maxVUs: 1000,
    stages: stagesFor(LEVELS || DEFAULT_LEVELS),
  },
};

const ENDPOINTS = SCENARIO === 'register'
  ? ['register']
  : ['login', 'profile', 'decks', 'opponents', 'battle', 'battle_result', 'pending_list', 'accept'];

// Name of the sub-metric that k6 keeps for one level, plateau only (optionally for one endpoint).
// k6 only records a sub-metric if a threshold names it, so the same string is used to declare the
// threshold and to read the value back in handleSummary().
function sm(metric, level, endpoint) {
  return `${metric}{${endpoint ? `name:${endpoint},` : ''}level:${level},phase:plateau}`;
}

// Always-passing thresholds: their only purpose is to make k6 keep these sub-metrics.
const collectors = {};
for (const lvl of UNIQUE_LEVELS) {
  collectors[sm('iterations', lvl)] = ['count>=0'];
  collectors[sm('http_reqs', lvl)] = ['count>=0'];
  collectors[sm('http_req_failed', lvl)] = ['rate>=0'];
  collectors[sm('http_req_duration', lvl)] = ['max>=0'];
  for (const ep of ENDPOINTS) {
    collectors[sm('http_req_duration', lvl, ep)] = ['max>=0'];
    collectors[sm('http_req_failed', lvl, ep)] = ['rate>=0'];
  }
  if (SCENARIO === 'realistic') {
    for (const c of BATTLE_COUNTERS) collectors[sm(c, lvl)] = ['count>=0'];
  }
}

export const options = {
  scenarios: { [SCENARIO]: scenarios[SCENARIO] },
  setupTimeout: SETUP_TIMEOUT,
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
  thresholds: {
    // Stop the test at the first sign of trouble: the abort time = the breaking point.
    http_req_failed: [{ threshold: 'rate<0.01', abortOnFail: ABORT, delayAbortEval: '10s' }],
    http_req_duration: [{ threshold: 'p(95)<2000', abortOnFail: ABORT, delayAbortEval: '10s' }],
    // If k6 cannot start iterations on schedule, the system (or the load generator) is saturated.
    dropped_iterations: [{ threshold: 'count<1', abortOnFail: false }],
    ...collectors,
  },
};

// Tags the VU with the level and phase of the stage it is in. Called once per iteration,
// so every request, check and counter of the iteration carries them.
function markStage() {
  const stageMs = (RAMP + PLATEAU) * 1000;
  const elapsed = Date.now() - exec.scenario.startTime;
  const idx = Math.min(Math.max(Math.floor(elapsed / stageMs), 0), LEVEL_TARGETS.length - 1);
  const within = elapsed - idx * stageMs;
  exec.vu.metrics.tags.level = String(LEVEL_TARGETS[idx]);
  exec.vu.metrics.tags.phase = within >= RAMP * 1000 && within < stageMs ? 'plateau' : 'ramp';
}

const CHARSET = 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789';
function randomString(length) {
  let out = '';
  for (let i = 0; i < length; i++) out += CHARSET.charAt(Math.floor(Math.random() * CHARSET.length));
  return out;
}

function registerBody(suffix) {
  const username = `k6_${suffix}`; // max 20 chars (backend limit)
  return {
    username,
    email: `${username}@example.com`,
    password: 'K6Test123!',
    timezone: 'Europe/Rome',
  };
}

function doRegister(body) {
  return http.post(`${BASE_URL}/api/v1/auth/register`, JSON.stringify(body), {
    headers: JSON_HEADERS,
    tags: { name: 'register' },
  });
}

function doLogin(username, password) {
  return http.post(`${BASE_URL}/api/v1/auth/login`, JSON.stringify({ identifier: username, password }), {
    headers: JSON_HEADERS,
    tags: { name: 'login' },
  });
}

// Per-VU counter, only to avoid flooding the console with the same failure.
let loggedFailures = 0;

let loggedAcceptRejects = 0;
let loggedShape = 0;

// Accept challenges received by this player. Backend (confirmed by reading the code):
//   GET  /api/v1/users/me/battles?status=PENDING -> PageResponse<BattleView>
//   POST /api/v1/battles/{id}/accept {deckId}    -> 200, the match is simulated synchronously
// The history includes both sent and received challenges; only the opponent can accept.
function acceptPending(authHeaders, deckId, username) {
  const resp = http.get(`${BASE_URL}/api/v1/users/me/battles?status=PENDING`, {
    headers: authHeaders,
    tags: { name: 'pending_list' },
  });
  if (!check(resp, { 'pending_list 200': (r) => r.status === 200 })) return;

  let items = [];
  try {
    const page = JSON.parse(resp.body);
    items = Array.isArray(page) ? page
      : Array.isArray(page.items) ? page.items
        : Array.isArray(page.content) ? page.content : [];
    if (!Array.isArray(page) && !Array.isArray(page.items)
        && !Array.isArray(page.content) && loggedShape < 1) {
      loggedShape++;
      console.log(`PENDING LIST SHAPE (no "content" key): ${String(resp.body).slice(0, 300)}`);
    }
  } catch (e) {
    items = [];
  }

  const received = items.filter((b) =>
    b.status === 'PENDING' && b.opponent?.username === username && b.id !== undefined
  );
  for (const b of received.slice(0, 2)) {
    const acc = http.post(`${BASE_URL}/api/v1/battles/${b.id}/accept`, JSON.stringify({ deckId }), {
      headers: authHeaders,
      tags: { name: 'accept' },
      responseCallback: http.expectedStatuses(200, 400, 403, 404, 409),
    });
    if (acc.status !== 200) {
      battlesAcceptRejected.add(1);
      if (loggedAcceptRejects < 2) {
        loggedAcceptRejects++;
        console.log(`ACCEPT REJECTED status=${acc.status} body=${String(acc.body).slice(0, 300)}`);
      }
      continue;
    }
    battlesAccepted.add(1);
    battlesPlayed.add(1);
    const result = http.get(`${BASE_URL}/api/v1/battles/${b.id}/result`, {
      headers: authHeaders,
      tags: { name: 'battle_result' },
    });
    if (check(result, { 'battle_result 200': (r) => r.status === 200 })) battlesResultOk.add(1);
  }
}

function deckIdFromResponse(resp) {
  try {
    const list = JSON.parse(resp.body);
    const defenseDeck = list.find((d) => d.isDefenseDeck === true);
    return defenseDeck ? defenseDeck.id : list[0]?.id ?? null;
  } catch (e) {
    return null;
  }
}

function poolOpponentFromList(resp, usersByName) {
  try {
    const opponents = JSON.parse(resp.body).opponents || [];
    const candidates = opponents.filter((o) =>
      o.attacked !== true && o.battleId == null && usersByName.has(o.opponent.username)
    );
    return candidates.length ? candidates[Math.floor(Math.random() * candidates.length)] : null;
  } catch (e) {
    return null;
  }
}

let loggedSkips = 0;
function describeList(resp, usersByName) {
  try {
    const list = JSON.parse(resp.body);
    const all = list.opponents || [];
    const inPool = all.filter((o) => usersByName.has(o.opponent.username));
    const free = inPool.filter((o) => o.attacked !== true && o.battleId == null);
    return `list=${all.length} in_pool=${inPool.length} unattacked=${free.length} refreshAvailableAt=${list.refreshAvailableAt}`;
  } catch (e) {
    return 'list=unparsable';
  }
}

function acceptChallenge(battleId, recipient) {
  const login = doLogin(recipient.username, recipient.password);
  if (!check(login, { 'login 200': (r) => r.status === 200 })) {
    if (loggedFailures < 2) {
      loggedFailures++;
      console.log(`LOGIN FAILED status=${login.status} error=${login.error} body=${String(login.body).slice(0, 200)}`);
    }
    return;
  }

  const authHeaders = {
    ...JSON_HEADERS,
    Authorization: `Bearer ${login.json('accessToken')}`,
  };
  const decks = http.get(`${BASE_URL}/api/v1/users/me/decks`, {
    headers: authHeaders,
    tags: { name: 'decks' },
  });
  if (!check(decks, { 'decks 200': (r) => r.status === 200 })) return;

  const deckId = deckIdFromResponse(decks);
  if (deckId === null) {
    battlesSkippedNoDeck.add(1);
    return;
  }

  const acc = http.post(`${BASE_URL}/api/v1/battles/${battleId}/accept`, JSON.stringify({ deckId }), {
    headers: authHeaders,
    tags: { name: 'accept' },
    responseCallback: http.expectedStatuses(200, 400, 403, 404, 409),
  });
  if (acc.status !== 200) {
    battlesAcceptRejected.add(1);
    if (loggedAcceptRejects < 2) {
      loggedAcceptRejects++;
      console.log(`ACCEPT REJECTED status=${acc.status} body=${String(acc.body).slice(0, 300)}`);
    }
    return;
  }

  battlesAccepted.add(1);
  battlesPlayed.add(1);
  const result = http.get(`${BASE_URL}/api/v1/battles/${battleId}/result`, {
    headers: authHeaders,
    tags: { name: 'battle_result' },
  });
  if (check(result, { 'battle_result 200': (r) => r.status === 200 })) battlesResultOk.add(1);
}

function doBattleFlow(authHeaders, user, users) {
  const profile = http.get(`${BASE_URL}/api/v1/users/me`, { headers: authHeaders, tags: { name: 'profile' } });
  check(profile, { 'profile 200': (r) => r.status === 200 });

  const decks = http.get(`${BASE_URL}/api/v1/users/me/decks`, { headers: authHeaders, tags: { name: 'decks' } });
  const decksOk = check(decks, { 'decks 200': (r) => r.status === 200 });

  // The deck id must be the one of THIS user (read from the response): a hardcoded id
  // belongs to another user and every battle would be rejected.
  const deckId = decksOk ? deckIdFromResponse(decks) : null;
  if (deckId === null) {
    battlesSkippedNoDeck.add(1);
    return;
  }

  acceptPending(authHeaders, deckId, user.username);

  const opponentsResp = http.get(`${BASE_URL}/api/v1/matchmaking/opponents?mode=QUICK`, {
    headers: authHeaders,
    tags: { name: 'opponents' },
  });
  const oppOk = check(opponentsResp, { 'opponents 200': (r) => r.status === 200 });
  if (!oppOk) return;

  // Only test-pool accounts can be accepted by this script. If the saved random list
  // has none, refresh it when allowed rather than skipping the player for the whole run.
  const usersByName = new Map(users.map((candidate) => [candidate.username, candidate]));
  let available = poolOpponentFromList(opponentsResp, usersByName);
  let refreshStatus = 'not_needed';
  if (!available) {
    refreshStatus = 'not_allowed_yet';
    try {
      const list = JSON.parse(opponentsResp.body);
      if (Date.parse(list.refreshAvailableAt) <= Date.now()) {
        const refreshed = http.post(`${BASE_URL}/api/v1/matchmaking/opponents/refresh`,
          JSON.stringify({ mode: 'QUICK' }), {
            headers: authHeaders,
            tags: { name: 'opponents' },
            responseCallback: http.expectedStatuses(200, 429),
          });
        refreshStatus = String(refreshed.status);
        if (refreshed.status === 200) {
          available = poolOpponentFromList(refreshed, usersByName);
        }
      }
    } catch (e) {
      available = null;
    }
  }
  if (!available) {
    battlesSkippedNoOpponent.add(1);
    if (loggedSkips < 1) { // once per VU: why was nobody attackable?
      loggedSkips++;
      console.log(`NO OPPONENT ${describeList(opponentsResp, usersByName)} refresh=${refreshStatus}`);
    }
    return;
  }

  const battleResp = http.post(
    `${BASE_URL}/api/v1/matchmaking/opponents/${available.opponent.id}/battle`,
    JSON.stringify({ mode: 'QUICK', deckId }),
    {
      headers: authHeaders,
      tags: { name: 'battle' },
      // 409 is an expected application answer: do not count it in http_req_failed.
      responseCallback: http.expectedStatuses(201, 409),
    }
  );
  if (battleResp.status === 409 && String(battleResp.body).includes('BATTLE_ALREADY_PENDING')) {
    battlesConflict.add(1);
    return;
  }
  const battleOk = check(battleResp, { 'battle 201': (r) => r.status === 201 });
  if (!battleOk) {
    if (loggedFailures < 2) {
      loggedFailures++;
      console.log(`BATTLE FAILED status=${battleResp.status} body=${battleResp.body}`);
    }
    return;
  }
  battlesCreated.add(1);

  try {
    const battleData = JSON.parse(battleResp.body);
    if (battleData.status === 'PENDING') battlesPending.add(1);
    if (battleData.status === 'PLAYED') {
      battlesPlayed.add(1);
      sleep(1); // give the server time to simulate the match (MODE-01)
      const resultResp = http.get(`${BASE_URL}/api/v1/battles/${battleData.id}/result`, {
        headers: authHeaders,
        tags: { name: 'battle_result' },
      });
      check(resultResp, { 'battle_result 200': (r) => r.status === 200 });
    }
    if (battleData.status === 'PENDING') {
      const recipient = users.find((candidate) => candidate.username === battleData.opponent?.username);
      if (recipient) acceptChallenge(battleData.id, recipient);
    }
  } catch (e) {
    // ignore parse errors on the battle response
  }
}

// DEFENSE=1: make the starter deck of every pool user its defense deck, so that attacks against
// pool users are simulated immediately (PLAYED) instead of becoming PENDING challenges.
// Endpoint: PUT /api/v1/users/me/decks/{id}/defense, sent WITHOUT a body (assumption: verify it).
// Any non-2xx answer stops the setup with the status and body, so a wrong assumption is loud.
function setDefenseDecks(entries) {
  const BATCH = 10;
  let changed = 0;
  let already = 0;
  for (let i = 0; i < entries.length; i += BATCH) {
    const batch = entries.slice(i, i + BATCH);
    const decks = http.batch(batch.map((e) => ['GET', `${BASE_URL}/api/v1/users/me/decks`, null, {
      headers: { Authorization: `Bearer ${e.token}` },
      tags: { name: 'setup_decks' },
    }]));

    const puts = [];
    const owners = [];
    decks.forEach((r, idx) => {
      const who = batch[idx].username;
      if (r.status !== 200) {
        throw new Error(`setup(): GET decks failed for ${who}, status=${r.status} body=${String(r.body).slice(0, 200)}`);
      }
      const list = JSON.parse(r.body);
      if (list.some((d) => d.isDefenseDeck === true)) {
        already++;
        return;
      }
      const deckId = list[0]?.id;
      if (deckId === undefined) throw new Error(`setup(): ${who} has no deck to use as defense`);
      owners.push(who);
      puts.push(['PUT', `${BASE_URL}/api/v1/users/me/decks/${deckId}/defense`, null, {
        headers: { Authorization: `Bearer ${batch[idx].token}` },
        tags: { name: 'setup_defense' },
      }]);
    });

    if (puts.length === 0) continue;
    http.batch(puts).forEach((r, idx) => {
      if (r.status < 200 || r.status >= 300) {
        throw new Error(
          `setup(): PUT defense failed for ${owners[idx]}, status=${r.status} body=${String(r.body).slice(0, 300)} ` +
          '(if the endpoint needs a request body, change setDefenseDecks)'
        );
      }
      changed++;
    });
  }
  console.log(`setup(): defense deck set for ${changed} users (${already} already had one)`);
}

// Pre-register users once (only for the realistic scenario), in small batches.
export function setup() {
  console.log(
    `CONFIG scenario=${SCENARIO} pool=${POOL} scale=${SCALE} levels=${LEVELS ? LEVELS.join(',') : 'default'} ` +
    `plateau=${PLATEAU}s rate_unit=${RATE_UNIT}s defense=${DEFENSE ? 1 : 0} abort=${ABORT ? 1 : 0} label=${RUN_LABEL || '-'} ` +
    `targets=${JSON.stringify(scenarios[SCENARIO].stages.map((x) => x.target))}`
  );
  if (SCENARIO !== 'realistic') return { users: [], startedAt: Date.now() };

  const users = [];
  const BATCH = 10;
  for (let i = 0; i < POOL; i += BATCH) {
    const bodies = [];
    for (let j = 0; j < BATCH && i + j < POOL; j++) bodies.push(registerBody(randomString(6)));

    const responses = http.batch(
      bodies.map((b) => ['POST', `${BASE_URL}/api/v1/auth/register`, JSON.stringify(b), { headers: JSON_HEADERS, tags: { name: 'setup_register' } }])
    );
    responses.forEach((r, idx) => {
      if (r.status === 201) users.push({ username: bodies[idx].username, password: bodies[idx].password });
    });
  }
  if (users.length === 0) throw new Error('setup(): no user registered, check the register payload');
  console.log(`setup(): ${users.length}/${POOL} users registered`);

  const tokens = [];
  for (let i = 0; i < users.length; i += BATCH) {
    const batch = users.slice(i, i + BATCH);
    const responses = http.batch(
      batch.map((user) => ['POST', `${BASE_URL}/api/v1/auth/login`,
        JSON.stringify({ identifier: user.username, password: user.password }),
        { headers: JSON_HEADERS, tags: { name: 'setup_login' } }])
    );
    responses.forEach((r, idx) => {
      if (r.status !== 200) {
        throw new Error(`setup(): could not activate ${batch[idx].username}, login returned ${r.status}`);
      }
      tokens.push({ username: batch[idx].username, token: r.json('accessToken') });
    });
  }
  console.log(`setup(): ${users.length} users activated for matchmaking`);

  if (DEFENSE) setDefenseDecks(tokens);
  // The scenario starts right after setup(): handleSummary() uses this to date the plateaus.
  return { users, startedAt: Date.now() };
}

// Scenario 1: registrations only (worst case)
export function registerOnly() {
  markStage();
  const res = doRegister(registerBody(randomString(6)));
  check(res, { 'register 201': (r) => r.status === 201 });
}

// Scenario 2: realistic flow with existing users
export function realisticFlow(data) {
  markStage();
  // Round-robin instead of random: every user is used the same number of times, so the
  // opponent lists (a limited budget of attacks per user) are consumed evenly.
  const user = data.users[exec.scenario.iterationInTest % data.users.length];

  const login = doLogin(user.username, user.password);
  const ok = check(login, { 'login 200': (r) => r.status === 200 });
  if (!ok) {
    if (loggedFailures < 2) {
      loggedFailures++;
      console.log(`LOGIN FAILED status=${login.status} error=${login.error} body=${String(login.body).slice(0, 200)}`);
    }
    return;
  }

  const token = login.json('accessToken');
  const authHeaders = { ...JSON_HEADERS, Authorization: `Bearer ${token}` };

  doBattleFlow(authHeaders, user, data.users);
  sleep(0.5);
}

// ---------------------------------------------------------------------------
// Summary: only the plateau of each level, written to <RESULTS_DIR>/<run dir>/
//   summary.csv    one row per level (what goes in the report table / latency-vs-load chart)
//   endpoints.csv  one row per level and endpoint
//   run.txt        configuration, threshold outcome, levels reached
//   raw-summary.json  full k6 summary, only to recompute something if needed
// ---------------------------------------------------------------------------
function metricValue(data, key, stat) {
  const m = data.metrics[key];
  if (!m || !m.values || m.values[stat] === undefined) return null;
  return m.values[stat];
}

function num(v, digits) {
  return v === null || v === undefined || Number.isNaN(v) ? '' : Number(v).toFixed(digits);
}

// Target rate of a level in iterations per second (levels are per RATE_UNIT seconds), without trailing zeros.
function fmtRate(v) {
  return Number.isInteger(v) ? String(v) : Number(v.toFixed(3)).toString();
}

function thresholdOk(m) {
  if (!m || !m.thresholds) return null;
  const outcomes = Object.values(m.thresholds).map((t) => (typeof t === 'boolean' ? !t : t.ok));
  return outcomes.every(Boolean);
}

// UTC window of the plateau of a level, from the end of setup() (= start of the scenario).
function plateauWindow(data, lvl) {
  const startedAt = data.setup_data && data.setup_data.startedAt;
  if (!startedAt) return { from: '', to: '' };
  const idx = LEVEL_TARGETS.indexOf(lvl);
  const from = startedAt + idx * (RAMP + PLATEAU) * 1000 + RAMP * 1000;
  return { from: new Date(from).toISOString(), to: new Date(from + PLATEAU * 1000).toISOString() };
}

function levelRow(data, lvl) {
  const iterations = metricValue(data, sm('iterations', lvl), 'count') || 0;
  const requests = metricValue(data, sm('http_reqs', lvl), 'count') || 0;
  const errRate = metricValue(data, sm('http_req_failed', lvl), 'rate') || 0;
  const row = {
    level: lvl, // tag value, per RATE_UNIT seconds
    rate: lvl / RATE_UNIT, // iterations per second
    reached: iterations > 0,
    iterations,
    achievedIter: iterations / PLATEAU,
    achievedPct: lvl > 0 ? (iterations / PLATEAU / (lvl / RATE_UNIT)) * 100 : null,
    requests,
    reqPerSec: requests / PLATEAU,
    errorPct: errRate * 100,
    p50: metricValue(data, sm('http_req_duration', lvl), 'med'),
    p95: metricValue(data, sm('http_req_duration', lvl), 'p(95)'),
    p99: metricValue(data, sm('http_req_duration', lvl), 'p(99)'),
    battles: {},
    window: plateauWindow(data, lvl),
  };
  row.sustained = row.reached
    && row.errorPct < MAX_ERROR_PCT
    && row.p95 !== null && row.p95 < MAX_P95_MS
    // +1 iteration of slack: at low rates one iteration more or less is several percent
    && (iterations + 1) / (PLATEAU * row.rate) >= MIN_ACHIEVED_RATIO;
  if (SCENARIO === 'realistic') {
    for (const c of BATTLE_COUNTERS) row.battles[c] = metricValue(data, sm(c, lvl), 'count') || 0;
  }
  return row;
}

function endpointRows(data, lvl) {
  const rows = [];
  for (const ep of ENDPOINTS) {
    const failed = data.metrics[sm('http_req_failed', lvl, ep)];
    if (!failed || !failed.values) continue;
    const count = (failed.values.passes || 0) + (failed.values.fails || 0);
    if (count === 0) continue;
    rows.push({
      level: lvl,
      rate: lvl / RATE_UNIT,
      endpoint: ep,
      count,
      errorPct: (failed.values.rate || 0) * 100,
      p50: metricValue(data, sm('http_req_duration', lvl, ep), 'med'),
      p95: metricValue(data, sm('http_req_duration', lvl, ep), 'p(95)'),
      p99: metricValue(data, sm('http_req_duration', lvl, ep), 'p(99)'),
    });
  }
  return rows;
}

export function handleSummary(data) {
  const now = new Date();
  const day = now.toISOString().slice(0, 10); // UTC
  const runDir = __ENV.RUN_DIR || `${day}-${SCENARIO}${RUN_LABEL ? `-${RUN_LABEL}` : ''}`;
  const base = `${RESULTS_DIR}/${runDir}`;

  const rows = UNIQUE_LEVELS.map((lvl) => levelRow(data, lvl));
  const reached = rows.filter((r) => r.reached);
  const dropped = metricValue(data, 'dropped_iterations', 'count') || 0;

  const battleCols = SCENARIO === 'realistic' ? BATTLE_COUNTERS : [];
  const summaryCsv = [
    ['level_target_iter_s', 'achieved_iter_s', 'achieved_pct', 'req_s', 'requests', 'error_pct',
      'p50_ms', 'p95_ms', 'p99_ms', 'dropped_iterations_run', 'sustained', 'plateau_start_utc', 'plateau_end_utc',
      ...battleCols].join(','),
    ...reached.map((r) => [
      fmtRate(r.rate), num(r.achievedIter, 3), num(r.achievedPct, 1), num(r.reqPerSec, 1), r.requests,
      num(r.errorPct, 3), num(r.p50, 1), num(r.p95, 1), num(r.p99, 1), dropped,
      r.sustained ? 'yes' : 'no', r.window.from, r.window.to, ...battleCols.map((c) => r.battles[c]),
    ].join(',')),
  ].join('\n') + '\n';

  const epRowsByLevel = reached.map((r) => endpointRows(data, r.level));
  const endpointsCsv = [
    'level_target_iter_s,endpoint,requests,error_pct,p50_ms,p95_ms,p99_ms',
    ...epRowsByLevel.flat().map((e) => [
      fmtRate(e.rate), e.endpoint, e.count, num(e.errorPct, 3), num(e.p50, 1), num(e.p95, 1), num(e.p99, 1),
    ].join(',')),
  ].join('\n') + '\n';

  const sustained = reached.filter((r) => r.sustained);
  const firstFail = reached.find((r) => !r.sustained);
  const missing = rows.filter((r) => !r.reached).map((r) => fmtRate(r.rate));
  const config =
    `scenario=${SCENARIO} pool=${POOL} scale=${SCALE} levels=${LEVELS ? LEVELS.join(',') : 'default'} ` +
    `plateau=${PLATEAU}s ramp=${RAMP}s rate_unit=${RATE_UNIT}s defense=${DEFENSE ? 1 : 0} abort=${ABORT ? 1 : 0} label=${RUN_LABEL || '-'}`;
  const thr = (name) => {
    const ok = thresholdOk(data.metrics[name]);
    return `${name}: ${ok === null ? 'n/a' : ok ? 'ok' : 'CROSSED'}`;
  };

  const runTxt = [
    `date_utc=${now.toISOString()}`,
    config,
    `criteria: error<${MAX_ERROR_PCT}%, p95<${MAX_P95_MS}ms, started iterations >= ${MIN_ACHIEVED_RATIO * 100}% of target`,
    `last sustained level (iter/s): ${sustained.length ? fmtRate(sustained[sustained.length - 1].rate) : 'none'}`,
    `first level violating the criteria (iter/s): ${firstFail ? fmtRate(firstFail.rate) : 'none'}`,
    `levels without plateau data (run aborted, or setup failed): ${missing.length ? missing.join(',') : 'none'}`,
    `dropped_iterations (whole run, ramp included): ${dropped}`,
    thr('http_req_failed'), thr('http_req_duration'), thr('dropped_iterations'),
    ...reached.map((r) => `plateau level=${fmtRate(r.rate)} from=${r.window.from} to=${r.window.to}`),
    'note: figures are plateau only; req_s = requests of iterations started in the plateau / plateau seconds.',
  ].join('\n') + '\n';

  // Compact console output (replaces the default k6 end-of-test summary).
  const pad = (v, w) => String(v).padStart(w);
  const lines = [
    '', `CONFIG ${config}`, '',
    `${pad('level', 6)} ${pad('iter/s', 8)} ${pad('ach%', 6)} ${pad('req/s', 8)} ${pad('err%', 7)} ` +
    `${pad('p50', 8)} ${pad('p95', 8)} ${pad('p99', 8)}  sustained`,
    ...reached.map((r) =>
      `${pad(fmtRate(r.rate), 6)} ${pad(num(r.achievedIter, 2), 8)} ${pad(num(r.achievedPct, 0), 6)} ` +
      `${pad(num(r.reqPerSec, 1), 8)} ${pad(num(r.errorPct, 2), 7)} ${pad(num(r.p50, 0), 8)} ` +
      `${pad(num(r.p95, 0), 8)} ${pad(num(r.p99, 0), 8)}  ${r.sustained ? 'yes' : 'NO'}`),
    '',
  ];
  if (reached.length) {
    const last = reached[reached.length - 1];
    lines.push(`Endpoints at level ${fmtRate(last.rate)} (full detail in endpoints.csv):`);
    lines.push(`${'endpoint'.padEnd(15)} ${pad('reqs', 8)} ${pad('err%', 7)} ${pad('p95', 8)} ${pad('p99', 8)}`);
    for (const e of epRowsByLevel[epRowsByLevel.length - 1]) {
      lines.push(`${e.endpoint.padEnd(15)} ${pad(e.count, 8)} ${pad(num(e.errorPct, 2), 7)} ` +
        `${pad(num(e.p95, 0), 8)} ${pad(num(e.p99, 0), 8)}`);
    }
    lines.push('');
  }
  lines.push(`last sustained level: ${sustained.length ? fmtRate(sustained[sustained.length - 1].rate) : 'none'}` +
    `   first violating: ${firstFail ? fmtRate(firstFail.rate) : 'none'}` +
    `   dropped_iterations (run): ${dropped}`);
  if (missing.length) lines.push(`levels without plateau data (aborted, or setup failed): ${missing.join(',')}`);
  lines.push(`${thr('http_req_failed')}   ${thr('http_req_duration')}   ${thr('dropped_iterations')}`);
  lines.push(`results written to ${base}/`, '');

  return {
    stdout: lines.join('\n'),
    [`${base}/summary.csv`]: summaryCsv,
    [`${base}/endpoints.csv`]: endpointsCsv,
    [`${base}/run.txt`]: runTxt,
    [`${base}/raw-summary.json`]: JSON.stringify(data),
  };
}