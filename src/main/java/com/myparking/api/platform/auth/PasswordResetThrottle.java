package com.myparking.api.platform.auth;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * No máximo 3 e-mails de redefinição por hora para o mesmo endereço (RN-12): um atacante não consegue
 * usar a API para encher a caixa de alguém, nem gastar a cota do servidor de e-mail.
 *
 * <p><b>Registra antes, conta depois.</b> Cada pedido grava a sua linha e só então conta as da última
 * hora, incluindo a própria. Dois pedidos simultâneos podem os dois contar "4" e nenhum enviar; nunca os
 * dois contar "3" e os dois enviar. Errar para menos é o lado seguro ("falha segura"), sem trava nenhuma.
 */
@Component
public class PasswordResetThrottle {

    static final int MAX_PER_WINDOW = 3;
    static final Duration WINDOW = Duration.ofHours(1);

    private final JdbcClient jdbc;
    private final Clock clock;

    public PasswordResetThrottle(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Registra o pedido e diz se ainda cabe um e-mail. */
    public boolean register(String normalizedEmail) {
        Instant now = clock.instant();
        Timestamp windowStart = Timestamp.from(now.minus(WINDOW));
        byte[] hash = LoginThrottle.hash(normalizedEmail);
        jdbc.sql("delete from password_reset_request where requested_at <= :windowStart")
                .param("windowStart", windowStart)
                .update();
        jdbc.sql("insert into password_reset_request (email_hash, requested_at) values (:hash, :now)")
                .param("hash", hash)
                .param("now", Timestamp.from(now))
                .update();
        long requests = jdbc.sql("""
                        select count(*) from password_reset_request
                        where email_hash = :hash and requested_at > :windowStart""")
                .param("hash", hash)
                .param("windowStart", windowStart)
                .query(Long.class).single();
        return requests <= MAX_PER_WINDOW;
    }
}
