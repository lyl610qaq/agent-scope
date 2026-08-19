package com.example.demoscope.config.user;

import com.example.demoscope.common.user.JdbcUserAccountRepository;
import com.example.demoscope.domain.user.UserAccountRepository;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.datasource.init.DataSourceInitializer;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(
        name = "agentscope.user.enabled",
        havingValue = "true",
        matchIfMissing = true)
public class UserManagementConfig {

    @Bean
    @ConditionalOnMissingBean(UserAccountRepository.class)
    UserAccountRepository userAccountRepository(JdbcOperations jdbc) {
        return new JdbcUserAccountRepository(jdbc);
    }

    @Bean
    DataSourceInitializer userSchemaInitializer(
            @Qualifier("agentPostgresDataSource") DataSource dataSource) {
        DataSourceInitializer initializer = new DataSourceInitializer();
        initializer.setDataSource(dataSource);
        initializer.setDatabasePopulator(new ResourceDatabasePopulator(
                new ClassPathResource("user-schema.sql")));
        return initializer;
    }
}
