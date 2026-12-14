package com.myparking.api.platform.auth;

import com.myparking.api.platform.auth.Session.RevokeReason;
import com.myparking.api.shared.mail.EmailSender;
import com.myparking.api.shared.security.MinimumResponseTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.mail.MailException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * As três formas de mudar a senha (RF-04, RF-05, RF-06; RN-08, RN-12, RN-13), seguindo o OWASP Forgot
 * Password Cheat Sheet.
 *
 * <ul>
 *   <li><b>Pedir o link</b> ("esqueci minha senha"): a resposta é sempre a mesma e leva o tempo mínimo,
 *       exista o e-mail ou não; no máximo 3 e-mails por hora; o link vale 30 minutos.</li>
 *   <li><b>Usar o link</b> (Convite ou redefinição): o token e a senha nova numa chamada só; o link serve
 *       uma vez; a redefinição encerra todas as Sessões (quem pediu pode estar expulsando um invasor).</li>
 *   <li><b>Trocar a senha</b>, já logado: pede a senha atual (uma Sessão roubada não basta para tomar a
 *       conta) e encerra as outras Sessões, menos a atual.</li>
 * </ul>
 */
@Service
public class PasswordService {

    static final String RESET_PATH = "/redefinir-senha";

    private static final Logger log = LoggerFactory.getLogger(PasswordService.class);

    private final UserRepository users;
    private final PasswordTokenRepository tokenRepository;
    private final PasswordTokens tokens;
    private final PasswordPolicy policy;
    private final PasswordEncoder encoder;
    private final SessionService sessions;
    private final LoginThrottle loginThrottle;
    private final PasswordResetThrottle resetThrottle;
    private final EmailSender email;
    private final MinimumResponseTime minimumTime;
    private final TaskExecutor background;
    private final Clock clock;

    public PasswordService(UserRepository users, PasswordTokenRepository tokenRepository, PasswordTokens tokens,
                           PasswordPolicy policy, PasswordEncoder encoder, SessionService sessions,
                           LoginThrottle loginThrottle, PasswordResetThrottle resetThrottle, EmailSender email,
                           MinimumResponseTime minimumTime,
                           @Qualifier("applicationTaskExecutor") TaskExecutor background, Clock clock) {
        this.users = users;
        this.tokenRepository = tokenRepository;
        this.tokens = tokens;
        this.policy = policy;
        this.encoder = encoder;
        this.sessions = sessions;
        this.loginThrottle = loginThrottle;
        this.resetThrottle = resetThrottle;
        this.email = email;
        this.minimumTime = minimumTime;
        this.background = background;
        this.clock = clock;
    }

    /**
     * "Esqueci minha senha" (RF-05). Nunca lança nada que diferencie os casos: quem chama responde sempre
     * a mesma frase.
     *
     * <p><b>O e-mail sai em segundo plano</b> (no {@code applicationTaskExecutor} do Spring Boot). Enviado
     * aqui dentro, o tempo do SMTP entraria só no caminho do e-mail que existe; num servidor de e-mail lento
     * (mais que o tempo mínimo), a diferença de tempo voltaria a revelar quem tem conta.
     */
    public void requestReset(String rawEmail) {
        minimumTime.apply(() -> {
            String normalized = User.normalizeEmail(rawEmail);
            if (!resetThrottle.register(normalized)) {
                log.warn("Pedido de redefinição descartado: mais de {} na última hora para o mesmo e-mail",
                        PasswordResetThrottle.MAX_PER_WINDOW);
                return;
            }
            users.findByEmail(normalized).ifPresentOrElse(
                    user -> {
                        String token = tokens.issue(user.getId(), PasswordToken.Purpose.RESET);
                        sendInBackground(user, token);
                    },
                    () -> log.info("Pedido de redefinição para um e-mail não cadastrado"));
        });
    }

    private void sendInBackground(User user, String token) {
        String text = """
                Olá.

                Recebemos um pedido para redefinir a senha da sua conta no MyParking.
                Para escolher uma senha nova, abra o link abaixo em até 30 minutos:
                %s

                Se não foi você, ignore este e-mail: a sua senha continua a mesma.
                """.formatted(email.link(RESET_PATH, token));
        Map<String, String> mdc = MDC.getCopyOfContextMap(); // o requestId segue para o log da outra thread
        background.execute(() -> {
            if (mdc != null) {
                MDC.setContextMap(mdc);
            }
            try {
                email.send(user.getEmail(), "Redefinição de senha do MyParking", text);
                log.info("Link de redefinição enviado ao Usuário {}", user.getId());
            } catch (MailException e) {
                log.warn("O link de redefinição do Usuário {} não foi enviado", user.getId());
            } finally {
                MDC.clear();
            }
        });
    }

    /**
     * Usar o link (RF-06): define a senha e consome o token. A senha é conferida ANTES de consumir: uma
     * senha fraca devolve os erros, e o link continua valendo para a próxima tentativa.
     */
    @Transactional("authTransactionManager")
    public void confirm(String token, String newPassword) {
        Instant now = clock.instant();
        PasswordToken link = tokenRepository.findLockedByTokenHash(PasswordTokens.hash(token))
                .filter(found -> found.isUsableAt(now))
                .orElseThrow(() -> {
                    log.warn("Link de senha recusado: inexistente, usado ou vencido");
                    return new InvalidPasswordTokenException();
                });
        User user = users.findById(link.getUserId()).orElseThrow(InvalidPasswordTokenException::new);
        policy.check("password", newPassword, user.getEmail());

        user.changePassword(encoder.encode(newPassword));
        // Este link e qualquer outro ainda aberto (um Convite antigo, outro pedido de redefinição).
        tokenRepository.findByUserIdAndUsedAtIsNull(user.getId()).forEach(open -> open.markUsed(now));
        loginThrottle.recordSuccess(user.getEmail()); // provou ser o dono do e-mail: o bloqueio sai (OWASP)
        if (link.getPurpose() == PasswordToken.Purpose.RESET) {
            sessions.endAllOf(user.getId(), RevokeReason.PASSWORD_RESET, null);
        }
        log.info("Senha definida pelo link ({}) do Usuário {}", link.getPurpose(), user.getId());
    }

    /**
     * Trocar a senha (RF-04). Errar a senha atual conta no bloqueio por tentativas, como no login (RN-04):
     * senão, uma Sessão roubada viraria um jeito de testar senhas sem limite.
     */
    @Transactional(value = "authTransactionManager", noRollbackFor = WrongCurrentPasswordException.class)
    public void change(UUID userId, UUID currentSessionId, String currentPassword, String newPassword) {
        User user = users.findById(userId).orElseThrow();
        boolean right = !loginThrottle.isLocked(user.getEmail())
                && user.getPasswordHash().map(hash -> encoder.matches(currentPassword, hash)).orElse(false);
        if (!right) {
            loginThrottle.recordFailure(user.getEmail());
            log.warn("Troca de senha recusada: senha atual incorreta para o Usuário {}", userId);
            throw new WrongCurrentPasswordException();
        }
        policy.check("newPassword", newPassword, user.getEmail());

        user.changePassword(encoder.encode(newPassword));
        loginThrottle.recordSuccess(user.getEmail());
        sessions.endAllOf(userId, RevokeReason.PASSWORD_CHANGED, currentSessionId);
        log.info("Senha trocada pelo Usuário {}; as outras Sessões foram encerradas", userId);
    }
}
