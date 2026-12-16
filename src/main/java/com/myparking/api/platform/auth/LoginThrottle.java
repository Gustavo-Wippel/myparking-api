package com.myparking.api.platform.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * O bloqueio por tentativas (RN-04, ADR 0015): 5 falhas seguidas bloqueiam o e-mail por 15 minutos; um
 * login certo zera a contagem.
 *
 * <p>Os três parâmetros do OWASP (Authentication Cheat Sheet): o limite (5), a janela de observação (as
 * falhas contam como "seguidas" se a anterior foi há menos de 15 minutos) e a duração (15 minutos). O
 * contador é por e-mail, não por IP. E-mails que não existem também são contados e bloqueados: tratar
 * diferente revelaria quais existem.
 *
 * <p><b>Risco aceito</b> (D13): qualquer um pode bloquear o e-mail de outra pessoa errando a senha 5 vezes.
 * O "esqueci minha senha" continua funcionando durante o bloqueio, a saída que o próprio OWASP sugere.
 *
 * <p><b>SQL direto ({@link JdbcClient})</b>, e não uma entidade: a contagem precisa ser atômica. Duas
 * tentativas simultâneas lidas pelo JPA (ler, somar 1, gravar) poderiam gravar "2" duas vezes; o
 * {@code INSERT ... ON CONFLICT DO UPDATE} do Postgres faz a leitura e a soma numa única instrução.
 */
@Component
public class LoginThrottle {

    static final int MAX_FAILURES = 5;
    static final Duration LOCK = Duration.ofMinutes(15);
    static final Duration WINDOW = Duration.ofMinutes(15);

    private static final Logger log = LoggerFactory.getLogger(LoginThrottle.class);

    private final JdbcClient jdbc;
    private final Clock clock;

    public LoginThrottle(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** O e-mail está bloqueado agora? */
    public boolean isLocked(String normalizedEmail) {
        return jdbc.sql("select count(*) from login_failure where email_hash = :hash and locked_until > :now")
                .param("hash", hash(normalizedEmail))
                .param("now", Timestamp.from(clock.instant()))
                .query(Long.class).single() > 0;
    }

    /**
     * Conta uma falha. Fora da janela (a anterior foi há mais de 15 minutos), a contagem recomeça em 1. Na
     * quinta, bloqueia. Também apaga as linhas que já não servem para nada (sem bloqueio e fora da janela).
     */
    public void recordFailure(String normalizedEmail) {
        Instant now = clock.instant();
        Timestamp windowStart = Timestamp.from(now.minus(WINDOW));
        Integer failures = jdbc.sql("""
                        insert into login_failure (email_hash, failures, last_failure_at)
                        values (:hash, 1, :now)
                        on conflict (email_hash) do update set
                            failures = case when login_failure.last_failure_at < :windowStart then 1
                                            else login_failure.failures + 1 end,
                            last_failure_at = :now
                        returning failures""")
                .param("hash", hash(normalizedEmail))
                .param("now", Timestamp.from(now))
                .param("windowStart", windowStart)
                .query(Integer.class).single();
        if (failures >= MAX_FAILURES) {
            jdbc.sql("update login_failure set locked_until = :until, failures = 1 where email_hash = :hash")
                    .param("until", Timestamp.from(now.plus(LOCK)))
                    .param("hash", hash(normalizedEmail))
                    .update();
            log.warn("E-mail bloqueado por {} minutos depois de {} falhas seguidas", LOCK.toMinutes(), MAX_FAILURES);
        }
        jdbc.sql("""
                        delete from login_failure
                        where last_failure_at < :windowStart and (locked_until is null or locked_until < :now)""")
                .param("windowStart", windowStart)
                .param("now", Timestamp.from(now))
                .update();
    }

    /** Login certo: a contagem zera. */
    public void recordSuccess(String normalizedEmail) {
        jdbc.sql("delete from login_failure where email_hash = :hash").param("hash", hash(normalizedEmail)).update();
    }

    /** SHA-256 do e-mail já normalizado (minúsculas, sem espaços nas pontas). */
    static byte[] hash(String normalizedEmail) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(normalizedEmail.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 é obrigatório em toda JVM", e);
        }
    }
}
