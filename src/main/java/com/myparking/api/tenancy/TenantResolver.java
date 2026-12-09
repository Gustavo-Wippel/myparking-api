package com.myparking.api.tenancy;

import jakarta.servlet.http.HttpServletRequest;

import java.util.Optional;

/**
 * Descobre de qual Empresa é uma requisição. É uma interface para que a origem possa ser trocada
 * sem mexer no {@link TenantFilter} (inversão de dependência): hoje, o header {@code X-Tenant-ID}
 * no perfil dev; no ciclo de autenticação, o JWT do Usuário.
 *
 * <p>Devolve o valor como veio, sem validar: quem valida o formato é o filtro, num lugar só.
 */
public interface TenantResolver {

    Optional<String> resolve(HttpServletRequest request);
}
