package com.myparking.api.tenant.user;

/**
 * O Perfil de um Usuário numa Empresa (glossário). O nome do valor é o que vai no banco
 * ({@code tenant_user.role}) e na claim {@code role} do JWT.
 */
public enum TenantRole {
    /** Gestor: administra a Empresa. */
    MANAGER,
    /** Operador: faz Check-in e Checkout nas Unidades atribuídas a ele. */
    OPERATOR,
    /** Consultor: só leitura, pode ter Vínculo com mais de uma Empresa. */
    CONSULTANT
}
