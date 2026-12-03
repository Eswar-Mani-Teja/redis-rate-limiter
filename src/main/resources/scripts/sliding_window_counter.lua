-- Sliding window counter: approximates a sliding window from two fixed-window counters.
--   estimate = previous * (overlap of the sliding window with the previous window) + current
-- KEYS[1] current window counter, KEYS[2] previous window counter
-- ARGV[1] limit, ARGV[2] window (ms), ARGV[3] ms elapsed in the current window, ARGV[4] key TTL (ms)
-- Returns {allowed, remaining, retryAfterMs}
local limit = tonumber(ARGV[1])
local window = tonumber(ARGV[2])
local elapsed = tonumber(ARGV[3])
local ttl = tonumber(ARGV[4])

local curr = tonumber(redis.call('GET', KEYS[1]) or '0')
local prev = tonumber(redis.call('GET', KEYS[2]) or '0')
local weight = (window - elapsed) / window
local estimate = prev * weight + curr

if estimate + 1 <= limit then
  curr = redis.call('INCR', KEYS[1])
  if curr == 1 then
    -- The counter is read again as "previous" during the whole next window.
    redis.call('PEXPIRE', KEYS[1], ttl)
  end
  return {1, math.floor(limit - (prev * weight + curr)), 0}
end

local retry
if curr + 1 > limit then
  -- The current window alone is full. In the next window this counter becomes "previous":
  -- wait until curr * (1 - e/window) + 1 <= limit.
  retry = (window - elapsed) + math.ceil(window * (1 - (limit - 1) / curr))
else
  -- Wait until the previous window's weight has decayed enough:
  -- prev * (window - e) / window + curr + 1 <= limit
  local target = window - ((limit - curr - 1) * window / prev)
  retry = math.ceil(target - elapsed)
end
return {0, 0, math.max(1, retry)}
