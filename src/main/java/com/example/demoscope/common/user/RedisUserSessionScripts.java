package com.example.demoscope.common.user;

final class RedisUserSessionScripts {

    static final String CREATE = """
            redis.call('hset', KEYS[1], 'userId', ARGV[1], 'createdAt', ARGV[4])
            redis.call('pexpire', KEYS[1], ARGV[2])
            redis.call('sadd', KEYS[2], ARGV[3])
            redis.call('pexpire', KEYS[2], ARGV[2])
            return 1
            """;

    static final String REFRESH = """
            local typeReply = redis.call('type', KEYS[1])
            local sessionType = typeReply['ok']
            local userId = nil
            if sessionType == 'hash' then
                userId = redis.call('hget', KEYS[1], 'userId')
            elseif sessionType == 'string' then
                userId = redis.call('get', KEYS[1])
            end
            if not userId then return nil end
            local userSessionsKey = ARGV[2] .. userId
            if redis.call('sismember', userSessionsKey, ARGV[3]) == 0 then
                redis.call('del', KEYS[1])
                return nil
            end
            redis.call('pexpire', KEYS[1], ARGV[1])
            redis.call('pexpire', userSessionsKey, ARGV[1])
            return userId
            """;

    static final String REVOKE_ALL = """
            local digests = redis.call('smembers', KEYS[1])
            for _, digest in ipairs(digests) do
                redis.call('del', ARGV[1] .. digest)
            end
            redis.call('del', KEYS[1])
            return #digests
            """;

    private RedisUserSessionScripts() {
    }
}
