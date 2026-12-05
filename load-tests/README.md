# Load test Will of the Void con k6

Misura quante richieste al secondo regge il backend prima di violare le soglie, su due scenari:

- `register`: solo registrazioni (caso peggiore: BCrypt + transazione lunga).
- `realistic`: utenti pre-registrati in `setup()`; ogni iterazione fa login → profile → decks → accettazione
  sfide ricevute → opponents → battaglia QUICK → risultato.

Backend, PostgreSQL e k6 girano sulla stessa macchina: tutti i valori assoluti valgono per quella macchina.

## Struttura

```
load-tests/
├── k6/
│   ├── Dockerfile
│   └── wotv-load-test.js     # script k6
├── results/                  # una sottocartella per run (montata nel container come /results)
├── docker-compose.k6.yml
├── run-k6.ps1                # lancia un run: profili di risorse, CPU, commit, log
└── README.md
```

## Prerequisiti

Backend in esecuzione e raggiungibile da k6:

```powershell
# dalla cartella del backend
docker compose --profile app up -d
```

Il backend risponde su `http://localhost:8080`; dal container k6 è `http://host.docker.internal:8080`.

## Esecuzione

Il modo consigliato è `run-k6.ps1`: azzera e imposta esplicitamente tutte le variabili d'ambiente (utile nei
terminali di Cline/Copilot, che le ereditano), crea la cartella dei risultati, campiona la CPU dei container
ogni 5 s e conta le `StaleObjectStateException` nei log del backend.

```powershell
cd load-tests

# controllo rapido con pochi utenti
.\run-k6.ps1 -Scenario realistic -Pool 5 -Levels 30 -Plateau 30 -Defense 0 -Label check

# un livello, plateau lungo, senza abort (dati per il report)
.\run-k6.ps1 -Scenario realistic -Levels 100 -Plateau 180 -Defense 1 -Abort 0 -Label L100-r1
.\run-k6.ps1 -Scenario register  -Levels 100 -Plateau 180 -Abort 0 -Label L100-r1
```

Senza lo script, la cartella dei risultati **va creata a mano prima del run** (k6 non la crea) e va passata con
`RUN_DIR`:

```powershell
New-Item -ItemType Directory -Force results\2026-12-04-realistic-prova | Out-Null
$env:SCENARIO='realistic'; $env:LEVELS='80,90,100'; $env:PLATEAU='60'; $env:DEFENSE='0'; $env:RUN_DIR='2026-12-04-realistic-prova'
docker compose -f docker-compose.k6.yml up --build --exit-code-from k6
```

Se la cartella non esiste, la tabella compare comunque in console ma i file non vengono scritti.

### Variabili

| Variabile | Default | Significato |
|---|---|---|
| `SCENARIO` | `realistic` | `register` o `realistic` |
| `LEVELS` | livelli di default | iterazioni/s per gradino, es. `80,90,100,110` (prima di `RATE_SCALE`) |
| `PLATEAU` | `30` | secondi di ogni plateau (prima di ogni plateau c'è una rampa di 20 s) |
| `RATE_UNIT` | `1` | secondi a cui si riferiscono i `LEVELS`. `10` con `LEVELS=5,10` significa 0,5 e 1 iterazioni/s: serve quando il backend è così limitato da reggere circa 1 iterazione/s |
| `SETUP_TIMEOUT` | `300s` | tempo concesso a `setup()`; con un backend molto limitato la pre-registrazione è lenta (BCrypt), alzalo o riduci `POOL` |
| `POOL` | `300` | utenti registrati in `setup()` (solo `realistic`) |
| `RATE_SCALE` | `1` | moltiplicatore dei livelli |
| `DEFENSE` | `0` | `1`: `setup()` imposta il defense deck di ogni utente del pool, quindi gli attacchi diventano `PLAYED`. `0`: gli attacchi creano sfide `PENDING` che lo script accetta |
| `ABORT` | `1` | `1`: il run si ferma alla prima soglia violata. `0`: percorre tutti i livelli |
| `RUN_LABEL` | vuoto | suffisso della cartella; usarne uno diverso a ogni run |
| `RUN_DIR` | `<data UTC>-<scenario>[-<label>]` | nome completo della cartella (lo imposta `run-k6.ps1`) |
| `BASE_URL` | `http://host.docker.internal:8080` | indirizzo del backend |

## Profili di risorse (limitare CPU e RAM del backend)

`run-k6.ps1 -Profile ...` limita il container del backend a delle costanti, definite in cima allo script. I valori
sono i piani di calcolo di Render (documentazione consultata il 04/12/2026):

| Profilo | CPU | RAM | Piano Render |
|---|---|---|---|
| `none` (default) | non tocca nulla | | |
| `unlimited` | nessun limite | | |
| `render-free` | 0,1 | 512 MB | web service `free` |
| `render-starter` | 0,5 | 512 MB | `0.5c-512mb` |
| `render-standard` | 1 | 2 GB | `1c-2g` |

Il database di produzione è su **Neon (piano free)**, non su Render. Neon free non ha una dimensione fissa: la compute
parte da 0,25 CU (0,25 vCPU, 1 GB) e scala fino a 2 CU (2 vCPU, circa 8 GB) sotto carico, e si spegne dopo 5 minuti
di inattività. Per il Postgres **locale** `-PostgresProfile` offre quindi due estremi: `neon-min` (0,25 CPU / 1 GB),
`neon-max` (2 CPU), più `unlimited` per togliere i limiti. Di default (`none`) non viene toccato. Con il backend a
0,1 CPU il database non è il collo di bottiglia (il costo è quasi tutto BCrypt), quindi la scelta incide poco.

I limiti sono applicati con `docker update` e il container viene **riavviato**: la JVM legge CPU e memoria solo
all'avvio (dimensione dell'heap, scelta del GC, numero di thread). Dopo il riavvio lo script aspetta che il backend
risponda (fino a `-StartupTimeoutSeconds`, 600 s: con 0,1 CPU l'avvio dura minuti). I limiti realmente attivi, letti
da Docker, finiscono in `meta.txt`. Per tornare alla situazione normale senza lanciare un altro test:

```powershell
docker compose --profile app up -d --no-build --force-recreate postgresdb backend
```

In alternativa, ricrea i container dai rispettivi compose.

```powershell
.\run-k6.ps1 -Profile render-free -RateUnit 10 -Levels 2,4,6,8,10,12 -Plateau 180 -Defense 1 -Abort 0 -Label free-r1
```

Livelli: con 0,1 CPU i livelli di default falliscono tutti. Dal costo misurato nel controllo rapido (circa 95 ms di CPU
per iterazione, da 4 campioni, quindi una stima) il massimo teorico è intorno a 1 iterazione/s: i livelli sopra
sono 0,2-1,2 iter/s. Mantieni plateau lunghi (180 s o più), perché a questi rate hai pochi campioni e il p99 è fragile.

Cose da sapere:

- **Memoria.** Senza limiti il backend occupava già circa 660-700 MiB nel controllo rapido, più dei 512 MB del piano.
  Con il limite, la JVM usa i parametri di heap che ha l'immagine (`-Xmx`, `MaxRAMPercentage`): per un confronto
  onesto devono essere gli stessi che usa Render. `events.txt` riporta `oom_killed` e i riavvii: se `oom_killed=true`
  il run non è valido.
- **Il limite CPU di Docker non è identico a quello di Render.** Docker applica una quota rigida (CFS) che introduce
  pause di latenza; Render condivide una CPU. È un'approssimazione del piano, non una replica.
- **Non è simulato in locale:** spegnimento e cold start del piano free dopo inattività, latenza di rete tra backend
  e Neon, latenza tra client e server, e il fatto che k6 e Postgres siano sulla stessa macchina (k6 non è limitato).
- **Warm-up.** Con 0,1 CPU il JIT impiega molto: scarta un primo run breve (o ripeti il run) prima di quelli da
  riportare, e dichiaralo.

## Test contro il deploy reale (Render + Neon)

Il test locale non vede la **latenza di rete** tra backend e database: in produzione ogni query fa un viaggio verso
Neon, quindi ogni transazione tiene occupata più a lungo una delle 10 connessioni Hikari, e il pool può diventare il
limite prima della CPU. Per validare il modello locale, fai un run breve contro l'URL pubblico:

```powershell
.\run-k6.ps1 -BaseUrl https://<il-tuo-servizio>.onrender.com -Scenario realistic -Pool 60 -RateUnit 10 `
  -Levels 4,6,8,10 -Plateau 180 -Defense 1 -Abort 1 -SetupTimeout 900s -Label deploy-r1
```

Il confronto più utile per il report: **prevedi** la capacità con il profilo `render-free` in locale, poi **misurala**
sul deploy e commenta la differenza (rete, cold start, CPU condivisa).

Attenzioni:

- **Non usare il database di produzione.** I run creano utenti `k6_` e riempiono lo storage. Crea un progetto (o un
  branch) Neon dedicato ai test e punta lì una copia del backend, oppure usa un servizio Render separato. Se il piano
  lo permette, un progetto a parte ha anche le proprie ore di compute.
- **Quote di Neon free.** Il piano include 100 CU-ore di compute al mese e 5 GB di egress per progetto; raggiunto un
  limite mensile la compute viene sospesa fino al mese dopo. Un run su un progetto di produzione potrebbe quindi
  spegnere l'app. Controlla i valori correnti nella console di Neon.
- **Cold start.** Dopo inattività il servizio Render free e la compute di Neon (5 minuti) si risvegliano: manda qualche
  richiesta a mano prima di misurare, o scarta il primo run.
- **La latenza include internet** (k6 gira sul tuo PC): misura la latenza di base con una richiesta leggera e
  dichiarala.
- **Non c'è CPU di Render nei dati locali.** `cpu.csv` conterrà solo k6; la CPU del servizio si legge dalle metriche
  della dashboard di Render.
- **`setup()` è lento a 0,1 CPU**: ogni registrazione e ogni login costano BCrypt, circa un secondo l'uno; usa un
  `POOL` piccolo e `-SetupTimeout` alto. Un pool piccolo limita anche le battaglie (vedi sopra).
- Controlla i termini d'uso di Render e Neon sui test di carico prima di lanciarli.

## Come viene misurato

Ogni richiesta è marcata con `level` (iterazioni/s del gradino) e `phase` (`ramp` o `plateau`). Il riepilogo finale
usa **solo il plateau**, una riga per livello: la rampa non sporca le percentili.

Un livello è **sostenuto** se, nel plateau, valgono tutte:

- errori HTTP < 1%
- p95 < 2000 ms
- iterazioni avviate ≥ 97% del target (se k6 non riesce a partire in orario, il sistema o il generatore sono saturi)

Il **breakpoint** è il primo livello che viola un criterio; la **capacità sostenuta** è l'ultimo che li rispetta.
Le soglie globali (`http_req_failed`, `http_req_duration`) restano con `abortOnFail` quando `ABORT=1`.

Per il report usa **req/s, p95/p99 ed errori**, non i VU (con `ramping-arrival-rate` i VU sono una conseguenza
della latenza, non un parametro del carico).

## Output

In `results/<data>-<scenario>[-<label>]/`:

| File | Contenuto |
|---|---|
| `summary.csv` | una riga per livello: `level_target_iter_s`, `achieved_iter_s`, `achieved_pct`, `req_s`, `requests`, `error_pct`, `p50_ms`, `p95_ms`, `p99_ms`, `dropped_iterations_run`, `sustained`, `plateau_start_utc`, `plateau_end_utc`, e i contatori `battles_*` (solo `realistic`) |
| `endpoints.csv` | una riga per livello ed endpoint: richieste, errori %, p50/p95/p99 |
| `run.txt` | configurazione, criteri, ultimo livello sostenuto, primo violato, esito delle soglie, finestre dei plateau |
| `raw-summary.json` | riepilogo completo di k6, solo per ricalcolare qualcosa (si può non consegnare) |
| `cpu.csv` | `run-k6.ps1`: campioni di CPU % e memoria per container, timestamp UTC |
| `meta.txt`, `events.txt` | `run-k6.ps1`: commit, CPU di Docker, righe `StaleObjectStateException`, exit code di k6 |

La CPU media nel plateau si calcola da `cpu.csv` filtrando tra `plateau_start_utc` e `plateau_end_utc` (stesso fuso,
UTC). Il costo di CPU per operazione è CPU totale usata (in core, `%/100`) ÷ `req_s`.

## Trovare il breakpoint

1. Giro grossolano a gradini, plateau da 60 s: `-Levels 40,60,80,100,120 -Abort 0`.
2. Dal primo livello con `sustained=no`, zoom stretto: `-Levels 90,95,100,105,110`.
3. Sul livello critico, plateau lungo (`-Plateau 180`) e **3 ripetizioni** (`-Label L100-r1`, `r2`, `r3`). Riporta la variabilità.
4. Per vedere il ginocchio, disegna p95 contro `req_s` dalle righe di `summary.csv`.

Esperimento sull'hardware: ripeti la ricerca limitando le CPU di Docker (3, 6, 12) e confronta le capacità.

## Cose da sapere

- **`ABORT=1` lascia l'ultimo livello parziale**: il run si ferma a metà plateau, quindi `achieved_pct` e `req_s`
  di quella riga sono sottostimati. Per dati puliti usa `ABORT=0` o un run per livello.
- **`dropped_iterations` è del run intero** (rampa compresa), non del livello: k6 non lo associa ai tag. Per
  livello guarda `achieved_pct`. Per un valore pulito, un run per livello.
- `req_s` = richieste delle iterazioni avviate nel plateau ÷ secondi di plateau: ai bordi è un'approssimazione.
- Se `LEVELS` contiene due volte lo stesso valore, le righe di quel livello si fondono.
- **`DEFENSE=1`**: `PUT /api/v1/users/me/decks/{id}/defense` è inviato senza body (assunzione da verificare sul
  backend). Se non è accettato, `setup()` si ferma subito stampando status e body. Dopo un controllo con pochi
  utenti, `battles_played` deve essere > 0.
- Ogni run registra `POOL` nuovi utenti `k6_xxxxxx` e non li cancella. Pulizia periodica del DB di sviluppo,
  con `starts_with(username, 'k6_')` (l'underscore in un `LIKE` è un jolly) e controllando le tabelle collegate.
- Il login non richiede la verifica email; la mail esiste solo nel log del backend.
- Il pool è piccolo rispetto alla tabella `player` reale: il costo di `ORDER BY random()` in
  `findQuickCandidates` non emerge con pochi giocatori.
- Il backend risponde a un POST di sfida con `409 BATTLE_ALREADY_PENDING` quando serve: non è un errore
  (`battles_conflict_pending`).

## Limiti da dichiarare nel report

Tutto sulla stessa macchina (k6, backend e Postgres si contendono la CPU), database di sviluppo, email solo nel log,
hardware specifico, strength di BCrypt di produzione. Il costo di CPU per operazione è la grandezza che si trasferisce
ad altro hardware; il valore assoluto del breakpoint no.