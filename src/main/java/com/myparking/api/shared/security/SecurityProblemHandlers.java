package com.myparking.api.shared.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * As respostas de erro da cadeia do Spring Security no mesmo formato do resto da API
 * ({@code ProblemDetail} com {@code code} e {@code requestId}, ADR 0005).
 *
 * <p>Os filtros do Spring Security rodam antes do {@code DispatcherServlet}, fora do alcance do
 * {@code @RestControllerAdvice}. Para não duplicar o formato, estes handlers entregam uma exceção nossa ao
 * {@link HandlerExceptionResolver} do Spring MVC, que a passa ao {@code GlobalExceptionHandler} (o mesmo
 * truque do {@code TenantFilter}).
 */
class SecurityProblemHandlers implements AuthenticationEntryPoint, AccessDeniedHandler {

    private static final Logger log = LoggerFactory.getLogger(SecurityProblemHandlers.class);

    private final HandlerExceptionResolver resolver;

    SecurityProblemHandlers(HandlerExceptionResolver resolver) {
        this.resolver = resolver;
    }

    /** 401: sem token, ou token recusado (assinatura, vencimento, Sessão encerrada). */
    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException reason) {
        if (!(reason instanceof InsufficientAuthenticationException)) {
            // O motivo só no log (ex.: "Jwt expired at ...", "A Sessão do token não está ativa"); nunca o token.
            log.info("Token recusado: {}", reason.getMessage());
        }
        resolver.resolveException(request, response, null, new UnauthenticatedException());
    }

    /** 403: autenticado, mas sem permissão (ou sem o token CSRF). */
    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException reason) {
        log.info("Acesso negado: {}", reason.getMessage());
        resolver.resolveException(request, response, null, new ActionNotAllowedException());
    }
}
