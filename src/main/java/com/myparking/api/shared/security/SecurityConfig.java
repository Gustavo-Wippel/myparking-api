package com.myparking.api.shared.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.NegatedRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * A cadeia de filtros do Spring Security (plano 003).
 *
 * <p><b>Como ela se encaixa.</b> O Spring Boot registra no Tomcat um único filtro, o
 * {@code DelegatingFilterProxy} (na ordem -100), que repassa cada requisição para a
 * {@link SecurityFilterChain} abaixo: uma lista de filtros do próprio Spring Security (CSRF, leitura do
 * token, autorização...). Os nossos filtros soltos ({@code RequestIdFilter} e {@code TenantFilter})
 * têm ordem {@code HIGHEST_PRECEDENCE + n}, então rodam ANTES dela.
 *
 * <p><b>O token</b> (T2.2): o {@code BearerTokenAuthenticationFilter} pede o token ao
 * {@link CookieBearerTokenResolver}. Sem cookie, a requisição segue anônima. Com cookie, o
 * {@code JwtDecoder} confere assinatura, datas, emissor, audiência e a Sessão; se algo falhar, 401. A
 * claim {@code role} vira a autoridade {@code ROLE_<role>}, usada pelo {@code hasRole} e pelo
 * {@code @PreAuthorize}.
 *
 * <p><b>CSRF</b> (T2.3). Com o token num cookie, o navegador o envia sozinho em qualquer requisição ao
 * nosso domínio, inclusive numa que um site malicioso dispare: é o ataque CSRF. Duas barreiras:
 * <ol>
 *   <li>{@code SameSite=Strict} no cookie da Sessão: o navegador não o envia a partir de outro site;</li>
 *   <li>o padrão <i>double-submit</i> do {@code csrf.spa()}: a API grava um valor aleatório no cookie
 *       {@code XSRF-TOKEN} (legível pelo JavaScript), e toda requisição que altera dados (POST, PUT,
 *       DELETE...) precisa repeti-lo no header {@code X-XSRF-TOKEN}. Um site malicioso consegue fazer o
 *       navegador enviar o cookie, mas não consegue ler o valor para pôr no header.</li>
 * </ol>
 * Veja {@link #csrfRequired()} para quando ele é exigido.
 *
 * <p><b>Transição.</b> As rotas de Empresa seguem liberadas (com o header {@code X-Tenant-ID}) até a T4.2.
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
                        .requestMatchers(HttpMethod.PUT, "/auth/password").authenticated()
                        .requestMatchers("/platform/**").hasRole(LoginRoles.PLATFORM_ADMIN)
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
                .csrf(csrf -> csrf
                        .spa()
                        .csrfTokenRepository(csrfCookie())
                        .withObjectPostProcessor(new ObjectPostProcessor<CsrfFilter>() {
                            @Override
                            public <O extends CsrfFilter> O postProcess(O filter) {
                                filter.setRequireCsrfProtectionMatcher(csrfRequired());
                                return filter;
                            }
                        }))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable);
        return http.build();
    }

    /**
     * O cookie {@code XSRF-TOKEN} do {@code csrf.spa()}, com os mesmos cuidados do cookie da Sessão, menos o
     * {@code HttpOnly}: o front precisa lê-lo para copiar o valor no header. {@code Path=/}: vale para a API
     * inteira.
     */
    private static CookieCsrfTokenRepository csrfCookie() {
        CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repository.setCookiePath("/");
        repository.setCookieCustomizer(cookie -> cookie.secure(true).sameSite("Strict"));
        return repository;
    }

    /**
     * Quando o CSRF é exigido: requisições que alteram dados (não GET, HEAD, OPTIONS ou TRACE), que levam
     * o cookie da Sessão e que não são rotas de entrada.
     * <ul>
     *   <li>Sem o cookie da Sessão, o navegador não anexou credencial nenhuma: não há o que forjar (a
     *       requisição é anônima e cai no 401 onde a Sessão é exigida).</li>
     *   <li>Nas rotas de entrada (login e redefinição de senha) ainda não há Sessão para um atacante
     *       aproveitar, e o corpo JSON já exige um preflight de CORS que a API não autoriza.</li>
     * </ul>
     *
     * <p><b>Por que trocar a regra no filtro já montado</b> ({@code withObjectPostProcessor}), e não pelo
     * {@code ignoringRequestMatchers}: o Resource Server do Spring acrescenta sozinho uma exceção ao CSRF
     * para toda requisição que traz um bearer token ({@code BearerTokenRequestMatcher}). Ela supõe que o
     * token vem no header {@code Authorization}, que o navegador nunca envia sozinho. Aqui o token vem no
     * cookie, que o navegador envia sozinho: com essa exceção, TODA requisição autenticada escaparia do CSRF
     * (achado da T2.3, coberto pelo {@code PlatformSessionIT}).
     */
    private static RequestMatcher csrfRequired() {
        RequestMatcher entryRoutes = new OrRequestMatcher(CookieBearerTokenResolver.ENTRY_PATHS.stream()
                .map(path -> (RequestMatcher) PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, path))
                .toList());
        return new AndRequestMatcher(CsrfFilter.DEFAULT_CSRF_MATCHER, SecurityConfig::carriesSessionCookie,
                new NegatedRequestMatcher(entryRoutes));
    }

    /** Só há o que forjar quando o navegador anexa a credencial: o cookie da Sessão. */
    private static boolean carriesSessionCookie(HttpServletRequest request) {
        return new CookieBearerTokenResolver().hasSessionCookie(request);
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
