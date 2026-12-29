package com.i4u.synthi_ai.sanus.@package@;

import com.i4u.synthi_ai.sanus.commons.config.ConfigType;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class @Service@Application {

    public static void main(String[] args) {
        SpringApplication.run(@Service@Application.class, args);
    }

    @Bean
    ConfigType<@Element@Rules> rules() {
        return @Element@Rules.TYPE;
    }
}
