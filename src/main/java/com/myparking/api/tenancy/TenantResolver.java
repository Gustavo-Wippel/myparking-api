package com.myparking.api.tenancy;

import jakarta.servlet.http.HttpServletRequest;

import java.util.Optional;

/**
 * Descobre de qual Empresa é uma requisição. É uma interface para que a origem possa ser trocada
 * sem mexer no {@link TenantFilter} (inversão de dependência): até a T4.2 do plano 003, era o header
 * de teste do perfil dev; hoje, o JWT da Sessão ({@link JwtTenantResolver}).
 *
 * <p>Devolve o valor como veio, sem validar: quem valida o formato é o filtro, num lugar só.
 */
public interface TenantResolver {

    Optional<String> resolve(HttpServletRequest request);
}
