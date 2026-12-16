package com.myparking.api.platform.auth;

import com.myparking.api.platform.auth.dto.ChangePasswordRequest;
import com.myparking.api.platform.auth.dto.MessageResponse;
import com.myparking.api.platform.auth.dto.PasswordResetConfirmRequest;
import com.myparking.api.platform.auth.dto.PasswordResetRequest;
import com.myparking.api.shared.security.JwtIssuer;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * As rotas de senha (RF-04, RF-05, RF-06). As duas de redefinição são rotas de entrada: não exigem
 * Sessão, ignoram o cookie e não exigem o CSRF ({@code CookieBearerTokenResolver.ENTRY_PATHS}).
 */
@RestController
@RequestMapping("/auth")
public class PasswordController {

    /** A mesma frase em todos os casos (RN-12): não revela se o e-mail existe nem se o limite estourou. */
    static final String RESET_ANSWER = "Se o e-mail estiver cadastrado, você receberá um link.";

    private final PasswordService passwords;

    public PasswordController(PasswordService passwords) {
        this.passwords = passwords;
    }

    /** {@code 202 Accepted}: o pedido foi aceito, e o que acontece depois a resposta não conta. */
    @PostMapping("/password-reset")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public MessageResponse requestReset(@Valid @RequestBody PasswordResetRequest request) {
        passwords.requestReset(request.email());
        return new MessageResponse(RESET_ANSWER);
    }

    /** Define a senha pelo link do Convite ou da redefinição. Depois, o front leva ao login. */
    @PostMapping("/password-reset/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void confirm(@Valid @RequestBody PasswordResetConfirmRequest request) {
        passwords.confirm(request.token(), request.password());
    }

    /** Troca a senha de quem está logado; a Sessão atual continua. */
    @PutMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void change(@Valid @RequestBody ChangePasswordRequest request, @AuthenticationPrincipal Jwt jwt) {
        passwords.change(UUID.fromString(jwt.getSubject()),
                UUID.fromString(jwt.getClaimAsString(JwtIssuer.SESSION_ID)),
                request.currentPassword(), request.newPassword());
    }
}
