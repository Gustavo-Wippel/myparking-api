package com.myparking.api.platform.auth;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface MembershipRepository extends JpaRepository<Membership, Membership.Key> {

    /** Os Vínculos de um Usuário: {@code id.userId} navega para dentro da chave composta. */
    List<Membership> findByIdUserId(UUID userId);
}
