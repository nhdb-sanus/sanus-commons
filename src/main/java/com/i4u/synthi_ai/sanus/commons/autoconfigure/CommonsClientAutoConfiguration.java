package com.i4u.synthi_ai.sanus.commons.autoconfigure;

import com.i4u.synthi_ai.sanus.commons.client.ServiceAccount;
import com.i4u.synthi_ai.sanus.commons.signing.LocalSigner;
import com.i4u.synthi_ai.sanus.commons.signing.Signer;
import com.i4u.synthi_ai.sanus.commons.signing.SigningProperties;
import com.i4u.synthi_ai.sanus.commons.signing.VaultSigner;
import com.nimbusds.jose.jwk.ECKey;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.time.Clock;

/** Signing and calls to other services. Each part only exists when it is configured. */
@AutoConfiguration(after = CommonsDataAutoConfiguration.class)
@ConditionalOnClass(RestClient.class)
public class CommonsClientAutoConfiguration {

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(ECKey.class)
    @ConditionalOnProperty("sanus.commons.signing.mode")
    @EnableConfigurationProperties(SigningProperties.class)
    static class Signing {

        @Bean
        @ConditionalOnMissingBean
        Signer signer(SigningProperties properties, ObjectProvider<Clock> clock) {
            return properties.mode() == SigningProperties.Mode.LOCAL ? new LocalSigner(properties.privateKey()) : new VaultSigner(properties, clock.getIfAvailable(Clock::systemUTC));
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty("sanus.commons.service-account.token-uri")
    @EnableConfigurationProperties(ServiceAccount.Settings.class)
    static class Account {

        @Bean
        @ConditionalOnMissingBean
        ServiceAccount serviceAccount(ServiceAccount.Settings settings, ObjectProvider<Clock> clock) {
            return new ServiceAccount(settings, clock.getIfAvailable(Clock::systemUTC));
        }
    }
}
