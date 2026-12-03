(() => {
'use strict';

/*
 * Reading material for each algorithm, shown in the dashboard's "About this algorithm" panel.
 * `params(config)` turns the live application.yml values (from GET /api/algorithm) into display rows.
 * Measured numbers come from the 20 s comparison runs documented in the README.
 */
const fmtWindow = (w) => (typeof w === 'number' ? `${w} s` : String(w).replace('PT', '').toLowerCase());

window.ALGORITHM_INFO = {
  TOKEN_BUCKET: {
    name: 'Token bucket',
    tagline: 'Allows short bursts, caps the average rate.',
    analogy: 'A jar of tokens that a tap refills at a steady rate. Each request takes one token. Empty jar = wait.',
    steps: [
      'Each client has a bucket holding up to <b>capacity</b> tokens. A new bucket starts full.',
      'Tokens drip back in at <b>refill rate</b> per second, never above capacity.',
      'A request takes one token. If less than one token is left, the request is rejected.',
      'Retry-After = time until the next whole token has dripped in.',
    ],
    params: (c) => [
      ['Capacity (max burst)', c.tokenBucket.capacity],
      ['Refill rate', `${c.tokenBucket.refillRatePerSecond} tokens / s`],
    ],
    strengths: [
      'Friendly to real clients: an idle client can burst up to capacity.',
      'O(1) memory: one tiny hash per client.',
      'Smooth: no reset moment to game.',
    ],
    weaknesses: [
      'Not a strict "N per window" limit: up to capacity + rate in any rolling second (2× here).',
      'Two knobs to tune instead of one.',
    ],
    watch: 'On the live chart: a client that was idle gets a full burst (bucket drains), then is held to the refill rate. In the state panel the gauge drops on each request and refills between them.',
    redis: 'Hash <code>rl:token-bucket:&lt;client&gt;</code> = <code>{tokens, ts}</code>. TTL = time to refill fully + 1 s.',
    measured: { edge: '1.40×', steady: '1.60×', bytes: '~115 B' },
    bestFor: 'Public APIs where occasional bursts are fine but the sustained rate must be capped.',
  },

  LEAKING_BUCKET: {
    name: 'Leaking bucket',
    tagline: 'A fixed-size queue that drains at a constant rate: smooths traffic.',
    analogy: 'A bucket with a hole in the bottom. Requests pour in, water leaks out steadily. If it overflows, the request is dropped.',
    steps: [
      'Each client has a queue of up to <b>capacity</b> requests (the "water level").',
      'The queue drains at <b>leak rate</b> requests per second.',
      'A request is accepted if there is room (level + 1 ≤ capacity), and the level rises by one.',
      'An accepted request gets a <b>queue delay</b>: how long until the bucket would process it (<code>X-RateLimit-Queue-Delay-Ms</code>).',
    ],
    params: (c) => [
      ['Capacity (queue size)', c.leakingBucket.capacity],
      ['Leak rate', `${c.leakingBucket.leakRatePerSecond} requests / s`],
    ],
    strengths: [
      'Produces a perfectly smooth output rate if callers honour the queue delay.',
      'O(1) memory.',
      'Protects fragile downstream services from bursts.',
    ],
    weaknesses: [
      'Admits exactly what a token bucket with the same numbers admits. The difference is the shaping hint, not the decision.',
      'Bursty clients see added latency (the queue delay).',
    ],
    watch: 'Send a fast burst with the request tester and watch the "Queue delay" column grow by 100 ms per request. The state gauge shows the queue filling, then leaking.',
    redis: 'Hash <code>rl:leaking-bucket:&lt;client&gt;</code> = <code>{level, ts}</code>. TTL = time to drain fully + 1 s.',
    measured: { edge: '1.40×', steady: '1.60×', bytes: '~114 B' },
    bestFor: 'Feeding a downstream that needs a steady rate (payment gateways, legacy systems, job queues).',
  },

  FIXED_WINDOW: {
    name: 'Fixed window counter',
    tagline: 'The simplest limiter: count requests per clock-aligned window.',
    analogy: 'A turnstile counter that resets to zero on the stroke of every second.',
    steps: [
      'Time is cut into windows aligned to the clock (e.g. every whole second).',
      'Each client has one counter per window. A request increments it if it is below the <b>limit</b>.',
      'At the boundary a new key (and so a new counter) starts from zero.',
      'Retry-After = time until the current window ends.',
    ],
    params: (c) => [
      ['Limit', `${c.fixedWindow.limit} requests`],
      ['Window', fmtWindow(c.fixedWindow.window)],
    ],
    strengths: [
      'Cheapest possible: one integer per client.',
      'Trivial to explain and reason about.',
    ],
    weaknesses: [
      '<b>Window-edge burst:</b> the limit just before a boundary plus the limit just after = 2× in a few ms.',
      'Every client resets at the same instant, so traffic can spike at boundaries.',
    ],
    watch: 'Run the <b>Window-edge attack</b> preset: almost nothing is rejected even though each client sends twice the limit within 300 ms. In the state panel the counter snaps back to 0 at each boundary.',
    redis: 'String <code>rl:fixed-window:&lt;client&gt;:&lt;window#&gt;</code>. TTL = until the window ends + 100 ms.',
    measured: { edge: '2.00×', steady: '1.2–1.6×', bytes: '~75 B' },
    bestFor: 'Coarse quotas (per day, per hour) where boundary bursts don\'t matter.',
  },

  SLIDING_WINDOW_LOG: {
    name: 'Sliding window log',
    tagline: 'Exact: remembers the timestamp of every request in the window.',
    analogy: 'A guest book. Before letting someone in, cross out every signature older than one window and count what\'s left.',
    steps: [
      'Each client has a sorted set of request timestamps.',
      'On each request, timestamps older than one <b>window</b> are removed.',
      'If fewer than <b>limit</b> remain, the request is allowed and its timestamp added.',
      'With <b>log-rejected</b> on, rejected attempts are logged too, so a client that keeps hammering stays blocked.',
    ],
    params: (c) => [
      ['Limit', `${c.slidingWindowLog.limit} requests`],
      ['Window', fmtWindow(c.slidingWindowLog.window)],
      ['Log rejected', c.slidingWindowLog.logRejected ? 'yes: hammering keeps a client blocked' : 'no: only accepted requests'],
    ],
    strengths: [
      '<b>Exact</b>: never more than the limit in any rolling window (1.00× in every run).',
      'No boundary effects.',
    ],
    weaknesses: [
      'Memory grows with requests per window: one entry each (and rejected ones too with log-rejected).',
      'With log-rejected on, a client over the limit can be blocked almost indefinitely (3.3% got through under steady 15 req/s).',
    ],
    watch: 'The state panel shows each logged request as a dot sliding left across a one-window timeline. A slot frees up when a dot falls off the left edge.',
    redis: 'Sorted set <code>rl:sliding-log:&lt;client&gt;</code>, score = timestamp. TTL = one window.',
    measured: { edge: '1.00×', steady: '1.00×', bytes: '270–470 B' },
    bestFor: 'Low limits where exactness matters (login attempts, OTP sends, expensive operations).',
  },

  SLIDING_WINDOW_COUNTER: {
    name: 'Sliding window counter',
    tagline: 'Near-exact sliding window from just two counters.',
    analogy: 'Assume last window\'s visitors arrived evenly. Count the share of them still inside the sliding window, plus everyone so far this window.',
    steps: [
      'Keep a fixed-window counter for the <b>current</b> and the <b>previous</b> window.',
      'Weight = how much of the previous window still overlaps the sliding window ending now (1 → 0 as the window progresses).',
      'Estimate = previous × weight + current. Allow if estimate + 1 ≤ <b>limit</b>.',
      'Retry-After solves for when the previous window\'s weight has decayed enough.',
    ],
    params: (c) => [
      ['Limit', `${c.slidingWindowCounter.limit} requests`],
      ['Window', fmtWindow(c.slidingWindowCounter.window)],
    ],
    strengths: [
      'Close to exact (1.1–1.3× worst case measured) with O(1) memory.',
      'Smooths the fixed window\'s boundary problem away.',
    ],
    weaknesses: [
      'An approximation: assumes even arrivals in the previous window.',
      'Two keys per client (three for 100 ms after each boundary).',
    ],
    watch: 'In the state panel, watch the previous window\'s weight shrink from 1 to 0 across each window. The estimate is the number the limiter actually compares with the limit.',
    redis: 'Strings <code>rl:sliding-counter:&lt;client&gt;:&lt;window#&gt;</code> (current and previous). TTL = rest of window + one window + 100 ms.',
    measured: { edge: '1.10×', steady: '1.1–1.3×', bytes: '156–234 B' },
    bestFor: 'The best general-purpose default for API rate limiting.',
  },
};
})();
