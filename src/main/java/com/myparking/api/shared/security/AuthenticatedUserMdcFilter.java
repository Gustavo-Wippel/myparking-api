package com.myparking.api.shared.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Coloca o id do Usuário no MDC, logo depois da autenticação: toda linha de log da requisição passa a
 * dizer quem a fez (o e-mail, não: é dado pessoal, e o id basta para cruzar com o banco). Quem limpa o MDC
 * é o {@code RequestIdFilter}, o primeiro filtro a entrar e o último a sair.
 *
 * <p>Não é um {@code @Component}: o Spring Boot registraria qualquer {@code Filter} como filtro do servlet,
 * e ele rodaria duas vezes (uma solto, outra na cadeia do Spring Security).
 */
public class AuthenticatedUserMdcFilter extends OncePerRequestFilter {

    public static final String MDC_KEY = "user";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwt) {
            MDC.put(MDC_KEY, jwt.getName());
        }
        chain.doFilter(request, response);
    }
}
