package com.myparking.api.tenant.user;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TenantUserRepository extends JpaRepository<TenantUser, UUID> {

    Optional<TenantUser> findByEmail(String email);

    /** A lista do Gestor: por nome, e pelo id para desempatar nomes iguais numa ordem estável. */
    List<TenantUser> findAllByOrderByNameAscIdAsc();

    /**
     * Grava o último login (T6.2) com um UPDATE direto: não incrementa o {@code version} (o travamento
     * otimista), então dois logins simultâneos, ou um login durante a mudança de Perfil, não conflitam.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update TenantUser u set u.lastLoginAt = :now where u.id = :id")
    int recordLogin(@Param("id") UUID id, @Param("now") Instant now);
}
