-- Deterministic feature flag & A/B bucketing engine in Lua

local M = {}

-- Simple, deterministic 32-bit FNV-1a-like hash over a string
local function hash32(str)
    local h = 2166136261
    for i = 1, #str do
        h = (h ~ string.byte(str, i)) * 16777619
        h = h & 0xFFFFFFFF
    end
    return h
end

-- Returns a deterministic bucket in [0, 99]
function M.bucket_for(user_id, flag_key, salt)
    local key = tostring(salt or "default") .. ":" .. tostring(flag_key or "") .. ":" .. tostring(user_id or "")
    local h = hash32(key)
    return h % 100
end

-- Evaluates a flag rule table:
-- rule = {
--   enabled = true/false,
--   rollout_percent = 50,        -- 0..100 for treatment ("B")
--   allowlist = { "user_1" },    -- forced "B"
--   salt = "exp_v1"
-- }
function M.evaluate(user_id, flag_key, rule)
    if type(rule) ~= "table" or rule.enabled == false then
        return "control"
    end

    if type(rule.allowlist) == "table" then
        for _, allowed_id in ipairs(rule.allowlist) do
            if tostring(allowed_id) == tostring(user_id) then
                return "treatment"
            end
        end
    end

    local pct = tonumber(rule.rollout_percent) or 0
    if pct <= 0 then
        return "control"
    end
    if pct >= 100 then
        return "treatment"
    end

    local bucket = M.bucket_for(user_id, flag_key, rule.salt)
    if bucket < pct then
        return "treatment"
    end
    return "control"
end

-- CLI entry point when invoked as: lua bucketing.lua <user_id> <flag_key> <rollout_percent> <salt>
if arg and #arg >= 3 then
    local user_id = arg[1]
    local flag_key = arg[2]
    local pct = tonumber(arg[3]) or 50
    local salt = arg[4] or "v1"

    local rule = {
        enabled = true,
        rollout_percent = pct,
        allowlist = {},
        salt = salt
    }

    print(M.evaluate(user_id, flag_key, rule))
end

return M