package com.myparking.api.tenancy;

import com.myparking.api.platform.TenantConnectionView;
import com.myparking.api.platform.TenantRepository;
import com.myparking.api.platform.TenantStatus;
import com.myparking.api.platform.TenantStatusView;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * Onde o roteamento consulta uma Empresa no autenticador (T3.2). Hoje, uma consulta por
 * requisição, SEM cache (revisão da D10 da análise): a mudança de status vale na hora, em todas as
 * instâncias. Se um dia a medição mostrar que o autenticador virou gargalo, o cache entra AQUI, sem
 * mudar quem usa.
 */
@Component
public class TenantRegistry {

    private final TenantRepository repository;

    public TenantRegistry(TenantRepository repository) {
        this.repository = repository;
    }

    /** O id, o slug e o status da Empresa; vazio se ela não existe. */
    public Optional<TenantStatusView> find(String slug) {
        return repository.findStatusViewBySlug(slug);
    }

    /** Os dados de conexão do banco da Empresa (T3.3), para criar o pool dela; vazio se não existe. */
    public Optional<TenantConnectionView> findConnection(String slug) {
        return repository.findConnectionViewBySlug(slug);
    }

    /** As Empresas ACTIVE com os dados de conexão, em ordem de slug (T3.4: migrations na subida). */
    public List<TenantConnectionView> findActiveConnections() {
        return repository.findConnectionViewsByStatusOrderBySlug(TenantStatus.ACTIVE);
    }

    /** As Empresas que já têm banco, ACTIVE ou SUSPENDED, em ordem de slug (ADR 0022: limite de conexões). */
    public List<TenantConnectionView> findProvisionedConnections() {
        return repository.findConnectionViewsByDbPasswordEncryptedIsNotNullOrderBySlug();
    }
}
