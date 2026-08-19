package com.example.demoscope.common.user;

final class RedisUserSessionScripts {

    static final String CREATE = """
            redis.call('set', KEYS[1], ARGV[1], 'PX', ARGV[2])
            redis.call('sadd', KEYS[2], ARGV[3])
            redis.call('pexpire', KEYS[2], ARGV[2])
            return 1
            """;

    static final String REFRESH = """
            local userId = redis.call('get', KEYS[1])
            if not userId then return nil end
            redis.call('pexpire', KEYS[1], ARGV[1])
            redis.call('pexpire', ARGV[2] .. userId, ARGV[1])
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
