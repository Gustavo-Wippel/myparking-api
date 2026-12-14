package com.myparking.api.platform.auth.dto;

import com.myparking.api.tenant.user.TenantUser;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Um Usuário na lista da equipe (RF-09, RN-16).
 *
 * @param active            {@code false}: o Vínculo foi revogado; o cadastro fica, porque as Estadias
 *                          apontam para ele (RN-19)
 * @param platformAdmin     o Admin da plataforma, que o Gestor vê marcado e não pode revogar (RN-16)
 * @param invitationPending o Convite ainda não foi aceito: o Gestor pode reenviá-lo
 * @param unitIds           as Unidades do Operador (RN-15); vazia para os outros Perfis, que alcançam todas
 * @param lastLoginAt       o último login nesta Empresa (T6.2); nulo para quem ainda não entrou. Para o Admin, é
 *                          o "quando ele entrou" que a ADR 0014 promete à Empresa
 */
public record TeamMemberResponse(UUID id, String name, String email, String role, boolean active,
                                 boolean platformAdmin, boolean invitationPending, List<Long> unitIds,
                                 Instant lastLoginAt) {

    public static TeamMemberResponse of(TenantUser user, boolean invitationPending, List<Long> unitIds) {
        return new TeamMemberResponse(user.getId(), user.getName(), user.getEmail(), user.getRole().name(),
                user.isActive(), user.isPlatformAdmin(), invitationPending, List.copyOf(unitIds), user.getLastLoginAt());
    }
}
