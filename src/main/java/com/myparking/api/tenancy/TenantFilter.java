package com.myparking.api.tenancy;

import com.myparking.api.platform.TenantStatusView;
import com.myparking.api.shared.error.ApiException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * Define a Empresa de cada requisição (T3.1 e T3.2; RF-02, RN-01, RN-02, RN-03, RN-09).
 *
 * <pre>
 * RequestIdFilter (requestId)
 *   → cadeia do Spring Security: ... → token e Sessão (401) → ... → autorização (401/403) → TenantFilter
 *   → controller
 * </pre>
 *
 * <p><b>Dentro da cadeia do Spring Security, por último</b> (plano 003, P7). A Empresa vem do JWT
 * ({@link JwtTenantResolver}), que só existe depois da autenticação. E depois da autorização: sem Sessão,
 * a resposta é {@code 401}, antes de qualquer conversa sobre Empresa. Errar essa ordem não dá erro
 * nenhum; dá isolamento quebrado em silêncio (antes da autenticação, toda requisição ficaria sem Empresa;
 * com uma fonte "de reserva", ela viria de onde não devia).
 *
 * <p>Não entra na lista de filtros do servlet: o Spring Boot registra sozinho todo {@code Filter} que é
 * bean, e ele rodaria duas vezes. A {@link TenantFilterRegistration} desliga esse registro, e a
 * {@code SecurityConfig} o põe na cadeia.
 *
 * <ul>
 *   <li>{@code /platform/**} não tem Empresa (RF-07), e {@code /auth/**} vem antes dela (login,
 *       Sessão; plano 003): o filtro nem roda.</li>
 *   <li>Sem Empresa: {@code 400 TENANT_REQUIRED} (ADR 0005).</li>
 *   <li>Valor fora do formato de um slug, ou Empresa inexistente: {@code 403} genérico, sem dizer
 *       qual dos dois (RN-03). Um valor fora do formato não vai para o log nem para o MDC.</li>
 *   <li>{@code SUSPENDED}: {@code 403 TENANT_SUSPENDED} (RN-02).</li>
 *   <li>{@code PROVISIONING} ou {@code FAILED}: {@code 503 TENANT_UNAVAILABLE} (P3).</li>
 *   <li>{@code ACTIVE}, mas indisponível nesta instância ({@link TenantAvailability}): {@code 503
 *       TENANT_UNAVAILABLE}.</li>
 *   <li>{@code ACTIVE}: grava no {@link TenantContext} e segue (RN-09: só ACTIVE é atendida).</li>
 * </ul>
 *
 * <p>O status é lido no autenticador a cada requisição, sem cache (revisão da D10): suspender vale
 * na hora, em todas as instâncias.
 *
 * <p><b>Limpeza:</b> o {@link TenantContext} é limpo aqui, no {@code finally}, aconteça o que
 * acontecer (é o que decide o banco, a parte crítica). O MDC fica para o {@code RequestIdFilter}
 * limpar inteiro no fim (decisão 3b da T3.1): assim a linha de resumo também mostra a Empresa.
 */
@Component
public class TenantFilter extends OncePerRequestFilter {

    public static final String MDC_KEY = "tenant";

    /** Rotas sem Empresa. */
    static final List<String> EXEMPT_PREFIXES = List.of("/platform", "/auth");

    private final TenantResolver resolver;
    private final TenantRegistry registry;
    private final TenantAvailability availability;
    private final HandlerExceptionResolver exceptionResolver;

    public TenantFilter(TenantResolver resolver, TenantRegistry registry, TenantAvailability availability,
                        @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) {
        this.resolver = resolver;
        this.registry = registry;
        this.availability = availability;
        this.exceptionResolver = exceptionResolver;
    }

    /**
     * O caminho vem do servlet path, já decodificado e normalizado pelo Tomcat (lição da T2.5a:
     * {@code /%70latform} não pode passar por {@code /platform}).
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = pathWithinApplication(request);
        return EXEMPT_PREFIXES.stream().anyMatch(prefix -> path.equals(prefix) || path.startsWith(prefix + "/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String slug = resolver.resolve(request).orElse(null);
        if (slug == null) {
            reject(request, response, new ApiException(HttpStatus.BAD_REQUEST, "TENANT_REQUIRED",
                    "Esta rota exige uma Empresa."));
            return;
        }
        if (!TenantDatabaseNames.isValidSlug(slug)) {
            reject(request, response, accessDenied());
            return;
        }
        // Formato validado: pode ir para o log. Daqui em diante, até as recusas mostram a Empresa.
        MDC.put(MDC_KEY, slug);

        Optional<TenantStatusView> tenant;
        try {
            tenant = registry.find(slug);
        } catch (RuntimeException e) {
            // Autenticador fora do ar, por exemplo. Um filtro roda antes do Spring MVC: sem este
            // desvio, o erro sairia no formato padrão do Tomcat, sem requestId (lição da T2.5a).
            reject(request, response, e);
            return;
        }
        if (tenant.isEmpty()) {
            reject(request, response, accessDenied()); // igual ao formato inválido (RN-03)
            return;
        }
        switch (tenant.get().status()) {
            case ACTIVE -> { } // segue abaixo
            case SUSPENDED -> {
                reject(request, response, new TenantSuspendedException());
                return;
            }
            case PROVISIONING, FAILED -> {
                reject(request, response, tenantUnavailable());
                return;
            }
        }
        if (!availability.isAvailable(slug)) {
            // ACTIVE no cadastro, mas esta instância a deu como indisponível (ex.: falhou na
            // verificação de integridade, T3.3b). Nem chega perto do banco dela (ADR 0006).
            reject(request, response, tenantUnavailable());
            return;
        }

        TenantContext.set(slug);
        try {
            chain.doFilter(request, response);
        } finally {
            TenantContext.clear();
        }
    }

    private static ApiException tenantUnavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, TenantUnavailableException.CODE,
                TenantUnavailableException.MESSAGE);
    }

    /** O 403 genérico: o mesmo para "fora do formato" e "não existe" (ADR 0005). */
    private static ApiException accessDenied() {
        return new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Acesso negado.");
    }

    /**
     * Desvia para o tratamento de erros do Spring MVC (formato padrão, com requestId e log). A cadeia
     * para. Uma ApiException vira a resposta dela; qualquer outra exceção vira 500 INTERNAL_ERROR.
     */
    private void reject(HttpServletRequest request, HttpServletResponse response, Exception exception)
            throws IOException {
        if (exceptionResolver.resolveException(request, response, null, exception) == null) {
            response.sendError(exception instanceof ApiException api
                    ? api.getStatusCode().value()
                    : HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
        }
    }

    private static String pathWithinApplication(HttpServletRequest request) {
        String pathInfo = request.getPathInfo();
        return pathInfo == null ? request.getServletPath() : request.getServletPath() + pathInfo;
    }
}
