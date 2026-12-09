package com.myparking.api.platform;

import java.util.UUID;

/**
 * Projeção: só o que o filtro precisa saber de uma Empresa a cada requisição (T3.2). O Spring Data
 * monta um {@code select} com estas três colunas, sem carregar a entidade (nem a senha cifrada).
 */
public record TenantStatusView(UUID id, String slug, TenantStatus status) {
}
