/**
 * Will of the Void - Load test con k6
 *
 * Simula il flusso di un giocatore reale dal frontend:
 *   1. Registrazione (POST /api/v1/auth/register)
 *   2. Login (POST /api/v1/auth/login) -> accessToken + refreshToken
 *   3. Profilo corrente (GET /api/v1/users/me)
 *   4. Lista mazzi (GET /api/v1/users/me/decks)
 *   5. Sfida / Battaglia QUICK:
 *        a. GET /api/v1/matchmaking/opponents?mode=QUICK
 *        b. POST /api/v1/matchmaking/opponents/{id}/battle { mode: "QUICK", deckId }
 *        c. Se lo status e' PLAYED (match istantaneo): GET /api/v1/battles/{battleId}/result
 *           Se lo status e' PENDING (challenge): il risultato non e' ancora disponibile
 *              (l'avversario deve accettare, vedi game-modes.md MODE-03/MODE-04)
 *   6. Logout (POST /api/v1/auth/logout)
 *
 * Note importanti sulle battaglie (regole game-modes.md e match.md):
 * - TUTTE le modalita' sono asincrone: il server simula la partita "subito" ma
 *   in background (MODE-01).
 * - In QUICK, se l'avversario non ha un defense deck valido, la battaglia
 *   diventa una challenge PENDING invece di essere giocata all'istante
 *   (MODE-03, MODE-04). In tal caso /battles/{id}/result restituisce errore
 *   finche' l'avversario non accetta.
 *
 * Ogni VU e' indipendente e usa dati unici, quindi le registrazioni
 * non collidono tra esecuzioni.
 *
 * Variabili d'ambiente:
 *   BASE_URL   URL base del backend (default: http://localhost:8080)
 *              In Docker, stesso network: http://backend:8080
 *              Docker Desktop con backend su localhost dell'host:
 *              http://host.docker.internal:8080
 */

import http from 'k6/http';
import { check, sleep } from 'k6';
import { Rate, Trend } from 'k6/metrics';

export const errorRate = new Rate('errors');
export const loginDuration = new Trend('login_duration_ms');
export const battleDuration = new Trend('battle_duration_ms');

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';

// Pausa minima tra richieste per non sovraccaricare il backend sotto carico
const THROTTLE_MS = 300;

export const options = {
  // 8 VUs è il massimo che il backend gestisce in modo stabile sulle registrazioni
  // simultanee (testato con 1, 3, 5, 8 VUs = 100% successo; con 10 VUs molte
  // registrazioni falliscono con VALIDATION_FAILED per limite di concorrenza).
  vus: 8,
  duration: '2m',
  thresholds: {
    http_req_duration: ['p(95) < 2000'],
    errors: ['rate < 0.10'],
  },
};

function randomString(len) {
  const chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789';
  let s = '';
  for (let i = 0; i < len; i++) {
    s += chars.charAt(Math.floor(Math.random() * chars.length));
  }
  return s;
}

/** Helper: estrae il campo 'code' da una risposta di errore JSON, se presente */
function errorCode(response) {
  try {
    const body = JSON.parse(response.body);
    return body.code || body.error || '';
  } catch (e) {
    return '';
  }
}

export default function () {
  const vu = __VU;
  const iter = __ITER;
  // Username max 20 caratteri (limite backend @Size(max=20)).
  // Usiamo randomString invece di Date.now() (13 cifre) per evitare di superare il limite.
  const suffix = randomString(6);

  const username = `k6_${suffix}`;
  const email = `k6_${suffix}@example.com`;
  const password = 'K6Test123!';
  const timezone = 'Europe/Rome';

  // -------------------------------------------------
  // 1. Registrazione
  // -------------------------------------------------
  const regResp = http.post(
    `${BASE_URL}/api/v1/auth/register`,
    JSON.stringify({
      username,
      email,
      password,
      timezone,
    }),
    { headers: { 'Content-Type': 'application/json' } }
  );

  const regOk = check(regResp, {
    'register status 201': (r) => r.status === 201,
    'register returns id': (r) => {
      try { return JSON.parse(r.body).id !== undefined; } catch (e) { return false; }
    },
  });

  if (!regOk) {
    errorRate.add(1);
    console.log(`[VU ${vu}] REGISTER FAILED status=${regResp.status} body=${regResp.body}`);
    sleep(THROTTLE_MS / 1000);
    return;
  }

  sleep(THROTTLE_MS / 1000);

  // -------------------------------------------------
  // 2. Login
  // -------------------------------------------------
  const loginStart = Date.now();
  const loginResp = http.post(
    `${BASE_URL}/api/v1/auth/login`,
    JSON.stringify({ identifier: username, password }),
    { headers: { 'Content-Type': 'application/json' } }
  );

  const loginOk = check(loginResp, {
    'login status 200': (r) => r.status === 200,
    'login returns accessToken': (r) => {
      try { return JSON.parse(r.body).accessToken !== undefined; } catch (e) { return false; }
    },
  });

  loginDuration.add(Date.now() - loginStart);

  if (!loginOk) {
    errorRate.add(1);
    console.log(`[VU ${vu}] LOGIN FAILED status=${loginResp.status} code=${errorCode(loginResp)}`);
    sleep(THROTTLE_MS / 1000);
    return;
  }

  const loginData = JSON.parse(loginResp.body);
  const accessToken = loginData.accessToken;
  const refreshToken = loginData.refreshToken;
  const playerId = loginData.player.id;

  sleep(THROTTLE_MS / 1000);

  // -------------------------------------------------
  // 3. Profilo corrente (utile per defenseDeckId)
  // -------------------------------------------------
  const profileResp = http.get(`${BASE_URL}/api/v1/users/me`, {
    headers: { Authorization: `Bearer ${accessToken}` },
  });
  check(profileResp, { 'profile status 200': (r) => r.status === 200 });

  sleep(THROTTLE_MS / 1000);
  // -------------------------------------------------
  // 4. Lista mazzi del giocatore
  // -------------------------------------------------
  const decksResp = http.get(`${BASE_URL}/api/v1/users/me/decks`, {
    headers: { Authorization: `Bearer ${accessToken}` },
  });
  const decksOk = check(decksResp, { 'decks status 200': (r) => r.status === 200 });

  let deckId = null;
  if (decksOk) {
    try {
      const decks = JSON.parse(decksResp.body);
      const defenseDeck = decks.find((d) => d.isDefenseDeck === true);
      deckId = defenseDeck ? defenseDeck.id : decks[0]?.id ?? null;
    } catch (e) {
      deckId = null;
    }
  }

  if (!deckId) {
    errorRate.add(1);
    console.log(`[VU ${vu}] NO DECK AVAILABLE for player ${playerId}`);
    sleep(THROTTLE_MS / 1000);
    // 6. Logout anche senza battaglia
    http.post(
      `${BASE_URL}/api/v1/auth/logout`,
      JSON.stringify({ refreshToken }),
      {
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${accessToken}`,
        },
      }
    );
    sleep(1 + Math.random() * 2);
    return;
  }

  sleep(THROTTLE_MS / 1000);

  // -------------------------------------------------
  // 5. Sfida / Battaglia QUICK
  // -------------------------------------------------
  const opponentsResp = http.get(
    `${BASE_URL}/api/v1/matchmaking/opponents?mode=QUICK`,
    { headers: { Authorization: `Bearer ${accessToken}` } }
  );
  check(opponentsResp, { 'opponents status 200': (r) => r.status === 200 });

  if (opponentsResp.status === 200) {
    try {
      const opponentsData = JSON.parse(opponentsResp.body);
      const opponents = opponentsData.opponents || [];

      // Scegli il primo avversario non ancora attaccato e senza battaglia collegata
      const available = opponents.find(
        (o) => o.attacked !== true && o.battleId == null
      );

      if (available) {
        const battleStart = Date.now();
        const battleResp = http.post(
          `${BASE_URL}/api/v1/matchmaking/opponents/${available.opponent.id}/battle`,
          JSON.stringify({ mode: 'QUICK', deckId }),
          {
            headers: {
              'Content-Type': 'application/json',
              Authorization: `Bearer ${accessToken}`,
            },
          }
        );
        battleDuration.add(Date.now() - battleStart);

        const battleOk = check(battleResp, {
          'battle status 201': (r) => r.status === 201,
          'battle returns id': (r) => {
            try { return JSON.parse(r.body).id !== undefined; } catch (e) { return false; }
          },
        });

        if (battleOk) {
          const battleData = JSON.parse(battleResp.body);
          const battleId = battleData.id;
          const battleStatus = battleData.status; // 'PLAYED' | 'PENDING' | ...

          console.log(`[VU ${vu}] BATTLE ${battleId} created with status=${battleStatus}`);

          // -------------------------------------------------
          // 5c. Risultato battaglia: solo se PLAYED (istantaneo)
          // -------------------------------------------------
          if (battleStatus === 'PLAYED') {
            // Breve pausa per dare tempo al server di simulare la partita asincrona (MODE-01)
            sleep(1);

            const resultResp = http.get(`${BASE_URL}/api/v1/battles/${battleId}/result`, {
              headers: { Authorization: `Bearer ${accessToken}` },
            });
            check(resultResp, {
              'battle result status 200': (r) => r.status === 200,
              'battle result has outcome': (r) => {
                try { return JSON.parse(r.body).outcome !== undefined; } catch (e) { return false; }
              },
            });
          } else if (battleStatus === 'PENDING') {
            // Challenge: l'avversario deve accettare. Non c' risultato da leggere ora.
            console.log(`[VU ${vu}] BATTLE ${battleId} is PENDING (challenge), skipping /result`);
          } else {
            console.log(`[VU ${vu}] BATTLE ${battleId} unexpected status=${battleStatus}`);
          }
        } else {
          errorRate.add(1);
          console.log(`[VU ${vu}] BATTLE CREATE FAILED status=${battleResp.status} code=${errorCode(battleResp)}`);
        }
      } else {
        // Nessun avversario disponibile nella lista (tutti gi attaccati o lista vuota)
        console.log(`[VU ${vu}] NO AVAILABLE OPPONENT in QUICK list`);
      }
    } catch (e) {
      errorRate.add(1);
      console.log(`[VU ${vu}] BATTLE FLOW EXCEPTION: ${e}`);
    }
  } else {
    errorRate.add(1);
    console.log(`[VU ${vu}] OPPONENTS LIST FAILED status=${opponentsResp.status}`);
  }

  sleep(THROTTLE_MS / 1000);

  // -------------------------------------------------
  // 6. Logout (invalida il refresh token)
  // -------------------------------------------------
  http.post(
    `${BASE_URL}/api/v1/auth/logout`,
    JSON.stringify({ refreshToken }),
    {
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${accessToken}`,
      },
    }
  );

  // Pausa "umana" tra un ciclo e l'altro (1-3 secondi)
  sleep(1 + Math.random() * 2);
}
