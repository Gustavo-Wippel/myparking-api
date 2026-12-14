package com.myparking.api.platform.auth;

import com.myparking.api.platform.auth.LoginService.LoginResult;
import com.myparking.api.platform.auth.Session.RevokeReason;
import com.myparking.api.platform.auth.dto.LoginRequest;
import com.myparking.api.platform.auth.dto.SessionResponse;
import com.myparking.api.shared.security.JwtIssuer;
import com.myparking.api.shared.security.SessionCookie;
import com.myparking.api.shared.security.UnauthenticatedException;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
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
    private final Clock clock;

    public AuthController(LoginService loginService, SessionService sessionService, UserRepository users,
                          Clock clock) {
        this.loginService = loginService;
        this.sessionService = sessionService;
        this.users = users;
        this.clock = clock;
    }

    /**
     * 200 com quem entrou, e o token no cookie {@code HttpOnly} (ADR 0012). O {@code Max-Age} do cookie é
     * o tempo que falta para a Sessão vencer: o navegador o descarta junto com ela.
     */
    @PostMapping("/login")
    public ResponseEntity<SessionResponse> login(@Valid @RequestBody LoginRequest request) {
        LoginResult result = loginService.login(request.email(), request.password());
        Duration remaining = Duration.between(clock.instant(), result.session().getExpiresAt());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, SessionCookie.of(result.token(), remaining).toString())
                .body(new SessionResponse(result.user().getId(), result.user().getEmail(), result.role(),
                        result.tenantSlug(), result.session().getExpiresAt()));
    }

    /**
     * Quem sou eu (RF-03): o front chama ao abrir, para saber se há Sessão e qual o Perfil. Exige uma
     * Sessão válida ({@code SecurityConfig}); o {@code @AuthenticationPrincipal} entrega o JWT já conferido.
     */
    @GetMapping("/me")
    public SessionResponse me(@AuthenticationPrincipal Jwt jwt) {
        User user = users.findById(UUID.fromString(jwt.getSubject())).orElseThrow(UnauthenticatedException::new);
        return new SessionResponse(user.getId(), user.getEmail(), jwt.getClaimAsString(JwtIssuer.ROLE),
                jwt.getClaimAsString(JwtIssuer.TENANT), jwt.getExpiresAt());
    }

    /**
     * Logout (RF-02): encerra a Sessão no banco (o token deixa de valer na hora, mesmo que alguém tenha
     * uma cópia) e manda o navegador apagar o cookie. 204: não há o que devolver.
     */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@AuthenticationPrincipal Jwt jwt) {
        sessionService.end(UUID.fromString(jwt.getClaimAsString(JwtIssuer.SESSION_ID)), RevokeReason.LOGOUT);
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, SessionCookie.cleared().toString())
                .build();
    }
}
