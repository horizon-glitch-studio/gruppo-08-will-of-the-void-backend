# Will of the Void – Backend Load Test Summary

Group 08 · 9 December 2026

## Goal

Show how much traffic the backend sustains before response times degrade, on a full-resource machine and with the resources of the Render free plan.

## Method

### Same for both runs

| Item | Setting |
| --- | --- |
| Tool | k6, run in Docker |
| Machine | AMD Ryzen 5 5500X3D (6 cores / 12 threads), 16 GB DDR4; Docker had about 7.7 GiB. Backend, PostgreSQL and k6 on the same machine |
| Scenario | `realistic`: login → profile → decks → pending challenges → opponents → QUICK battle → result (7 requests per iteration) |
| Load | Steps of iterations per second: 20 s ramp + plateau; figures use the plateau only |
| *Sustained* level | Errors < 1 %, p95 < 2000 ms, at least 97 % of target iterations started |
| Database | Recreated empty before each run |

### Differs per run

| Item | Unlimited | Render free |
| --- | --- | --- |
| Backend limit | none | 0.1 CPU, 512 MB |
| Target levels (iter/s) | 10, 20, 40, 60, 80 | 0.2, 0.4, 0.6, 0.8 |
| Plateau | 40 s | 60 s |
| Users in pool | 150 | 20 |

## Results

| Profile | Last sustained level | First level violated | req/s at sustained level | p95 at sustained level | Errors |
| --- | --- | --- | --- | --- | --- |
| Unlimited | 40 iter/s | 60 iter/s | 289 | 105 ms | 0 % |
| Render free (0.1 CPU, 512 MB) | 0.6 iter/s | 0.8 iter/s | 4.2 | 1063 ms | 0 % |

## What the data shows

### Unlimited, per level

| Target iter/s | Started | req/s | p95 | Errors | Backend CPU (cores) | CPU per request (core-s) | Sustained |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 10 | 100 % | 70 | 70 ms | 0 % | 1.06 | 0.015 | yes |
| 20 | 100 % | 145 | 69 ms | 0 % | 1.73 | 0.012 | yes |
| 40 | 100 % | 289 | 105 ms | 0 % | 3.68 | 0.013 | yes |
| 60 | 89 % | 380 | 1565 ms | 0.09 % | 6.01 | 0.016 | no |
| 80 | 60 % | 329 | 4137 ms | 0 % | 5.45 | 0.017 | no |

### Render free plan, per level

| Target iter/s | Started | req/s | p95 | Errors | Backend CPU (cores) | CPU per request (core-s) | Sustained |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 0.2 | 100 % | 1.4 | 978 ms | 0 % | 0.08 | 0.056 | yes |
| 0.4 | 100 % | 2.8 | 1590 ms | 0 % | 0.10 | 0.034 | yes |
| 0.6 | 100 % | 4.2 | 1063 ms | 0 % | 0.10 | 0.024 | yes |
| 0.8 | 100 % | 5.9 | 7338 ms | 0 % | 0.10 | 0.017 | no |

### Key findings

| Finding | Evidence |
| --- | --- |
| Unlimited: it slows down instead of failing | Errors ≤ 0.09 % up to 80 iter/s; p95 goes from about 0.1 s (40 iter/s) to 4.1 s (80 iter/s); throughput peaks at about 380 req/s |
| Render free plan: CPU is the limit | Backend at the 0.1-core cap from 0.4 iter/s; PostgreSQL uses about 0.02 core |
| Capacity follows CPU | About 60 req/s (about 8 iterations/s) per backend core at saturation in both runs (0.016–0.017 core-s per request). For 0.1 core this predicts about 6 req/s; the free-plan breakpoint was 5.9 req/s |
| Stable | No out-of-memory kills, restarts or `StaleObjectStateException`; free profile peaked at 399 MiB of 512 MiB |

## Limitations

| Limitation | Effect |
| --- | --- |
| One machine; k6, backend and PostgreSQL share the CPUs | Absolute numbers are specific to this machine; the CPU cost per core (see Key findings) is what transfers. At 60–80 iter/s about 9–10 of 12 logical CPUs were in use, so the exact bottleneck was not isolated |
| Almost empty database | Costs that grow with the number of players are not exercised |
| Free plan emulated with Docker CPU and memory limits only | No cold start, no network latency to the production database |
| One run per profile; pools of 150 and 20 users; plateaus of 40 s and 60 s | At 0.2–0.8 iter/s a plateau has only 12–48 iterations: p99 is unreliable and p95 is not monotonic |
