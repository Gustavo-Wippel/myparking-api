package com.myparking.api.shared.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * A cadeia de filtros do Spring Security (plano 003).
 *
 * <p><b>Como ela se encaixa.</b> O Spring Boot registra no Tomcat um único filtro, o
 * {@code DelegatingFilterProxy} (na ordem -100), que repassa cada requisição para a
 * {@link SecurityFilterChain} abaixo: uma lista de filtros do próprio Spring Security (CSRF, leitura do
 * token, autorização...). Os nossos filtros soltos ({@code RequestIdFilter}, {@code PlatformKeyFilter} e
 * {@code TenantFilter}) têm ordem {@code HIGHEST_PRECEDENCE + n}, então rodam ANTES dela.
 *
 * <p><b>T1.1: sem mudar o comportamento.</b> Só com o starter no classpath, o Spring Boot trancaria a
 * API inteira (todas as rotas exigindo login, com um usuário gerado). Esta cadeia libera tudo, por
 * enquanto, e desliga o que não faz sentido numa API: sessão HTTP do servidor (a Sessão do MyParking é a
 * do banco, ADR 0011), formulário de login, HTTP Basic e o logout padrão. O CSRF fica desligado até a
 * T2.3, quando o cookie da Sessão passa a existir (sem cookie de autenticação não há o que forjar).
 */
@Configuration
@EnableWebSecurity
class SecurityConfig {

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http) throws Exception {
        http
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable);
        return http.build();
    }
}
