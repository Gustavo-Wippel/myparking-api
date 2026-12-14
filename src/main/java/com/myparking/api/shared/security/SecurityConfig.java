package com.myparking.api.shared.security;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * A cadeia de filtros do Spring Security (plano 003).
 *
 * <p><b>Como ela se encaixa.</b> O Spring Boot registra no Tomcat um único filtro, o
 * {@code DelegatingFilterProxy} (na ordem -100), que repassa cada requisição para a
 * {@link SecurityFilterChain} abaixo: uma lista de filtros do próprio Spring Security (CSRF, leitura do
 * token, autorização...). Os nossos filtros soltos ({@code RequestIdFilter}, {@code PlatformKeyFilter} e
 * {@code TenantFilter}) têm ordem {@code HIGHEST_PRECEDENCE + n}, então rodam ANTES dela.
 *
 * <p><b>O token</b> (T2.2): o {@code BearerTokenAuthenticationFilter} pede o token ao
 * {@link CookieBearerTokenResolver}. Sem cookie, a requisição segue anônima. Com cookie, o
 * {@code JwtDecoder} confere assinatura, datas, emissor, audiência e a Sessão; se algo falhar, 401. A
 * claim {@code role} vira a autoridade {@code ROLE_<role>}, usada pelo {@code hasRole} e pelo
 * {@code @PreAuthorize}.
 *
 * <p><b>Transição.</b> As rotas de Empresa e da plataforma seguem liberadas (com o header e a chave de
 * antes) até as tarefas que as passam para a Sessão (T2.3 e T4.2). O CSRF entra na T2.3.
 */
@Configuration
@EnableWebSecurity
class SecurityConfig {

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http,
                                    @Qualifier("handlerExceptionResolver") HandlerExceptionResolver resolver)
            throws Exception {
        SecurityProblemHandlers problems = new SecurityProblemHandlers(resolver);
        http
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(HttpMethod.GET, "/auth/me").authenticated()
                        .requestMatchers(HttpMethod.POST, "/auth/logout").authenticated()
                        .anyRequest().permitAll())
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .bearerTokenResolver(new CookieBearerTokenResolver())
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(roleConverter()))
                        .authenticationEntryPoint(problems)
                        .accessDeniedHandler(problems))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(problems)
                        .accessDeniedHandler(problems))
                .addFilterAfter(new AuthenticatedUserMdcFilter(), BearerTokenAuthenticationFilter.class)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable);
        return http.build();
    }

    /** {@code "role": "MANAGER"} vira a autoridade {@code ROLE_MANAGER}. */
    private static JwtAuthenticationConverter roleConverter() {
        JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName(JwtIssuer.ROLE);
        authorities.setAuthorityPrefix("ROLE_");
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return converter;
    }
}
