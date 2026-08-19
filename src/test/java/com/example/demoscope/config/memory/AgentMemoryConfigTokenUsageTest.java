package com.example.demoscope.config.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.demoscope.biz.auth.BearerTokenExtractor;
import com.example.demoscope.common.memory.RedisShortTermMemoryStore;
import com.example.demoscope.common.jdbc.JdbcTokenUsageRecorder;
import com.example.demoscope.common.llm.NoopTokenUsageRecorder;
import com.example.demoscope.common.llm.OpenAiRequestLogger;
import com.example.demoscope.common.llm.TokenUsageRecorder;
import com.example.demoscope.domain.memory.ShortTermMemoryStore;
import org.junit.jupiter.api.Test;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcOperations;

import java.util.Arrays;

class AgentMemoryConfigTokenUsageTest {

    @Test
    void doesNotCreateFeatureSpecificJdbcOperations() {
        assertFalse(Arrays.stream(AgentMemoryConfig.class.getDeclaredMethods())
                .anyMatch(method -> method.getName()
                        .equals("pgVectorJdbcOperations")));
    }

    @Test
    void createsNoopTokenUsageRecorderWhenJdbcIsMissing() {
        new ApplicationContextRunner()
                .withUserConfiguration(
                        LoggerConfig.class,
                        RedisConfig.class,
                        AgentMemoryConfig.class)
                .run(context -> {
                    assertThat(context.getBean(TokenUsageRecorder.class))
                            .isInstanceOf(NoopTokenUsageRecorder.class);
                    assertThat(context.getBean(ShortTermMemoryStore.class))
                            .isInstanceOf(RedisShortTermMemoryStore.class);
                    assertThat(context)
                            .doesNotHaveBean(BearerTokenExtractor.class);
                });
    }

    @Test
    void createsJdbcTokenUsageRecorderAndInitializesSchemaWhenJdbcExists() {
        new ApplicationContextRunner()
                .withUserConfiguration(
                        LoggerConfig.class,
                        JdbcConfig.class,
                        RedisConfig.class,
                        AgentMemoryConfig.class)
                .run(context -> {
                    assertThat(context.getBean(TokenUsageRecorder.class))
                            .isInstanceOf(JdbcTokenUsageRecorder.class);
                    JdbcOperations jdbc = context.getBean(JdbcOperations.class);
                    verify(jdbc).execute(contains("create table if not exists llm_call_records"));
                    verify(jdbc).execute(contains("llm_call_records_user_time_idx"));
                    verify(jdbc).execute(contains("llm_call_records_business_time_idx"));
                    verify(jdbc).execute(contains("llm_call_records_conversation_idx"));
                });
    }

    @Configuration(proxyBeanMethods = false)
    static class LoggerConfig {

        @Bean
        OpenAiRequestLogger openAiRequestLogger() {
            return new OpenAiRequestLogger();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class JdbcConfig {

        @Bean
        JdbcOperations jdbcOperations() {
            return mock(JdbcOperations.class);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class RedisConfig {

        @Bean
        RedissonClient redissonClient() {
            RedissonClient client = mock(RedissonClient.class);
            when(client.getScript(StringCodec.INSTANCE))
                    .thenReturn(mock(RScript.class));
            return client;
        }
    }
}
