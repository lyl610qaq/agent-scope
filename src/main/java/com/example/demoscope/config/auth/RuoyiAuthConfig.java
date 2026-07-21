package com.example.demoscope.config.auth;

import com.example.demoscope.biz.auth.BearerTokenExtractor;
import com.example.demoscope.biz.auth.CurrentUserProvider;
import com.example.demoscope.biz.auth.RuoyiCurrentUserProvider;
import com.example.demoscope.common.ruoyi.SaTokenFacade;
import com.example.demoscope.common.ruoyi.DefaultSaTokenFacade;
import com.example.demoscope.common.ruoyi.RedissonSaTokenDao;
import com.example.demoscope.constant.auth.AuthConstants;
import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.config.SaTokenConfig;
import cn.dev33.satoken.dao.SaTokenDao;
import org.redisson.api.RedissonClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(
        name = AuthConstants.AUTH_ENABLED_PROPERTY,
        havingValue = "true",
        matchIfMissing = true)
public class RuoyiAuthConfig {

    @Bean
    @ConditionalOnMissingBean(BearerTokenExtractor.class)
    BearerTokenExtractor bearerTokenExtractor(AuthProperties properties) {
        return new BearerTokenExtractor(
                properties.getRuoyi().getTokenName());
    }

    @Bean
    SaTokenConfig ruoyiSaTokenConfig(AuthProperties properties) {
        SaTokenConfig config = saTokenConfig(
                properties.getRuoyi().getTokenName());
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
    @ConditionalOnMissingBean(CurrentUserProvider.class)
    CurrentUserProvider currentUserProvider(
            BearerTokenExtractor tokenExtractor,
            SaTokenFacade saTokenFacade) {
        return new RuoyiCurrentUserProvider(tokenExtractor, saTokenFacade);
    }

    static SaTokenConfig saTokenConfig(String tokenName) {
        return new SaTokenConfig().setTokenName(tokenName);
    }
}
