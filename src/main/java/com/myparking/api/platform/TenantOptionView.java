package com.myparking.api.platform;

import java.util.UUID;

/**
 * Projeção para o login (plano 003, T4.1): o que é preciso para listar uma Empresa na escolha e para
 * decidir se ela pode ser aberta. Sem os dados de conexão.
 */
public record TenantOptionView(UUID id, String slug, String name, TenantStatus status) {
}
