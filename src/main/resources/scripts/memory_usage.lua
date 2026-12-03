-- MEMORY USAGE for a batch of keys in one round trip.
-- SAMPLES 0 = inspect every element of sorted sets/hashes, so the number is exact.
-- A key that expired between SCAN and this call reports 0.
local out = {}
for i, key in ipairs(KEYS) do
  out[i] = redis.call('MEMORY', 'USAGE', key, 'SAMPLES', '0') or 0
end
return out
