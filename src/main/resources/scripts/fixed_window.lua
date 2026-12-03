-- Fixed window counter.
-- KEYS[1] counter for the current window (key name contains the window index)
-- ARGV[1] limit, ARGV[2] ms until the window ends, ARGV[3] key TTL (ms)
-- Returns {allowed, remaining, retryAfterMs}
local key = KEYS[1]
local limit = tonumber(ARGV[1])
local untilWindowEnd = tonumber(ARGV[2])
local ttl = tonumber(ARGV[3])

-- Rejected requests are not counted, so the counter never exceeds the limit.
local count = tonumber(redis.call('GET', key) or '0')
if count < limit then
  count = redis.call('INCR', key)
  if count == 1 then
    redis.call('PEXPIRE', key, ttl)
  end
  return {1, limit - count, 0}
end
return {0, 0, math.max(1, untilWindowEnd)}
