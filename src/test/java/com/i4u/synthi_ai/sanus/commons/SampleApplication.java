package com.i4u.synthi_ai.sanus.commons;

import com.i4u.synthi_ai.sanus.commons.config.ConfigType;
import com.i4u.synthi_ai.sanus.commons.flow.Flow;
import com.i4u.synthi_ai.sanus.commons.model.Catalog;
import com.i4u.synthi_ai.sanus.commons.template.Templates;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Minimal service: two declared configurations, the rest comes from the library. */
@Configuration
@EnableAutoConfiguration
class SampleApplication {

    record Trust(Flow flow, Catalog catalog, int minimumLevel) {

        Trust {
            if (minimumLevel < 1) {
                throw new IllegalArgumentException("Minimum level too low: " + minimumLevel);
            }
        }
    }

    static final ConfigType<Trust> TRUST = new ConfigType<>("trust", Trust.class, "config/trust.yml");
    static final ConfigType<Templates> TEMPLATES = new ConfigType<>("templates", Templates.class, "config/templates.yml");

    @Bean
    ConfigType<Trust> trust() {
        return TRUST;
    }

    @Bean
    ConfigType<Templates> templates() {
        return TEMPLATES;
    }
}
