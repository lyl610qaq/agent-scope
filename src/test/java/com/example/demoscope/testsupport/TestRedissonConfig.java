package com.example.demoscope.testsupport;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import javax.sql.DataSource;
import java.util.concurrent.TimeUnit;
import org.redisson.api.Node;
import org.redisson.api.NodesGroup;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.datasource.init.DataSourceInitializer;

@TestConfiguration(proxyBeanMethods = false)
public class TestRedissonConfig {

    @Bean
    @SuppressWarnings("unchecked")
    RedissonClient testRedissonClient() {
        RedissonClient client = mock(RedissonClient.class);
        NodesGroup<Node> nodes = mock(NodesGroup.class);
        when(client.getNodesGroup()).thenReturn(nodes);
        when(nodes.pingAll(anyLong(), any(TimeUnit.class))).thenReturn(true);
        when(client.getScript(StringCodec.INSTANCE))
                .thenReturn(mock(RScript.class));
        return client;
    }

    @Bean("userSchemaInitializer")
    @ConditionalOnProperty(
            name = "agentscope.user.enabled",
            havingValue = "true",
            matchIfMissing = true)
    DataSourceInitializer disabledUserSchemaInitializer(
            @Qualifier("agentPostgresDataSource") DataSource dataSource) {
        DataSourceInitializer initializer = new DataSourceInitializer();
        initializer.setDataSource(dataSource);
        initializer.setEnabled(false);
        return initializer;
    }
}
