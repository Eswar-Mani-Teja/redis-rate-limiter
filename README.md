# Redis Rate Limiter

A Redis-backed rate limiter in **Java 21 + Spring Boot 3** with five interchangeable algorithms, a
multi-threaded load simulator and a live dashboard. It runs on one machine against a local Redis: native, WSL,
Memurai, or the bundled `compose.yaml`.

- **Five algorithms behind one interface**: token bucket, leaking bucket, fixed window counter, sliding window
  log and sliding window counter. Each check-and-update is **one Lua script**, so it is atomic even with
  100 threads (or 100 app instances) hitting the same client.
- **Switchable at runtime** with `PUT /api/algorithm` or the dashboard dropdown.
- **Servlet filter** on `GET /api/resource`, keyed by `X-Client-Id`. A rejected request gets `429`,
  `Retry-After` and `X-RateLimit-Remaining`.
- **Load simulator** with steady, burst and *window-edge burst* traffic, started and stopped from REST or the
  dashboard. Runs on virtual threads.
- **Live dashboard** (static HTML + Chart.js, pushed over SSE): allowed vs rejected per second, a reading panel and
  live Redis state for the selected algorithm, an animated system-design diagram, a five-way algorithm comparison,
  and Redis memory per client from `MEMORY USAGE`.
- **Code tour**: a dashboard tab that walks through the real source in short excerpts, each with a plain-English
  explanation of what that code does, which part of the system it belongs to, and where it runs.

| Live traffic | Animated system design |
|---|---|
| ![Live tab: allowed vs rejected per second, presets, live Redis state and the reading panel](docs/images/dashboard-live.png) | ![System design tab: each dot is a real request flowing through the filter and Redis to 200 or 429](docs/images/system-design.png) |
| **Code tour** | **Redis memory** |
| ![Code tour: the token bucket Lua script with highlighted lines and a plain-English explanation](docs/images/code-tour.png) | ![Redis memory tab: bytes per client per algorithm and the cost at a million clients](docs/images/redis-memory.png) |

## Quick start

```bash
docker compose up -d        # Redis 8 on localhost:6379 (or see "Install and run Redis locally")
mvn test                    # 41 tests against Redis DB 15
mvn spring-boot:run         # then open http://localhost:8081
```

Needs JDK 21 and Maven 3.9+ (see [Build and run](#build-and-run)).

---

## Architecture

```mermaid
flowchart LR
    subgraph Browser
        D["Dashboard<br/>index.html + Chart.js"]
    end

    subgraph App["Spring Boot app (:8081)"]
        F["RateLimitFilter<br/>(X-Client-Id)"]
        RC["ResourceController<br/>GET /api/resource"]
        AC["AlgorithmController<br/>GET/PUT /api/algorithm"]
        SC["SimulatorController<br/>/api/simulator/*"]
        REG["RateLimiterRegistry<br/>(active algorithm)"]
        subgraph Limiters["RateLimiter implementations"]
            TB[Token bucket]
            LB[Leaking bucket]
            FW[Fixed window]
            SL[Sliding log]
            SWC[Sliding counter]
        end
        SIM["LoadSimulator<br/>virtual threads"]
        MC[MetricsCollector]
        MB["MetricsBroadcaster<br/>@Scheduled 1 s / 2 s"]
        MEM["RedisMemoryService<br/>SCAN + MEMORY USAGE"]
    end

    R[("Redis<br/>localhost:6379")]

    D -- "SSE /api/stream" --> MB
    D -- REST --> AC & SC
    SIM -- "LIVE: HTTP GET" --> F
    SIM -- "COMPARISON: same instant, all 5" --> Limiters
    F --> REG --> Limiters
    F -- allowed --> RC
    F -- decisions --> MC
    SIM -- decisions --> MC
    Limiters -- "EVALSHA (one Lua script each)" --> R
    MEM --> R
    MB --> MC & MEM
```

A request travels like this:

1. `RateLimitFilter` validates `X-Client-Id` (1-64 chars from `[A-Za-z0-9_.-]`, because it becomes part of a
   Redis key) and asks the registry for the active limiter.
2. The limiter runs its Lua script with `EVALSHA`. The script reads state, decides, writes state and sets a
   TTL in one atomic step. It returns `{allowed, remaining, retryAfterMs}`.
3. If the request is allowed, it continues to the controller with `X-RateLimit-Limit` and `X-RateLimit-Remaining`
   headers. If not, the filter answers `429` with `Retry-After` (whole seconds, rounded up),
   `X-RateLimit-Remaining: 0` and a JSON body.
4. If Redis is down, the filter **fails open** by default (`ratelimiter.fail-open: true`) and adds
   `X-RateLimit-Status: degraded`. Set `fail-open: false` to return `503` instead.

The same flow over time, for one allowed and one rejected request:

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant F as RateLimitFilter
    participant R as Redis (Lua)
    participant RC as ResourceController
    participant M as MetricsCollector
    participant D as Dashboard (SSE)

    C->>F: GET /api/resource<br/>X-Client-Id: alice
    F->>R: EVALSHA token_bucket.lua<br/>KEYS=[rl:token-bucket:alice] ARGV=[cap, rate, now]
    Note over R: atomic: read state → decide → write state + TTL
    R-->>F: {allowed=1, remaining=9, retryAfter=0}
    F->>M: record(allowed)
    F->>RC: continue the filter chain
    RC-->>C: 200 OK · X-RateLimit-Remaining: 9

    C->>F: GET /api/resource (11th within the limit)
    F->>R: EVALSHA token_bucket.lua
    R-->>F: {allowed=0, remaining=0, retryAfter=100}
    F->>M: record(rejected)
    F-->>C: 429 · Retry-After: 1 · X-RateLimit-Remaining: 0

    loop every second
        M-->>D: SSE "metrics" (allowed/s, rejected/s)
    end
```

The dashboard's **System design** tab animates this flow live, one dot per real request.

### Package layout

```
com.portfolio.ratelimiter
├── RateLimiterApplication
├── config/        RateLimiterProperties (application.yml), RateLimiterConfig (beans)
├── core/          RateLimiter interface, RateLimitResult, Algorithm, TimeSource,
│   │              AbstractLuaRateLimiter, RateLimiterFactory, RateLimiterRegistry
│   └── algorithms/  TokenBucket, LeakingBucket, FixedWindow, SlidingWindowLog, SlidingWindowCounter
├── web/           RateLimitFilter, WebConfig, ResourceController, AlgorithmController,
│                  StreamController (SSE), InspectController, ApiExceptionHandler
├── simulator/     LoadSimulator, TrafficPattern, SimulationMode, SimulationConfig,
│                  HttpRequestSink, ComparisonSink, ComparisonRecorder, ComparisonReport, SimulatorController
├── metrics/       MetricsCollector, MetricsBroadcaster (SSE), RedisMemoryService, StateInspector
└── codetour/      CodeTour, CodeTourController (excerpts for the dashboard's Code tour)
src/main/resources
├── application.yml
├── code-tour.json Code tour stops: anchors into the real source + explanations
├── scripts/       token_bucket.lua, leaking_bucket.lua, fixed_window.lua,
│                  sliding_window_log.lua, sliding_window_counter.lua, memory_usage.lua
└── static/        index.html, dashboard.js, dashboard.css, algorithms.js (reading panel),
                   flow.js (System design animation), code-tour.js
```

### Redis keys

All keys are `<prefix>:<algorithm>:<clientId>[:<windowIndex>]`, and every key has a TTL, so idle clients
cost nothing.

| Algorithm | Keys per client | Type | TTL |
|---|---|---|---|
| Token bucket | 1 `rl:token-bucket:alice` | hash `{tokens, ts}` | time to refill fully + 1 s |
| Leaking bucket | 1 `rl:leaking-bucket:alice` | hash `{level, ts}` | time to drain fully + 1 s |
| Fixed window | 1 `rl:fixed-window:alice:<n>` | string counter | until window end + 100 ms |
| Sliding window log | 1 `rl:sliding-log:alice` | sorted set, one entry per request in the window | window |
| Sliding window counter | 2 `…:alice:<n>` and `…:alice:<n-1>` | string counters | rest of window + 1 window + 100 ms |

Windows are aligned to the epoch (`windowIndex = now / window`), so every client's boundary falls at the
same instant. That is what makes the window-edge burst reproducible.

### Where the code lives: one request, piece by piece

The dashboard's **Code tour** tab shows each piece with the real code, labelled with the box in the diagram it
implements and where it runs. The step numbers match the badges in the **System design** diagram.

| Step | What happens | Runs in | Where |
|---|---|---|---|
| 1 | The filter (registered for `/api/resource` only) reads `X-Client-Id`, rejects unsafe ids with `400`, and asks the registry for the active algorithm | app | `web/WebConfig`, `web/RateLimitFilter.doFilterInternal`, `core/RateLimiterRegistry.active` |
| 2 | The algorithm builds its keys and arguments, and the base class runs its script with `EVALSHA` | app | `core/algorithms/*RateLimiter.tryAcquire`, `core/AbstractLuaRateLimiter.run` |
| 3 | **The decision.** Read state, refill or slide, decide, write state, set the TTL. All in one atomic script | **Redis** | `src/main/resources/scripts/*.lua` |
| 4 | Rate-limit headers on every response. Allowed requests continue, rejected ones get `429` + `Retry-After` | app | `web/RateLimitFilter` (after `tryAcquire`) |
| 5 | Each decision bumps a lock-free `LongAdder` | app | `metrics/MetricsCollector.recordLive` |
| 6 | Once a second the counters are drained and pushed over SSE | app | `metrics/MetricsBroadcaster.publishMetrics`, `web/StreamController` |
| 7 | The browser receives each event and redraws the charts and dots | browser | `static/dashboard.js` (`EventSource`) |

All five algorithms implement one `RateLimiter` interface, and switching is one `AtomicReference` swap
(`core/RateLimiterRegistry.setActive`).

How each algorithm decides, in one line of its Lua script:

| Algorithm | The core idea | Script |
|---|---|---|
| Token bucket | `tokens = min(capacity, tokens + elapsed × rate)`, then allow if `tokens ≥ 1` | `token_bucket.lua` |
| Leaking bucket | `level = max(0, level − elapsed × leak)`, allow if `level + 1 ≤ capacity`, queue delay = `level ÷ leak` | `leaking_bucket.lua` |
| Fixed window | `INCR` the counter whose key contains `now ÷ window`, if it is still below the limit | `fixed_window.lua` |
| Sliding window log | `ZREMRANGEBYSCORE` entries older than one window, `ZCARD`, then `ZADD` if under the limit | `sliding_window_log.lua` |
| Sliding window counter | `estimate = previous × (overlap of the previous window) + current`, allow if `estimate + 1 ≤ limit` | `sliding_window_counter.lua` |

How the claims are proven: `ConcurrencyTest` (100 threads, exactly the limit gets through), `ComparisonSink` (one
timestamp fed to all five algorithms, for a fair comparison) and `memory_usage.lua` (`MEMORY USAGE … SAMPLES 0` in
batches).

---

## Install and run Redis locally

The app needs Redis 6.2 or newer on `localhost:6379`. Redis 7 or 8 is recommended.

**Any OS with Docker (simplest).** The repo includes a `compose.yaml`:

```bash
docker compose up -d                                   # Redis 8 on localhost:6379
docker exec rate-limiter-redis redis-cli ping          # -> PONG
docker compose down                                    # stop and remove it
```

On Windows this needs Docker Desktop. In an **elevated** PowerShell, run `wsl --install --no-distribution`, reboot,
then run `winget install --id Docker.DockerDesktop -e`, start Docker Desktop and wait until it reports "Engine running".

**Without Docker on Windows.** Redis does not ship native Windows builds. Pick one of these:

- **WSL2 (recommended).** In an admin PowerShell, run `wsl --install -d Ubuntu`, reboot, then open Ubuntu and run:
  ```bash
  sudo apt update && sudo apt install -y redis-server
  sudo service redis-server start
  redis-cli ping            # -> PONG
  ```
  WSL2 forwards `localhost:6379` to Windows, so the app connects as-is.
- **Memurai.** This is a Redis 7-compatible native Windows service. In an **elevated** terminal, run
  `winget install --id Memurai.MemuraiDeveloper -e`. It installs a service listening on 6379.
  Don't use winget's `Redis.Redis` package: it is Redis 3.0, which lacks `MEMORY USAGE`.

**macOS:** `brew install redis && brew services start redis`

**Linux (Debian/Ubuntu):** `sudo apt install redis-server && sudo systemctl enable --now redis-server`

Check it with `redis-cli ping`, which should print `PONG`. The app uses **DB 0**. Tests use **DB 15** and flush it
before every test, so they never touch app data.

---

## Build and run

You need JDK 21 and Maven 3.9+.

- **Windows:** winget has no Maven package. Download `apache-maven-3.9.x-bin.zip` from
  https://maven.apache.org/download.cgi, unzip it (for example to `%USERPROFILE%\tools`), and add its `bin` folder to
  your user `PATH`. Alternatives are `scoop install maven` and `choco install maven`.
- **macOS:** `brew install maven`
- **Linux:** `sudo apt install maven` or `sdk install maven`

If you prefer a wrapper, run `mvn wrapper:wrapper` once to generate `mvnw` / `mvnw.cmd`.

```bash
mvn test                 # Redis must be running: tests use DB 15
mvn spring-boot:run      # http://localhost:8081
```

Open **http://localhost:8081** for the dashboard.

### Using the dashboard

The page has six tabs. The **Active algorithm** dropdown (top right) switches the limiter for all traffic,
instantly.

**Live**
- **Headline numbers** show allowed and rejected requests per second, the rejection rate over the last 10 s, and the
  simulator status.
- **Allowed vs rejected per second** is a stacked bar chart of real HTTP traffic on `/api/resource`.
- **Generate traffic** has four one-click presets (30 s, 5 clients):

  | Preset | What it sends |
  |---|---|
  | Under the limit | 8 req/s per client |
  | Steady overload | 15 req/s per client (1.5× the limit) |
  | Bursty clients | 20 at once every 2 s |
  | Window-edge attack | 10 requests just before a window boundary and 10 just after |

  *Custom settings* exposes every simulator parameter.
- **Try it yourself** sends 1 or 15 requests as any client id and logs status, `Remaining`, `Retry-After` and queue
  delay. It's the quickest way to see a 429.
- **Live state in Redis** draws the selected algorithm's state for one client, refreshed every 0.5 s and without
  using up a request: the bucket level, the window counter, the log's timestamps on a timeline, or the sliding
  counter's weighted formula. Use `client-1` … `client-5` while a preset runs, or `you` for the tester.
- **About: &lt;algorithm&gt;** is the reading panel for the selected algorithm. It covers how it works step by step,
  the current settings from `application.yml`, trade-offs, what to look for, measured accuracy and memory, the
  Redis keys it uses, and when to choose it.

**System design** is an animated architecture diagram: each dot is a real request flowing client → filter → Redis
Lua script → `200` or `429`, with the metrics lane back to the dashboard. `http://localhost:8081/#design` links
straight to it. Click a numbered step to jump to the code behind it.

**Code tour** walks through the source in 15 short stops: first one request from filter to Lua script to `429` to
the dashboard, then the core of each algorithm's Lua script, then the proof (the 100-thread test, the fair
comparison, the memory measurement). Each stop shows the real code with line numbers, highlights the lines that
matter, and explains in plain English what the code does. Each excerpt is labelled with the diagram box it
implements and where it runs: the Spring Boot app, inside Redis, the browser, or a test. Deep links work too, such as
`http://localhost:8081/#code/lua`.

**Compare algorithms** runs the same traffic through all five algorithms at once and produces a report: the peak
in any rolling window against the limit, keys and bytes per client, and a Markdown table.

**Redis memory** shows `MEMORY USAGE` per client for each algorithm, what each one stores, and a calculator for the
cost at 10 thousand to 10 million clients. Keys expire about a second after a client goes quiet, so with no
traffic Redis is empty. The tab then shows the last measurement for each algorithm, labelled with its age.
**Measure all five** runs a 10 s comparison to take a fresh side-by-side reading.

**How to use** is a guided walkthrough with experiments, a header reference and curl commands.


### Try the API

```bash
# 11 quick requests: 10 x 200, then 429
for i in $(seq 1 11); do curl -s -o /dev/null -w "%{http_code} " -H "X-Client-Id: alice" localhost:8081/api/resource; done

curl -i -H "X-Client-Id: alice" localhost:8081/api/resource
# HTTP/1.1 429
# Retry-After: 1
# X-RateLimit-Remaining: 0
# X-RateLimit-Algorithm: TOKEN_BUCKET

curl -X PUT localhost:8081/api/algorithm -H "Content-Type: application/json" -d '{"algorithm":"FIXED_WINDOW"}'

# look at a client's state without using up a request
curl -s "localhost:8081/api/inspect?clientId=alice"
```

| Endpoint | Purpose |
|---|---|
| `GET /api/resource` | The rate-limited resource. Needs `X-Client-Id` |
| `GET /api/algorithm`, `PUT /api/algorithm` | Active algorithm, the five available, and the limits from `application.yml`; switch with `{"algorithm":"…"}` |
| `GET /api/inspect?clientId=…[&algorithm=…]` | Read-only state of one client (tokens, counters, log entries), projected to now. Never consumes a permit |
| `GET /api/stream` | Server-Sent Events: `metrics` every second, `memory` every 2 s |
| `GET /api/code-tour` | The Code tour stops, with excerpts cut from the real source |

### Simulator API

| Endpoint | Purpose |
|---|---|
| `POST /api/simulator/start` | Start a run. Body (every field optional): `{"mode":"LIVE","pattern":"BURST","clients":5,"threadsPerClient":2,"requestsPerSecond":15,"burstSize":20,"burstIntervalMs":2000,"edgeOffsetMs":300,"durationSeconds":0}` |
| `POST /api/simulator/stop` | Stop the current run |
| `GET  /api/simulator/status` | Running, requests sent, errors, elapsed |
| `POST /api/simulator/compare` | Comparison run: the same traffic through all five algorithms. Defaults to `WINDOW_EDGE_BURST` for 20 s |
| `GET  /api/simulator/compare/report` | Report for the last comparison run: JSON plus a ready-to-paste `markdown` table |

- **LIVE** mode sends real HTTP requests through the filter, so the active algorithm decides.
- **COMPARISON** mode checks each simulated request against all five algorithms *at the same timestamp*
  (through `tryAcquire(clientId, nowMillis)`), so they see an identical timeline. Each algorithm keeps its own
  keys (`cmp-<runId>-client-N`).

Traffic patterns:

| Pattern | What each client does |
|---|---|
| `STEADY` | Evenly spaced requests at `requestsPerSecond` (default 1.5× the limit) |
| `BURST` | `burstSize` back-to-back requests (default 2× the limit) every `burstIntervalMs` |
| `WINDOW_EDGE_BURST` | `burstSize` requests `edgeOffsetMs` (default 300 ms) before a window boundary and `burstSize` more just after it. Then one quiet window, and repeat |

---

## Tests

All Redis tests use DB 15 (override with `-Dredis.test.database=N`), and it is flushed before each test. The
algorithm tests use a **controllable clock** (`TimeSource`), so their results are exact rather than timing-dependent.

| Test | What it proves |
|---|---|
| `LimitEnforcementTest` | For each algorithm: exactly `limit` requests are allowed, then rejected with a positive `Retry-After`. Clients are isolated. Waiting `retryAfterMillis` is enough to get through. Token bucket refill rate is correct. The leaking bucket reports queue delay. The sliding log behaves differently with `log-rejected` on and off |
| `WindowEdgeBurstTest` | 10 requests at `boundary − 10 ms` and 10 at `boundary + 10 ms`. **Fixed window allows 20 (2× the limit). Sliding window log allows 10.** Sliding counter and both buckets allow 10 |
| `ConcurrencyTest` | 100 threads released by a latch each fire 20 requests at one client. For every algorithm, **exactly 10** get through |
| `RateLimitApiTest` | End-to-end through the filter with MockMvc: `429` with `Retry-After`, `X-RateLimit-Remaining: 0`, `400` for missing or unsafe client ids, runtime algorithm switching, and `/api/inspect` reading state without consuming a permit |
| `SimulatorLogicTest` | Burst splitting, rolling-window peak computation and config validation (no Redis) |
| `CodeTourTest` | Every Code tour anchor still exists exactly once in the source, so the tour can't drift from the code (no Redis) |

---

## Algorithm comparison

All five are configured to the same nominal policy, **10 requests per second per client**:

- Buckets: capacity 10, refill/leak rate 10/s.
- Windows: 10 per 1 s window.

### How to reproduce the numbers

Start the app, then run:

```bash
curl -X POST localhost:8081/api/simulator/compare -H "Content-Type: application/json" -d '{"durationSeconds":20}'
sleep 21
curl -s localhost:8081/api/simulator/compare/report | jq -r .markdown
```

Or use the **Run comparison** button on the dashboard's **Compare algorithms** tab. The report table appears when the run finishes.
To compare the other traffic shapes, change the pattern (for example `{"pattern":"STEADY"}` or
`{"pattern":"BURST"}`).

The report contains two columns that matter:

- **Peak in window** is the most requests a single client got through in *any* rolling 1 s window. This is the
  accuracy metric. A perfect limiter never exceeds 10.
- **Bytes per client** is the largest `MEMORY USAGE` (summed over the client's keys, with `SAMPLES 0` so it is exact)
  seen for one client during the run. It is sampled every 250 ms.

### Measured results

Measured on 2026-12-04 on Windows 11 with Redis 8.12 (`redis:8-alpine` in Docker Desktop), Spring Boot 3.5.6 and
Java 21. Every run used 5 clients × 2 threads for 20 s, and every algorithm was set to 10 requests per second.
The tables are the unedited `markdown` output of `/api/simulator/compare/report`.

**Window-edge burst.** Every 2 s each client sends 10 requests at `boundary − 300 ms` and 10 at `boundary + 1 ms`:

| Algorithm | Allowed | Rejected | Allowed % | Peak in any rolling window (limit) | Peak / limit | Keys per client | Bytes per client |
|---|---:|---:|---:|---:|---:|---:|---:|
| Token bucket | 666 | 334 | 66.6% | 14 (10) | 1.40x | 1 | 115 |
| Leaking bucket | 667 | 333 | 66.7% | 14 (10) | 1.40x | 1 | 114 |
| Fixed window counter | 960 | 40 | 96.0% | 20 (10) | 2.00x | 2 | 150 |
| Sliding window log | 500 | 500 | 50.0% | 10 (10) | 1.00x | 1 | 450 |
| Sliding window counter | 510 | 490 | 51.0% | 11 (10) | 1.10x | 3 | 234 |

**Steady, 15 req/s per client (1.5× the limit), `log-rejected: true` (the default):**

| Algorithm | Allowed | Rejected | Allowed % | Peak in any rolling window (limit) | Peak / limit | Keys per client | Bytes per client |
|---|---:|---:|---:|---:|---:|---:|---:|
| Token bucket | 1043 | 455 | 69.6% | 16 (10) | 1.60x | 1 | 117 |
| Leaking bucket | 1043 | 455 | 69.6% | 16 (10) | 1.60x | 1 | 114 |
| Fixed window counter | 1006 | 492 | 67.2% | 12 (10) | 1.20x | 2 | 150 |
| Sliding window log | 50 | 1448 | 3.3% | 10 (10) | 1.00x | 1 | 390 |
| Sliding window counter | 902 | 596 | 60.2% | 11 (10) | 1.10x | 3 | 234 |

**Same steady traffic, with `log-rejected: false`:**

| Algorithm | Allowed | Rejected | Allowed % | Peak in any rolling window (limit) | Peak / limit | Keys per client | Bytes per client |
|---|---:|---:|---:|---:|---:|---:|---:|
| Token bucket | 1025 | 445 | 69.7% | 16 (10) | 1.60x | 1 | 115 |
| Leaking bucket | 1025 | 445 | 69.7% | 16 (10) | 1.60x | 1 | 114 |
| Fixed window counter | 1000 | 470 | 68.0% | 16 (10) | 1.60x | 2 | 150 |
| Sliding window log | 930 | 540 | 63.3% | 10 (10) | 1.00x | 1 | 270 |
| Sliding window counter | 900 | 570 | 61.2% | 13 (10) | 1.30x | 3 | 234 |

**Burst.** Every 2 s each client sends 20 requests back to back, not aligned to window boundaries:

| Algorithm | Allowed | Rejected | Allowed % | Peak in any rolling window (limit) | Peak / limit | Keys per client | Bytes per client |
|---|---:|---:|---:|---:|---:|---:|---:|
| Token bucket | 579 | 421 | 57.9% | 12 (10) | 1.20x | 1 | 115 |
| Leaking bucket | 579 | 421 | 57.9% | 12 (10) | 1.20x | 1 | 114 |
| Fixed window counter | 521 | 479 | 52.1% | 14 (10) | 1.40x | 1 | 75 |
| Sliding window log | 500 | 500 | 50.0% | 10 (10) | 1.00x | 1 | 470 |
| Sliding window counter | 500 | 500 | 50.0% | 10 (10) | 1.00x | 1 | 78 |

Steady-traffic peaks vary from run to run (fixed window 12 vs 16, sliding counter 11 vs 13 in the two steady
runs) because each client starts at a random phase. Treat every "peak" as *a* worst case observed, not *the*
worst case.

### Accuracy

- **Sliding window log was exact in every run: peak 10/10.** It is the reference the others are measured against.
- **Fixed window counter** hit exactly **2.00×** under the window-edge burst, the textbook weakness. It also
  overshot under ordinary traffic: 1.2–1.6× under steady load and 1.4× under bursts that happened to straddle a
  boundary. Its error isn't limited to adversarial timing.
- **Sliding window counter** stayed close: 1.1× at the window edge and 1.1–1.3× under steady load. It assumes the
  previous window's requests were spread evenly, so it errs whenever they weren't. The error stays small and,
  unlike the fixed window, never approaches 2×.
- **Token bucket** is not a "requests per window" limiter. It promises *average rate ≤ refill rate* and *burst ≤
  capacity*. In any rolling second it can admit up to `capacity + rate × 1 s` = 20. Measured: 1.6× under steady
  load (a fresh client spends its full bucket plus a second of refill), and 1.4× at the window edge (10 plus ~3
  tokens refilled during the 300 ms between bursts). That is the intended burst allowance, not a bug.
- **Leaking bucket** produced *identical* admission counts to the token bucket in every run, as expected: with
  the same capacity and rate, the admission maths is the same. The difference is the output. Each accepted request
  carries `X-RateLimit-Queue-Delay-Ms` (its place in the queue ÷ leak rate), and a consumer that honours it sees a
  smooth 10 req/s.
- **`log-rejected` matters more than any other setting.** Under steady 15 req/s, the sliding log with
  `log-rejected: true` let through **3.3%** of requests: 50 in total, which is 10 per client in its first second,
  then nothing. Every rejected attempt is logged, so a client sending above the limit never drops below 10
  entries in the window and stays blocked until it backs off. With `log-rejected: false`, the same traffic got
  **63.3%** through, close to the ideal 66.7%, and the limit still held exactly. Use `true` to punish clients
  that ignore `Retry-After`, and `false` for a plain rate cap.

### Memory

Peak `MEMORY USAGE` per client, from the tables above (Redis 8.12, small values in listpack/int encodings):

| Algorithm | State per client | Bytes per client (measured) | Grows with traffic? |
|---|---|---:|---|
| Token bucket | 1 hash `{tokens, ts}` | 115–117 | No, O(1) |
| Leaking bucket | 1 hash `{level, ts}` | 113–114 | No, O(1) |
| Fixed window | 1 integer string (2 for 100 ms after each boundary) | 75 (150 with 2 keys) | No, O(1) |
| Sliding window counter | 2 integer strings (3 for 100 ms after each boundary) | 78 per key, 156–234 | No, O(1) |
| Sliding window log | 1 sorted set, **one entry per logged request in the window** | 270 (accepted only) to 470 | **Yes, O(requests per window)** |

- The counters cost ~75–78 bytes per key and the hashes ~115. The extra keys briefly alive at a boundary come
  from the 100 ms TTL slack that absorbs slightly late, out-of-order timestamps.
- The sliding log is the outlier. Even at a limit of only 10 it costs 2–4× the next most expensive algorithm. Its size scales with
  the *attempted* rate when `log-rejected: true`: a client hammering at 1000 req/s would hold ~1000 entries, not
  10. The test `slidingLogWithLogRejectedKeepsHammeringClientBlocked` shows the log holding 2× the limit.
- Rough extrapolation (not measured): 1 M active clients would need ~115 MB with a token bucket, ~160–230 MB with
  the sliding counter, and ≥ 270 MB with the sliding log. The log's figure grows with each client's limit and rate.

### Which one to use

| Need | Pick |
|---|---|
| Exact limit, low per-client rate | Sliding window log (`log-rejected: false` to cap memory) |
| Near-exact limit, any rate, O(1) memory | **Sliding window counter**: the best default for API rate limiting |
| Allow short bursts but cap average rate | Token bucket |
| Protect a downstream that needs a smooth rate | Leaking bucket |
| Cheapest possible, edge bursts acceptable | Fixed window |

---

## Design notes

- **Why Lua.** A rate limiter is read, decide, write. Doing that as separate commands needs `WATCH`/`MULTI` retries
  or a lock. A script runs atomically on the Redis thread, costs one round trip, and is cached by SHA
  (`EVALSHA`).
- **Time comes from the app, not Redis `TIME`.** That makes tests deterministic and lets the comparison mode feed
  one timestamp to all five algorithms. The scripts tolerate slightly out-of-order timestamps from concurrent
  callers (`elapsed = max(0, now − ts)`, and timestamps never move backwards). With several app instances, keep
  clocks NTP-synced, or switch the scripts to `redis.call('TIME')`.
- **Rejected requests don't increment counters** (fixed window, sliding counter). So a hammering client can't
  push the counter past the limit, and `remaining` stays meaningful.
- **Every key has a TTL** equal to how long the state stays meaningful (plus 100 ms of slack), so Redis memory is
  proportional to *active* clients only.
- **TTLs run on Redis's clock, decisions on the app's.** The concurrency test first failed for the fixed window
  (30 allowed instead of 10). It froze the app clock 500 ms before a boundary, but the 100-thread run took ~1.3 s
  of real time, so Redis expired the counter mid-test. In production both clocks advance together. The test now
  uses a 1-hour window, so it checks atomicity only and doesn't depend on TTL timing.
- **The window-edge default offset is 300 ms, not 50 ms.** In comparison mode, each simulated request makes five
  sequential script calls (one per algorithm) from 10 threads. At 50 ms the "pre-boundary" burst was still
  running when the boundary passed, and the fixed window measured only 1.5×. At 300 ms it measures the expected 2.0×.
- **Virtual threads** (`spring.threads.virtual.enabled`) serve Tomcat requests and the simulator. Thousands of
  simulated clients cost almost nothing.
