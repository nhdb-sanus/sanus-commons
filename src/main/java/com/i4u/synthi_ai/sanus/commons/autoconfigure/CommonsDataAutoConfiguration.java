package com.i4u.synthi_ai.sanus.commons.autoconfigure;

import com.i4u.synthi_ai.sanus.commons.config.ConfigController;
import com.i4u.synthi_ai.sanus.commons.config.ConfigStore;
import com.i4u.synthi_ai.sanus.commons.config.ConfigType;
import com.i4u.synthi_ai.sanus.commons.config.Features;
import com.i4u.synthi_ai.sanus.commons.outbox.Idempotency;
import com.i4u.synthi_ai.sanus.commons.outbox.Outbox;
import com.i4u.synthi_ai.sanus.commons.record.RecordStore;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.time.Clock;

/** Configuration, metadata, outbox and idempotency, as soon as a service has a PostgreSQL database. */
@AutoConfiguration(afterName = {
        "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
        "org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration",
        "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration",
        "org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration",
        "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration",
        "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration",
        "org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration"})
@ConditionalOnClass({JdbcClient.class, Flyway.class})
@ConditionalOnBean({DataSource.class, JdbcClient.class, PlatformTransactionManager.class})
@ConditionalOnProperty(name = "sanus.commons.enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(CommonsProperties.class)
@EnableScheduling
public class CommonsDataAutoConfiguration {

    /** Proof that the library tables exist: beans that use them ask for it. */
    public record Schema(boolean migrated) {
    }

    /**
     * After the migrations of the service: Flyway refuses a non-empty database without history.
     * Follows {@code spring.flyway.enabled}, switched off while the image is built.
     */
    @Bean
    Schema commonsSchema(DataSource dataSource, ObjectProvider<FlywayMigrationInitializer> service) {
        if (service.getIfAvailable() == null) {
            return new Schema(false);
        }
        Flyway.configure().dataSource(dataSource).locations("classpath:db/commons").table("commons_schema_history")
                .baselineOnMigrate(true).baselineVersion("0").load().migrate();
        return new Schema(true);
    }

    @Bean
    @ConditionalOnMissingBean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean
    ConfigStore configStore(JdbcClient jdbc, PlatformTransactionManager transactions, Clock clock, CommonsProperties properties, ObjectProvider<ConfigType<?>> types, Schema schema) {
        return new ConfigStore(jdbc, new TransactionTemplate(transactions), clock, properties.environment(), properties.country(), types.orderedStream().toList());
    }

    @Bean
    ConfigType<Features.Flags> featuresConfig() {
        return Features.TYPE;
    }

    @Bean
    @ConditionalOnMissingBean
    Features features(ConfigStore store, Clock clock) {
        return new Features(store, clock);
    }

    @Bean
    @ConditionalOnMissingBean
    RecordStore recordStore(JdbcClient jdbc, Clock clock, Schema schema) {
        return new RecordStore(jdbc, clock);
    }

    @Bean
    @ConditionalOnMissingBean
    Idempotency idempotency(JdbcClient jdbc, Clock clock, CommonsProperties properties, Schema schema) {
        return new Idempotency(jdbc, clock, properties.idempotency().retention());
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(KafkaTemplate.class)
    static class Messaging {

        @Bean
        @ConditionalOnBean(KafkaTemplate.class)
        @ConditionalOnMissingBean
        Outbox commonsOutbox(JdbcClient jdbc, PlatformTransactionManager transactions, KafkaTemplate<String, String> kafka, JsonMapper json, Clock clock,
                             CommonsProperties properties, Schema schema) {
            return new Outbox(jdbc, new TransactionTemplate(transactions), kafka, json, clock, properties.outbox().batch(), properties.outbox().retention());
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass({MeterBinder.class, KafkaTemplate.class})
    static class Metrics {

        @Bean
        MeterBinder outboxMetrics(ObjectProvider<Outbox> outbox) {
            return registry -> outbox.ifAvailable(o -> {
                Gauge.builder("sanus.outbox.pending", o, x -> x.backlog().pending()).description("Pending events").register(registry);
                Gauge.builder("sanus.outbox.oldest.seconds", o, x -> x.backlog().oldest().toMillis() / 1000.0).description("Age of the oldest pending event").register(registry);
            });
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(Jwt.class)
    @ConditionalOnProperty(name = "sanus.commons.config.admin-roles")
    static class Administration {

        @Bean
        ConfigController configController(ConfigStore store, CommonsProperties properties) {
            return new ConfigController(store, properties.config().adminRoles(), properties.config().tenantRoles());
        }
    }
}
