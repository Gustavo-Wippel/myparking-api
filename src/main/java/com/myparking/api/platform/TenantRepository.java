package com.myparking.api.platform;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/**
 * Acesso ao cadastro de Empresas (unidade de persistência "auth", ver AuthDataSourceConfig).
 *
 * <p>É o único repositório do agregado: o histórico de status é salvo junto com o Tenant (cascade).
 * As consultas específicas (por slug, por CNPJ) entram nas tarefas que as usam.
 */
public interface TenantRepository extends JpaRepository<Tenant, UUID> {
}
