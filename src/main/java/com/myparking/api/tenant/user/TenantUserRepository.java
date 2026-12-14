package com.myparking.api.tenant.user;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TenantUserRepository extends JpaRepository<TenantUser, UUID> {

    Optional<TenantUser> findByEmail(String email);

    /** A lista do Gestor: por nome, e pelo id para desempatar nomes iguais numa ordem estável. */
    List<TenantUser> findAllByOrderByNameAscIdAsc();
}
