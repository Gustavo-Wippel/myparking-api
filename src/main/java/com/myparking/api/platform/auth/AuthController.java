package com.myparking.api.platform.auth;

import com.myparking.api.platform.auth.LoginService.LoginResult;
import com.myparking.api.platform.auth.dto.LoginRequest;
import com.myparking.api.platform.auth.dto.SessionResponse;
import com.myparking.api.shared.security.SessionCookie;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;

/**
 * Login e Sessão (análise 003). O Spring Security não tem um endpoint de login pronto para APIs: ele
 * oferece as peças (provider de senha, {@code JwtEncoder}), e o endpoint é nosso.
 */
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final LoginService loginService;
    private final Clock clock;

    public AuthController(LoginService loginService, Clock clock) {
        this.loginService = loginService;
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
}
