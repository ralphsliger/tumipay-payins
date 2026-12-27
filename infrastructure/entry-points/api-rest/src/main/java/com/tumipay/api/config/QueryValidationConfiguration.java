package com.tumipay.api.config;

import com.tumipay.api.validation.DeclaredQueryInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
public class QueryValidationConfiguration implements WebMvcConfigurer {

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    registry
        .addInterceptor(new DeclaredQueryInterceptor())
        .addPathPatterns("/api/v1/pay-ins/**", "/api/v1/merchants/**");
  }
}
