-- Sliding window log (sorted set of request timestamps).
-- KEYS[1] zset: score = request time (ms), member = unique request id
-- ARGV[1] limit, ARGV[2] window (ms), ARGV[3] now (ms), ARGV[4] unique member, ARGV[5] logRejected (1/0)
-- Returns {allowed, remaining, retryAfterMs}
local key = KEYS[1]
local limit = tonumber(ARGV[1])
local window = tonumber(ARGV[2])
local now = tonumber(ARGV[3])
local member = ARGV[4]
local logRejected = ARGV[5] == '1'

-- Drop everything that has slid out of the window (now - window, now].
redis.call('ZREMRANGEBYSCORE', key, '-inf', now - window)
local count = redis.call('ZCARD', key)

local allowed = 0
if count < limit then
  redis.call('ZADD', key, now, member)
  count = count + 1
  allowed = 1
elseif logRejected then
  -- Rejected attempts also occupy the log, so a client that keeps retrying stays blocked
  -- until it backs off for a full window.
  redis.call('ZADD', key, now, member)
  count = count + 1
end
redis.call('PEXPIRE', key, window)

if allowed == 1 then
  return {1, limit - count, 0}
end

-- The next request is allowed once (count - limit + 1) of the oldest entries have expired,
-- i.e. when the entry at index (count - limit) leaves the window.
local entry = redis.call('ZRANGE', key, count - limit, count - limit, 'WITHSCORES')
local retry = window
if entry[2] ~= nil then
  retry = tonumber(entry[2]) + window - now
end
return {0, 0, math.max(1, retry)}
