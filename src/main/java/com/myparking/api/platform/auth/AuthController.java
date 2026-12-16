package com.myparking.api.platform.auth;

import com.myparking.api.platform.auth.LoginService.LoginOutcome;
import com.myparking.api.platform.auth.LoginService.LoginResult;
import com.myparking.api.platform.auth.LoginService.TenantChoice;
import com.myparking.api.platform.auth.Session.RevokeReason;
import com.myparking.api.platform.auth.dto.LoginRequest;
import com.myparking.api.platform.auth.dto.SessionResponse;
import com.myparking.api.platform.auth.dto.TenantChoiceResponse;
import com.myparking.api.platform.auth.dto.TenantLoginRequest;
import com.myparking.api.shared.security.JwtIssuer;
import com.myparking.api.shared.security.SessionCookie;
import com.myparking.api.shared.security.UnauthenticatedException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

/**
 * Login e Sessão (análise 003). O Spring Security não tem um endpoint de login pronto para APIs: ele
 * oferece as peças (provider de senha, {@code JwtEncoder}), e o endpoint é nosso.
 */
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final LoginService loginService;
    private final SessionService sessionService;
    private final UserRepository users;
    private final JwtDecoder jwtDecoder;
    private final Clock clock;
    private final SessionNames sessionNames;

    public AuthController(LoginService loginService, SessionService sessionService, UserRepository users,
                          JwtDecoder jwtDecoder, Clock clock, SessionNames sessionNames) {
        this.loginService = loginService;
        this.sessionService = sessionService;
        this.users = users;
        this.jwtDecoder = jwtDecoder;
        this.clock = clock;
        this.sessionNames = sessionNames;
    }

    /**
     * O primeiro passo (RF-01, RN-06), sempre {@code 200}: com uma opção só, quem entrou
     * ({@link SessionResponse}) e o token no cookie {@code HttpOnly} (ADR 0012); com várias, a escolha
     * ({@link TenantChoiceResponse}), sem cookie de Sessão. O front distingue pelo campo {@code ticket}.
     */
    @PostMapping("/login")
    public Object login(@Valid @RequestBody LoginRequest request, CsrfToken csrf,
                        HttpServletRequest httpRequest, HttpServletResponse response) {
        publish(csrf);
        LoginOutcome outcome = loginService.login(request.email(), request.password());
        return switch (outcome) {
            case LoginResult result -> opened(result, httpRequest, response);
            case TenantChoice choice -> TenantChoiceResponse.of(choice);
        };
    }

    /** O segundo passo (RN-06): o tíquete e a Empresa escolhida (ou nada, para a "Plataforma"). */
    @PostMapping("/login/tenant")
    public SessionResponse loginTenant(@Valid @RequestBody TenantLoginRequest request, CsrfToken csrf,
                                       HttpServletRequest httpRequest, HttpServletResponse response) {
        publish(csrf);
        return opened(loginService.chooseTenant(request.ticket(), request.tenant()), httpRequest, response);
    }

    /**
     * Quem sou eu (RF-03): o front chama ao abrir, para saber se há Sessão e qual o Perfil. Exige uma
     * Sessão válida ({@code SecurityConfig}); o {@code @AuthenticationPrincipal} entrega o JWT já conferido.
     */
    @GetMapping("/me")
    public SessionResponse me(@AuthenticationPrincipal Jwt jwt, CsrfToken csrf) {
        publish(csrf);
        User user = users.findById(UUID.fromString(jwt.getSubject())).orElseThrow(UnauthenticatedException::new);
        String tenant = jwt.getClaimAsString(JwtIssuer.TENANT);
        SessionNames.Names names = sessionNames.of(user.getId(), tenant);
        return new SessionResponse(user.getId(), user.getEmail(), names.name(), jwt.getClaimAsString(JwtIssuer.ROLE),
                user.isPlatformAdmin(), tenant, names.tenantName(), jwt.getExpiresAt());
    }

    /**
     * Logout (RF-02): encerra a Sessão no banco (o token deixa de valer na hora, mesmo que alguém tenha
     * uma cópia) e manda o navegador apagar o cookie. 204: não há o que devolver.
     */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@AuthenticationPrincipal Jwt jwt, HttpServletResponse response) {
        sessionService.end(UUID.fromString(jwt.getClaimAsString(JwtIssuer.SESSION_ID)), RevokeReason.LOGOUT);
        response.addHeader(HttpHeaders.SET_COOKIE, SessionCookie.cleared().toString());
        return ResponseEntity.noContent().build();
    }

    /**
     * A Sessão nova vai para o cookie. O {@code Max-Age} é o tempo que falta para ela vencer: o navegador
     * o descarta junto com ela.
     */
    private SessionResponse opened(LoginResult result, HttpServletRequest request, HttpServletResponse response) {
        endPreviousSession(request);
        Duration remaining = Duration.between(clock.instant(), result.session().getExpiresAt());
        // addHeader, e não o header do ResponseEntity: aquele SUBSTITUI os Set-Cookie já gravados (o do CSRF).
        response.addHeader(HttpHeaders.SET_COOKIE, SessionCookie.of(result.token(), remaining).toString());
        return new SessionResponse(result.user().getId(), result.user().getEmail(), result.name(), result.role(),
                result.user().isPlatformAdmin(), result.tenantSlug(), result.tenantName(), result.session().getExpiresAt());
    }

    /**
     * Um novo login no mesmo navegador encerra a Sessão anterior (RN-06, D35): o cookie novo substitui o
     * velho, e a Sessão velha não pode continuar valendo esquecida no banco (OWASP Session Management: a
     * Sessão é renovada no login). Trocar de Empresa, portanto, encerra a da Empresa anterior.
     *
     * <p>O cookie velho só conta se o token for válido de verdade (assinatura, vencimento e Sessão ativa,
     * pelo mesmo {@link JwtDecoder} das rotas). Sem isso, qualquer um mandaria no cookie um token
     * inventado com o {@code sid} de outra pessoa, e o próprio login dele encerraria a Sessão alheia.
     */
    private void endPreviousSession(HttpServletRequest request) {
        SessionCookie.read(request).ifPresent(token -> {
            try {
                Jwt previous = jwtDecoder.decode(token);
                sessionService.end(UUID.fromString(previous.getClaimAsString(JwtIssuer.SESSION_ID)),
                        RevokeReason.NEW_LOGIN);
            } catch (JwtException e) {
                // Vencido, encerrado ou inválido: não há Sessão viva para encerrar.
            }
        });
    }

    /**
     * O token CSRF do Spring é diferido: só vira o cookie {@code XSRF-TOKEN} numa resposta que o lê. O login
     * e o "quem sou eu" o leem, para o front receber o cookie ao entrar e ao recarregar a página (T2.3).
     */
    private static void publish(CsrfToken csrf) {
        csrf.getToken();
    }
}
