-- Leaking bucket (as a queue of fixed size that drains at a constant rate).
-- The "water level" is the number of requests still queued; each accepted request adds one unit
-- and the bucket leaks leakRate units per second. A request is rejected when the queue is full.
-- KEYS[1] hash {level, ts}
-- ARGV[1] capacity (queue size), ARGV[2] leak rate (requests/second), ARGV[3] now (ms)
-- Returns {allowed, remaining, retryAfterMs, queueDelayMs}
local key = KEYS[1]
local capacity = tonumber(ARGV[1])
local leak = tonumber(ARGV[2]) / 1000.0 -- units per ms
local now = tonumber(ARGV[3])

local state = redis.call('HMGET', key, 'level', 'ts')
local level = tonumber(state[1]) or 0
local ts = tonumber(state[2]) or now

local elapsed = math.max(0, now - ts)
level = math.max(0, level - elapsed * leak)
ts = math.max(ts, now)

local allowed = 0
local retry = 0
local delay = 0
if level + 1 <= capacity then
  -- The new request sits behind 'level' queued requests: that is how long it waits to be processed.
  delay = math.ceil(level / leak)
  level = level + 1
  allowed = 1
else
  retry = math.ceil((level + 1 - capacity) / leak)
end

redis.call('HSET', key, 'level', level, 'ts', ts)
redis.call('PEXPIRE', key, math.ceil(capacity / leak) + 1000)
return {allowed, math.floor(capacity - level), retry, delay}
