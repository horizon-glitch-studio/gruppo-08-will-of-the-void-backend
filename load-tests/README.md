# Will of the Void backend load tests with k6

Measures how many requests per second the backend can sustain before violating thresholds, across two scenarios:

- `register`: registrations only (worst case: BCrypt + long transaction).
- `realistic`: users pre-registered in `setup()`; each iteration performs login → profile → decks → accept received challenges → opponents → QUICK battle → result.

Backend, PostgreSQL and k6 run on the same machine: all absolute values apply to that machine only.

## Structure

```
load-tests/
├── k6/
│   ├── Dockerfile
│   └── wotv-load-test.js     # k6 script
├── results/                  # one subfolder per run (mounted into the container as /results)
├── docker-compose.k6.yml
├── run-k6.ps1                # runs a test: resource profiles, CPU sampling, commit, logs
└── README.md
```

## Execution

The recommended way is `run-k6.ps1`: it clears and explicitly sets all environment variables, creates the results
folder, samples container CPU every 5 s and counts `StaleObjectStateException` in the backend logs.

**Before each run**, recreate the stack so every run starts from an empty database and without limits left by a
previous run. From the backend root (where `compose.yaml` is). **`-v` deletes the database volume**: use it only on
a development database with nothing to keep.

```powershell
docker compose --profile "*" down -v
docker compose --profile app up -d --build
cd load-tests
```

The backend answers on `http://localhost:8080`; from the k6 container it is `http://host.docker.internal:8080`
(`BASE_URL`). Wait until it has started before launching a run.

Then run one of the following, resetting again before the next one (a run takes about 6–7 minutes):

```powershell
# unlimited backend, search for the breakpoint
.\run-k6.ps1 -Profile unlimited -Scenario realistic -Pool 150 -Levels 10,20,40,60,80 -Plateau 40 -Defense 1 -Abort 0 -Label unlimited

# Render free plan emulation (levels are 0.2, 0.4, 0.6, 0.8 iter/s)
.\run-k6.ps1 -Profile render-free -Scenario realistic -Pool 20 -RateUnit 10 -Levels 2,4,6,8 -Plateau 60 -Defense 1 -Abort 0 -SetupTimeout 600s -Label render-free
```

k6 exits with code 99 when a global threshold is crossed. With `-Abort 0` this is expected, because the run goes through
the level that violates the criteria; the verdict per level is in `summary.csv`.

The limits of the `render-free` profile stay on the backend container after the run: see below for how to remove them.

### Variables

| Variable | Default | Meaning |
|---|---|---|
| `SCENARIO` | `realistic` | `register` or `realistic` |
| `LEVELS` | default levels | iterations per second per step, e.g. `80,90,100,110` (before `RATE_SCALE`) |
| `PLATEAU` | `30` | seconds of each plateau (a 20 s ramp precedes every plateau) |
| `RATE_UNIT` | `1` | seconds that `LEVELS` refer to. `10` with `LEVELS=5,10` means 0.5 and 1 iteration per second: useful when the backend is so limited it sustains about 1 iteration/s |
| `SETUP_TIMEOUT` | `300s` | time allowed for `setup()`; on a very limited backend pre-registration is slow (BCrypt), increase it or reduce `POOL` |
| `POOL` | `300` | users pre-registered in `setup()` (`realistic` only) |
| `RATE_SCALE` | `1` | multiplier of all levels |
| `DEFENSE` | `0` | `1`: `setup()` sets the defense deck of every pool user, so attacks become `PLAYED`. `0`: attacks create `PENDING` challenges that the script accepts |
| `ABORT` | `1` | `1`: the run stops at the first violated threshold. `0`: runs all levels to the end |
| `RUN_LABEL` | empty | suffix of the results folder; use a different one for every run |
| `RUN_DIR` | `<UTC date>-<scenario>[-<label>]` | full folder name (set by `run-k6.ps1`) |
| `BASE_URL` | `http://host.docker.internal:8080` | backend address |

## Resource profiles (limiting backend CPU and RAM)

`run-k6.ps1 -Profile ...` limits the backend container to fixed constants, defined at the top of the script. Values
match Render compute plans:

| Profile | CPU | RAM | Render plan |
|---|---|---|---|
| `unlimited` | no limit | no limit | - |
| `render-free` | 0.1 | 512 MB | free |

Limits are applied with `docker update` and the container is **restarted**: the JVM reads CPU and memory limits only
at startup (heap size, GC choice, thread count). After restart the script waits for the backend to answer (up to
`-StartupTimeoutSeconds`, 600 s: with 0.1 CPU startup takes minutes). The limits actually in force, read from Docker,
are written to `meta.txt`. To return to normal without launching another test:

```powershell
docker compose --profile app up -d --no-build --force-recreate postgresdb backend
```

Alternatively, recreate the containers with the reset commands above.

With 0.1 CPU the default levels all fail: use low levels with `-RateUnit 10` (for example `-Levels 2,4,6,8` means
0.2–0.8 iterations per second). At these rates a plateau has few iterations, so longer plateaus give steadier
percentiles.

## How measurements work

Every request is tagged with `level` (target rate of the step) and `phase` (`ramp` or `plateau`). The final summary
uses **only the plateau**, one row per level: the ramp does not pollute percentiles.

A level is **sustained** if, in the plateau, all of the following hold:

- HTTP errors < 1%
- p95 < 2000 ms
- started iterations ≥ 97% of target (if k6 cannot start iterations on time, the system or the load generator is saturated)

The **breakpoint** is the first level that violates a criterion; the **sustained capacity** is the last one that
respects them. Global thresholds (`http_req_failed`, `http_req_duration`) remain with `abortOnFail` when `ABORT=1`.

For the report use **req/s, p95/p99 and errors**, not VU (with `ramping-arrival-rate` VUs are a consequence of
latency, not a load parameter).

## Output

In `results/<date>-<scenario>[-<label>]/`:

| File | Content |
|---|---|
| `summary.csv` | one row per level: `level_target_iter_s`, `achieved_iter_s`, `achieved_pct`, `req_s`, `requests`, `error_pct`, `p50_ms`, `p95_ms`, `p99_ms`, `dropped_iterations_run`, `sustained`, `plateau_start_utc`, `plateau_end_utc`, and `battles_*` counters (`realistic` only) |
| `endpoints.csv` | one row per level and endpoint: requests, error %, p50/p95/p99 |
| `run.txt` | configuration, criteria, last sustained level, first violated level, threshold outcome, plateau windows |
| `raw-summary.json` | full k6 summary, only to recompute something (can be omitted from delivery) |
| `cpu.csv` | `run-k6.ps1`: CPU % and memory samples per container, UTC timestamps |
| `meta.txt`, `events.txt` | `run-k6.ps1`: commit, Docker CPU, `StaleObjectStateException` lines, k6 exit code |

Average CPU in the plateau is calculated from `cpu.csv` filtering between `plateau_start_utc` and
`plateau_end_utc` (same timezone, UTC). CPU cost per operation is total CPU used (in cores, `%/100`) ÷ `req_s`.

A run is not valid if `events.txt` shows `oom_killed=true` (backend killed by the memory limit), if `ABORT=1` left the
last level partial, or if `run.txt` lists levels without plateau data (run aborted or `setup()` failed).

## Finding the breakpoint

1. Coarse sweep at steps, 60 s plateaus: `-Levels 40,60,80,100,120 -Abort 0`.
2. From the first level with `sustained=no`, tight zoom: `-Levels 90,95,100,105,110`.
3. At the critical level, use a long plateau (`-Plateau 180`) and a few repetitions with different labels
   (`-Label L100-r1`, `r2`, `r3`) to see the variability.
4. To see the knee, plot p95 against `req_s` from the rows of `summary.csv`.

### Things to know

- **`ABORT=1` leaves the last level partial:** the run stops mid-plateau, so `achieved_pct` and `req_s` on that row
  are underestimated. For clean data use `ABORT=0` or one run per level.
- **`dropped_iterations` refers to the whole run** (ramp included), not to the level: k6 does not associate it with
  tags. Per level, look at `achieved_pct`. For a clean value, one run per level.
- `req_s` = requests of iterations started in the plateau ÷ plateau seconds: at the edges it is an approximation.
- If `LEVELS` contains the same value twice, rows for that level merge.
- **`DEFENSE=1`:** `PUT /api/v1/users/me/decks/{id}/defense` is sent without a body. If it is not accepted, `setup()` stops immediately printing status and
  body. After a check with few users, `battles_played` must be > 0. With `DEFENSE=0` most iterations may skip the
  battle (`battles_skipped_no_opponent`), so the battle endpoints are barely exercised.
- Every run registers `POOL` new `k6_xxxxxx` users and does not delete them, and leftover users change the results.
  Start each run from an empty database (see Execution), or clean periodically with
  `starts_with(username, 'k6_')` (underscore in a `LIKE` is a wildcard), checking related tables.
- Login does not require email verification; the email exists only in the backend log.
- The pool is small compared to the real `player` table: the cost of `ORDER BY random()` in `findQuickCandidates`
  does not emerge with few players.
- The backend answers a challenge POST with `409 BATTLE_ALREADY_PENDING` when appropriate: it is not an error
  (`battles_conflict_pending`).