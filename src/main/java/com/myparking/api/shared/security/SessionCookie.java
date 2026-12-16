package com.myparking.api.shared.security;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseCookie;

import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;

/**
 * O cookie que carrega o JWT (ADR 0012).
 *
 * <ul>
 *   <li>{@code HttpOnly}: o JavaScript da página não lê o cookie, então um XSS não rouba o token.</li>
 *   <li>{@code Secure}: só vai por HTTPS. Navegadores e o curl tratam {@code localhost} como seguro,
 *       então o desenvolvimento em HTTP funciona.</li>
 *   <li>{@code SameSite=Strict}: o navegador não envia o cookie em requisições que partem de outro site
 *       (a primeira barreira contra CSRF; a segunda é o token CSRF, na T2.3).</li>
 *   <li>Prefixo {@code __Host-}: o navegador só aceita o cookie se ele for {@code Secure}, com
 *       {@code Path=/} e sem {@code Domain}. Assim um subdomínio não consegue gravar um cookie com o mesmo
 *       nome por cima deste (OWASP Session Management Cheat Sheet).</li>
 * </ul>
 */
public final class SessionCookie {

    public static final String NAME = "__Host-session";

    private SessionCookie() {
    }

    /** O cookie com o token, vencendo junto com a Sessão. */
    public static ResponseCookie of(String token, Duration maxAge) {
        return base(token).maxAge(maxAge).build();
    }

    /** Apaga o cookie no navegador: mesmo nome e atributos, valor vazio e {@code Max-Age=0}. */
    public static ResponseCookie cleared() {
        return base("").maxAge(Duration.ZERO).build();
    }

    /** O valor do cookie que veio na requisição, se veio (válido ou não: quem lê decide). */
    public static Optional<String> read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        return Arrays.stream(cookies)
                .filter(cookie -> NAME.equals(cookie.getName()) && !cookie.getValue().isBlank())
                .map(Cookie::getValue)
                .findFirst();
    }

    private static ResponseCookie.ResponseCookieBuilder base(String value) {
        return ResponseCookie.from(NAME, value)
                .httpOnly(true)
                .secure(true)
                .sameSite("Strict")
                .path("/");
    }
}
