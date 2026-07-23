package com.example.demoscope.common.memory;

final class RedisMemoryScripts {

    static final String APPEND = """
            redis.call('ZADD', KEYS[1], ARGV[1], ARGV[2])
            redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', '(' .. ARGV[3])
            redis.call('PEXPIRE', KEYS[1], ARGV[4])
            return 1
            """;

    static final String RECENT = """
            redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', '(' .. ARGV[1])
            local values = redis.call(
                'ZREVRANGEBYSCORE', KEYS[1], ARGV[2], ARGV[1],
                'LIMIT', 0, ARGV[3])
            if redis.call('EXISTS', KEYS[1]) == 1 then
                redis.call('PEXPIRE', KEYS[1], ARGV[4])
            end
            return values
            """;

    private RedisMemoryScripts() {
    }
}
