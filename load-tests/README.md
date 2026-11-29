# Load test Will of the Void con k6

Simula il flusso di un giocatore reale dal frontend:
registrazione → login → lettura mazzi/profilo → battaglia QUICK (sfida) → risultato → logout.

## Struttura

```
load-tests/
├── k6/
│   ├── Dockerfile
│   └── wotv-load-test.js   # script k6
└── docker-compose.k6.yml    # orchestrazione k6 in Docker
```

## Prerequisiti

Il backend deve essere in esecuzione e raggiungibile da k6:

```bash
# Dalla cartella del backend
docker compose --profile app up -d
```

Il backend espone l'API su `http://localhost:8080` (vedi `.env`, `SPRING_LOCAL_PORT=8080`).

## Esecuzione del load test

### Opzione A: Backend su localhost dell'host (Docker Desktop Windows)
Questo è il caso più comune se lanci il backend con `docker compose` sulla stessa macchina:

```bash
cd load-tests
docker compose -f docker-compose.k6.yml up --build
```

k6 punterà a `http://host.docker.internal:8080` (gateway verso l'host Windows).

### Opzione B: Backend e k6 nello stesso network Docker
Se preferisci che k6 raggiunga il backend tramite il nome servizio Docker, aggiungi al `compose.yaml` del backend il servizio k6 (o esegui entrambi nello stesso network). Nel `docker-compose.k6.yml` cambia la variabile:

```yaml
environment:
  - BASE_URL=http://backend:8080
```

## Personalizzare il test

Apri `k6/wotv-load-test.js` e modifica:

- `options.vus` e `options.duration` per cambiare il carico (es. `vus: 50`, `duration: '5m'`).
- `BASE_URL` via variabile d'ambiente:
  ```bash
  docker compose -f docker-compose.k6.yml up -e BASE_URL=http://backend:8080
  ```

### ⚠️ Limite di concorrenza sulle registrazioni

Il backend gestisce correttamente fino a **8 VUs simultanei** sulle registrazioni. Con 10 o più VUs che si registrano contemporaneamente, molte richieste falliscono con `400 VALIDATION_FAILED` (limite di concorrenza del backend, non dello script k6).

Se hai bisogno di più carico:
- Usa `vus: 8` (o meno) e aumenta `duration` per simulare più utenti nel tempo
- Oppure esegui più istanze di k6 in sequenza

## Interpretazione dei risultati

- **`battle status 201` / `battle returns id`**: passano sempre. La battaglia viene creata.
- **`battle result status 200`**: può saltare se la battaglia è `PENDING` (challenge) invece di `PLAYED`. Questo è comportamento corretto: in QUICK, se l'avversario non ha un defense deck valido, la battaglia diventa una challenge che l'avversario deve accettare (regole `MODE-03`/`MODE-04`). Lo script salta correttamente `/result` in questo caso.
- **`register status 201`**: se fallisce, controlla i log di k6 per vedere il corpo dell'errore del backend.

## Esempio di output

```
errors..............: 0.00%   ✓ 0         ✗ 200
http_req_duration....: avg=312ms med=250ms p(90)=512ms p(95)=780ms
login_duration_ms....: avg=450ms
battle_duration_ms...: avg=620ms
```

## Note

- Ogni VU registra un utente con username/email unici (timestamp + VU + iterazione), quindi
  puoi rieseguire il test sullo stesso database senza conflitti di unicità.
- Il login non richiede la verifica email, quindi il flusso è completo senza dover
  interceptare le email di verifica.
- Per simulare una "sfida FRIEND" (contro un amico specifico) servirebbero due utenti
  collegati da amicizia (`/api/v1/friendship`); lo script attuale usa la battaglia QUICK
  contro un avversario della lista matchmaking, che è l'azione più comune dal frontend.
