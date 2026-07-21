package com.example.demoscope.config.auth;

import com.example.demoscope.biz.auth.AuthenticatedUserContext;
import com.example.demoscope.biz.auth.BearerTokenExtractor;
import com.example.demoscope.biz.auth.RuoyiSaTokenUserContext;
import com.example.demoscope.common.ruoyi.SaTokenFacade;
import com.example.demoscope.common.ruoyi.DefaultSaTokenFacade;
import com.example.demoscope.common.ruoyi.RedissonSaTokenDao;
import com.example.demoscope.constant.auth.AuthConstants;
import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.config.SaTokenConfig;
import cn.dev33.satoken.dao.SaTokenDao;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class RuoyiAuthConfig {

    @Bean
    SaTokenConfig ruoyiSaTokenConfig(
            @Value("${"
                    + AuthConstants.RUOYI_TOKEN_NAME_PROPERTY
                    + ":"
                    + AuthConstants.DEFAULT_TOKEN_HEADER
                    + "}") String tokenName) {
        SaTokenConfig config = saTokenConfig(tokenName);
        SaManager.setConfig(config);
        return config;
    }

    @Bean
    SaTokenDao ruoyiSaTokenDao(
            RedissonClient redissonClient,
            SaTokenConfig ruoyiSaTokenConfig) {
        SaManager.setConfig(ruoyiSaTokenConfig);
        SaTokenDao dao = new RedissonSaTokenDao(redissonClient);
        SaManager.setSaTokenDao(dao);
        return dao;
    }

    @Bean
    @ConditionalOnMissingBean(SaTokenFacade.class)
    SaTokenFacade saTokenFacade() {
        return new DefaultSaTokenFacade();
    }

    @Bean
    @ConditionalOnMissingBean(AuthenticatedUserContext.class)
    AuthenticatedUserContext authenticatedUserContext(
            BearerTokenExtractor tokenExtractor,
            SaTokenFacade saTokenFacade) {
        return new RuoyiSaTokenUserContext(tokenExtractor, saTokenFacade);
    }

    static SaTokenConfig saTokenConfig(String tokenName) {
        return new SaTokenConfig().setTokenName(tokenName);
    }
}
