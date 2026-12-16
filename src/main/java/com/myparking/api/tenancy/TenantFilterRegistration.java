package com.myparking.api.tenancy;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Tira o {@link TenantFilter} da lista de filtros do servlet (plano 003, P7). O Spring Boot registra no
 * Tomcat todo bean que é um {@code Filter}; com o filtro também na cadeia do Spring Security, ele rodaria
 * duas vezes, e a primeira, ANTES da autenticação, não acharia Empresa nenhuma. Um
 * {@link FilterRegistrationBean} desligado é a forma documentada pelo Spring Boot de impedir isso.
 */
@Configuration
class TenantFilterRegistration {

    @Bean
    FilterRegistrationBean<TenantFilter> tenantFilterServletRegistration(TenantFilter filter) {
        FilterRegistrationBean<TenantFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }
}
