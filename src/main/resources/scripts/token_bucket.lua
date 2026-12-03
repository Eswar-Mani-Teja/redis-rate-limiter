-- Token bucket.
-- KEYS[1] hash {tokens, ts}
-- ARGV[1] capacity, ARGV[2] refill rate (tokens/second), ARGV[3] now (ms)
-- Returns {allowed, remaining, retryAfterMs}
local key = KEYS[1]
local capacity = tonumber(ARGV[1])
local rate = tonumber(ARGV[2]) / 1000.0 -- tokens per ms
local now = tonumber(ARGV[3])

local state = redis.call('HMGET', key, 'tokens', 'ts')
local tokens = tonumber(state[1])
local ts = tonumber(state[2])
if tokens == nil or ts == nil then
  tokens = capacity -- a new bucket starts full
  ts = now
end

-- Callers stamp time before reaching Redis, so a slightly older "now" can arrive after a newer
-- one. Never refill for negative elapsed time and never move the timestamp backwards.
local elapsed = math.max(0, now - ts)
tokens = math.min(capacity, tokens + elapsed * rate)
ts = math.max(ts, now)

local allowed = 0
local retry = 0
if tokens >= 1 then
  tokens = tokens - 1
  allowed = 1
else
  retry = math.ceil((1 - tokens) / rate)
end

redis.call('HSET', key, 'tokens', tokens, 'ts', ts)
-- Once the bucket would be full again the key carries no information: let it expire.
redis.call('PEXPIRE', key, math.ceil(capacity / rate) + 1000)
return {allowed, math.floor(tokens), retry}
