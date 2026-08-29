package com.example.demoscope.config.database;

import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AgentDatabaseProperties.class)
@ConditionalOnExpression(
        "${agentscope.user.enabled:true} || "
                + "${agentscope.interview.enabled:false} || "
                + "${agentscope.pgvector.enabled:false} || "
                + "${agentscope.evidence-analysis.enabled:true}")
public class AgentDatabaseConfig {

    @Bean("agentPostgresDataSource")
    DataSource agentPostgresDataSource(AgentDatabaseProperties properties) {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.postgresql.Driver");
        dataSource.setUrl(properties.getUrl());
        dataSource.setUsername(properties.getUsername());
        dataSource.setPassword(properties.getPassword());
        return dataSource;
    }

    @Bean
    @ConditionalOnMissingBean(JdbcOperations.class)
    JdbcOperations agentJdbcOperations(
            @Qualifier("agentPostgresDataSource") DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }

    @Bean
    @ConditionalOnMissingBean(TransactionOperations.class)
    TransactionOperations agentTransactions(
            @Qualifier("agentPostgresDataSource") DataSource dataSource) {
        return new TransactionTemplate(
                new DataSourceTransactionManager(dataSource));
    }
}
