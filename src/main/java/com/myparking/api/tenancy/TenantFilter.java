package com.myparking.api.tenancy;

import com.myparking.api.shared.error.ApiException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

import java.io.IOException;
import java.util.List;

/**
 * Define a Empresa de cada requisição (T3.1, RF-02, RN-01).
 *
 * <pre>
 * RequestIdFilter (requestId) → PlatformKeyFilter (/platform) → TenantFilter → ... → controller
 * </pre>
 *
 * <ul>
 *   <li>{@code /platform/**} e {@code /actuator/**} não têm Empresa (RF-07): o filtro nem roda.</li>
 *   <li>Sem Empresa: {@code 400 TENANT_REQUIRED} (ADR 0005).</li>
 *   <li>Valor fora do formato de um slug: {@code 403} genérico, o mesmo de uma Empresa inexistente
 *       (decisão 2a). O valor recebido não vai para o log nem para o MDC.</li>
 *   <li>Válido: grava no {@link TenantContext} e no MDC ({@code tenant}), e segue.</li>
 * </ul>
 *
 * <p><b>Limpeza:</b> o {@link TenantContext} é limpo aqui, no {@code finally}, aconteça o que
 * acontecer (é o que decide o banco, a parte crítica). O MDC fica para o {@code RequestIdFilter}
 * limpar inteiro no fim (decisão 3b): assim a linha de resumo da requisição também mostra a Empresa.
 *
 * <p>A existência e o status da Empresa (403, 403 TENANT_SUSPENDED, 503) chegam na T3.2.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20) // depois do RequestIdFilter e do PlatformKeyFilter
public class TenantFilter extends OncePerRequestFilter {

    public static final String MDC_KEY = "tenant";

    /** Rotas sem Empresa. */
    static final List<String> EXEMPT_PREFIXES = List.of("/platform", "/actuator");

    private final TenantResolver resolver;
    private final HandlerExceptionResolver exceptionResolver;

    public TenantFilter(TenantResolver resolver,
                        @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) {
        this.resolver = resolver;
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
            // Genérico de propósito: igual ao de uma Empresa que não existe (ADR 0005).
            reject(request, response, new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Acesso negado."));
            return;
        }

        TenantContext.set(slug);
        MDC.put(MDC_KEY, slug); // só depois de validado: o valor vai para todas as linhas de log
        try {
            chain.doFilter(request, response);
        } finally {
            TenantContext.clear();
        }
    }

    /** Desvia para o tratamento de erros do Spring MVC (formato padrão, com requestId). A cadeia para. */
    private void reject(HttpServletRequest request, HttpServletResponse response, ApiException exception)
            throws IOException {
        if (exceptionResolver.resolveException(request, response, null, exception) == null) {
            response.sendError(exception.getStatusCode().value());
        }
    }

    private static String pathWithinApplication(HttpServletRequest request) {
        String pathInfo = request.getPathInfo();
        return pathInfo == null ? request.getServletPath() : request.getServletPath() + pathInfo;
    }
}
