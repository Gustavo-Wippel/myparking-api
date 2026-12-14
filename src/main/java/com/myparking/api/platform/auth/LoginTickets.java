package com.myparking.api.platform.auth;

import com.myparking.api.shared.security.SecretTokens;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/**
 * Emite e confere os tíquetes de login (RN-06): o segredo vem de {@link SecretTokens} (256 bits), e só
 * o hash fica no banco.
 */
@Component
public class LoginTickets {

    private static final Logger log = LoggerFactory.getLogger(LoginTickets.class);

    private final LoginTicketRepository tickets;
    private final Clock clock;

    public LoginTickets(LoginTicketRepository tickets, Clock clock) {
        this.tickets = tickets;
        this.clock = clock;
    }

    /** Um tíquete emitido: o texto, que só existe na resposta do login, e o vencimento. */
    public record Issued(String ticket, Instant expiresAt) {
    }

    /** Emite um tíquete para o Usuário, apagando antes os vencidos (sem tarefa agendada). */
    @Transactional("authTransactionManager")
    public Issued issue(UUID userId) {
        Instant now = clock.instant();
        tickets.deleteExpired(now);
        String ticket = SecretTokens.generate();
        LoginTicket saved = tickets.save(new LoginTicket(SecretTokens.hash(ticket), userId, now));
        return new Issued(ticket, saved.getExpiresAt());
    }

    /**
     * Gasta o tíquete e devolve o Usuário dele. Roda DENTRO da transação de quem abre a Sessão
     * ({@code MANDATORY}): se a Sessão não abrir (a Empresa escolhida está suspensa, por exemplo), o
     * rollback devolve o tíquete, e o Usuário ainda pode escolher outra opção dentro dos 2 minutos.
     *
     * @throws InvalidLoginTicketException inexistente, vencido ou usado, a mesma resposta
     */
    @Transactional(transactionManager = "authTransactionManager", propagation = Propagation.MANDATORY)
    public UUID redeem(String ticket) {
        Instant now = clock.instant();
        LoginTicket found = tickets.findLockedByTicketHash(SecretTokens.hash(ticket))
                .filter(candidate -> candidate.isUsableAt(now))
                .orElseThrow(() -> {
                    log.warn("Escolha da Empresa recusada: tíquete inexistente, vencido ou já usado");
                    return new InvalidLoginTicketException();
                });
        found.markUsed(now);
        return found.getUserId();
    }
}
