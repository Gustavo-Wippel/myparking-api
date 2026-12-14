package com.myparking.api.shared.security;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;

import java.util.Set;

/**
 * Lê o JWT do cookie {@code __Host-session} (ADR 0012). O Spring Security só traz leitores do header
 * {@code Authorization: Bearer} e de parâmetros; o do cookie é nosso. O header {@code Authorization} é
 * ignorado: o token só existe no cookie {@code HttpOnly}, longe do JavaScript.
 *
 * <p><b>Rotas de entrada.</b> No login e na redefinição de senha, o cookie é ignorado: quem chega com
 * uma Sessão vencida precisa conseguir entrar de novo, e não receber 401 por causa do cookie velho.
 */
class CookieBearerTokenResolver implements BearerTokenResolver {

    static final Set<String> ENTRY_PATHS = Set.of("/auth/login", "/auth/login/tenant",
            "/auth/password-reset", "/auth/password-reset/confirm");

    @Override
    public String resolve(HttpServletRequest request) {
        if (ENTRY_PATHS.contains(pathWithinApplication(request))) {
            return null;
        }
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (SessionCookie.NAME.equals(cookie.getName()) && !cookie.getValue().isBlank()) {
                return cookie.getValue();
            }
        }
        return null;
    }

    /** O cookie da Sessão veio na requisição, válido ou não (a regra do CSRF da {@code SecurityConfig}). */
    boolean hasSessionCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return false;
        }
        for (Cookie cookie : cookies) {
            if (SessionCookie.NAME.equals(cookie.getName())) {
                return true;
            }
        }
        return false;
    }

    /** Servlet path + path info: já decodificado e normalizado pelo Tomcat (a lição da T2.5a). */
    private static String pathWithinApplication(HttpServletRequest request) {
        String pathInfo = request.getPathInfo();
        return request.getServletPath() + (pathInfo == null ? "" : pathInfo);
    }
}
