package com.i4u.synthi_ai.sanus.commons.autoconfigure;

import com.i4u.synthi_ai.sanus.commons.web.ProblemHandler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@AutoConfiguration(beforeName = "org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(name = {"org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler", "org.springframework.dao.DataIntegrityViolationException"})
public class CommonsWebAutoConfiguration {

    /** A service that already has its handler keeps it: adopting the library changes no response. */
    @Bean
    @ConditionalOnMissingBean(ResponseEntityExceptionHandler.class)
    @ConditionalOnProperty(name = "sanus.commons.problems", havingValue = "true", matchIfMissing = true)
    ProblemHandler problemHandler(@Value("${spring.application.name:service}") String service) {
        return new ProblemHandler(service);
    }
}
