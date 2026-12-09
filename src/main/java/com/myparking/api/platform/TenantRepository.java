package com.myparking.api.platform;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/**
 * Cadastro das Empresas no autenticador. Os métodos {@code existsBy...} são derivados do nome:
 * o Spring Data gera {@code select ... where slug = ? fetch first 1 rows only}, com o valor
 * sempre por parâmetro.
 */
public interface TenantRepository extends JpaRepository<Tenant, UUID> {

    boolean existsBySlug(String slug);

    boolean existsByCnpj(String cnpj);
}
