package com.myparking.api.platform.auth;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface LoginTicketRepository extends JpaRepository<LoginTicket, UUID> {

    /**
     * O tíquete travado até o fim da transação ({@code SELECT ... FOR UPDATE}): dois usos simultâneos
     * esperam um pelo outro, e o segundo já o vê usado (o mesmo cuidado dos links de senha).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<LoginTicket> findLockedByTicketHash(byte[] ticketHash);

    /** A limpeza: um {@code DELETE} só, sem carregar as linhas. */
    @Modifying
    @Query("delete from LoginTicket t where t.expiresAt < :now")
    int deleteExpired(Instant now);
}
