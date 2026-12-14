package com.myparking.api.platform.auth;

import com.myparking.api.shared.security.JwtIssuer;
import com.myparking.api.shared.security.LoginRoles;
import com.myparking.api.shared.security.MinimumResponseTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.List;

/**
 * O login (RF-01, RN-03, ADR 0011): confere e-mail e senha, abre a Sessão e emite o JWT.
 *
 * <p><b>Por que o {@code DaoAuthenticationProvider} do Spring</b>, e não um {@code if} com o
 * {@code passwordEncoder.matches}: ele já resolve o ataque de tempo. Quando o e-mail não existe, ele
 * calcula o hash de uma senha falsa mesmo assim ({@code mitigateAgainstTimingAttack}); sem isso, "e-mail
 * inexistente" responderia em 1 ms e "senha errada" em 50 ms (o tempo do Argon2), e o cronômetro
 * revelaria quais e-mails existem. O provider é criado aqui dentro, e não como bean: um
 * {@code UserDetailsService} ou {@code AuthenticationManager} exposto mudaria a configuração automática
 * do Spring Security, e o resto da API autentica pelo JWT, não por senha.
 *
 * <p>Nesta tarefa (T2.1), só o Admin entra, numa Sessão "Plataforma". O login numa Empresa chega na T4.1;
 * até lá, um Usuário sem a Sessão "Plataforma" recebe a mesma recusa de uma senha errada (RN-03: Usuário
 * sem Vínculo).
 */
@Service
public class LoginService {

    public static final String PLATFORM_ADMIN = LoginRoles.PLATFORM_ADMIN;

    private static final Logger log = LoggerFactory.getLogger(LoginService.class);

    private final UserRepository users;
    private final SessionRepository sessions;
    private final JwtIssuer issuer;
    private final Clock clock;
    private final DaoAuthenticationProvider passwordCheck;
    private final LoginThrottle throttle;
    private final MinimumResponseTime minimumTime;

    public LoginService(UserRepository users, SessionRepository sessions, JwtIssuer issuer,
                        PasswordEncoder passwordEncoder, Clock clock, LoginThrottle throttle,
                        MinimumResponseTime minimumTime) {
        this.users = users;
        this.throttle = throttle;
        this.minimumTime = minimumTime;
        this.sessions = sessions;
        this.issuer = issuer;
        this.clock = clock;
        this.passwordCheck = new DaoAuthenticationProvider(this::loadUser);
        this.passwordCheck.setPasswordEncoder(passwordEncoder);
    }

    /** Uma Sessão aberta e o token que a representa. */
    public record LoginResult(User user, Session session, String role, String tenantSlug, String token) {
    }

    /**
     * Toda resposta, de sucesso ou de falha, leva pelo menos o tempo mínimo (RN-05). O bloqueio é conferido
     * ANTES da senha: bloqueado, nem a senha certa entra (RN-04), e a resposta é a de senha errada (RN-03).
     */
    public LoginResult login(String email, String password) {
        return minimumTime.apply(() -> doLogin(User.normalizeEmail(email), password));
    }

    private LoginResult doLogin(String email, String password) {
        if (throttle.isLocked(email)) {
            log.warn("Login recusado: e-mail bloqueado por tentativas");
            throw new InvalidCredentialsException();
        }
        User user = checkPassword(email, password);
        throttle.recordSuccess(email);
        if (!user.isPlatformAdmin()) {
            log.warn("Login recusado: Usuário {} sem Vínculo com nenhuma Empresa", user.getId());
            throw new InvalidCredentialsException();
        }
        Session session = sessions.save(Session.platform(user.getId(), clock.instant()));
        String token = issuer.issue(user.getId(), session.getId(), PLATFORM_ADMIN, null,
                session.getCreatedAt(), session.getExpiresAt());
        log.info("Login: Usuário {} abriu a Sessão {} (Plataforma)", user.getId(), session.getId());
        return new LoginResult(user, session, PLATFORM_ADMIN, null, token);
    }

    private User checkPassword(String email, String password) {
        try {
            var authentication = passwordCheck.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(email, password));
            return ((Credentials) authentication.getPrincipal()).user();
        } catch (AuthenticationException e) {
            throttle.recordFailure(email);
            // O id quando o e-mail existe (para investigar um ataque a uma conta); nunca o e-mail: numa
            // tentativa com e-mail inexistente, ele seria um dado de terceiro.
            users.findByEmail(email).ifPresentOrElse(
                    user -> log.warn("Login recusado: senha incorreta para o Usuário {}", user.getId()),
                    () -> log.warn("Login recusado: e-mail não cadastrado ou Convite pendente"));
            throw new InvalidCredentialsException();
        }
    }

    /**
     * Para o provider, o "usuário" é o e-mail com o hash. Sem hash (Convite não aceito) é o mesmo que não
     * existir: o provider faz o hash falso, e o tempo da resposta não muda.
     */
    private UserDetails loadUser(String email) {
        return users.findByEmail(email)
                .filter(user -> user.getPasswordHash().isPresent())
                .map(Credentials::new)
                .orElseThrow(() -> new UsernameNotFoundException("not found"));
    }

    /** O {@link UserDetails} que o provider confere, levando junto o nosso {@link User}. */
    private static final class Credentials extends org.springframework.security.core.userdetails.User {

        private final transient User user;

        Credentials(User user) {
            super(user.getId().toString(), user.getPasswordHash().orElseThrow(), List.of());
            this.user = user;
        }

        User user() {
            return user;
        }
    }
}
