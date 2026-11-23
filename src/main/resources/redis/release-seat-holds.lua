-- Release only the seat holds that still belong to this request.
--
-- KEYS: Redis keys of the seat holds to release.
-- ARGV[1]: Exact hold token stored in every key by the acquiring request.
--
-- Redis executes this script atomically. The value check prevents a delayed
-- rollback from deleting a lock that expired and was acquired by another user.
local expectedToken = ARGV[1]
local releasedCount = 0

for _, key in ipairs(KEYS) do
    if redis.call('GET', key) == expectedToken then
        redis.call('DEL', key)
        releasedCount = releasedCount + 1
    end
end

return releasedCount
