package com.example.demoscope.config.database;

import static org.assertj.core.api.Assertions.assertThat;

import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.transaction.support.TransactionOperations;

class AgentDatabaseConfigTest {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner()
                    .withUserConfiguration(AgentDatabaseConfig.class)
                    .withPropertyValues(
                            "agentscope.user.enabled=true",
                            "agentscope.database.url=jdbc:postgresql://localhost:5432/agentscope",
                            "agentscope.database.username=postgres",
                            "agentscope.database.password=");

    @Test
    void createsOneSharedJdbcStack() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(DataSource.class);
            assertThat(context).hasSingleBean(JdbcOperations.class);
            assertThat(context).hasSingleBean(TransactionOperations.class);
        });
    }

    @Test
    void rejectsBlankDatabaseUrlWhenDatabaseFeatureIsEnabled() {
        runner.withPropertyValues("agentscope.database.url= ")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void staysDisabledWhenNoDatabaseFeatureIsEnabled() {
        new ApplicationContextRunner()
                .withUserConfiguration(AgentDatabaseConfig.class)
                .withPropertyValues(
                        "agentscope.user.enabled=false",
                        "agentscope.interview.enabled=false",
                        "agentscope.pgvector.enabled=false",
                        "agentscope.evidence-analysis.enabled=false")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(DataSource.class);
                    assertThat(context).doesNotHaveBean(JdbcOperations.class);
                });
    }

    @Test
    void createsDatabaseStackWhenOnlyEvidenceAnalysisIsEnabled() {
        new ApplicationContextRunner()
                .withUserConfiguration(AgentDatabaseConfig.class)
                .withPropertyValues(
                        "agentscope.user.enabled=false",
                        "agentscope.interview.enabled=false",
                        "agentscope.pgvector.enabled=false",
                        "agentscope.evidence-analysis.enabled=true",
                        "agentscope.database.url=jdbc:postgresql://localhost:5432/agentscope",
                        "agentscope.database.username=postgres",
                        "agentscope.database.password=")
                .run(context -> {
                    assertThat(context).hasSingleBean(DataSource.class);
                    assertThat(context).hasSingleBean(JdbcOperations.class);
                    assertThat(context)
                            .hasSingleBean(TransactionOperations.class);
                });
    }
}
