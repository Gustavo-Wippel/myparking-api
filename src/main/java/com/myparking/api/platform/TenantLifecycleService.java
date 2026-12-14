package com.myparking.api.platform;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.function.Consumer;

/**
 * Suspender e reativar Empresas (T4.1, RF-06). As REGRAS ficam na entidade ({@link Tenant#suspend},
 * {@link Tenant#reactivate}); aqui fica só a orquestração: transação, travamento otimista e auditoria.
 *
 * <p><b>Efeito imediato sem tocar no pool</b> (decisão b da T4.1): o {@code TenantFilter} consulta o
 * status a cada requisição (T3.2), então a próxima requisição da Empresa suspensa já recebe 403, em
 * todas as instâncias. O pool dela fica sem uso e o Hikari fecha as conexões paradas em 2 minutos.
 * Na reativação, o mesmo pool é reaproveitado.
 */
@Service
public class TenantLifecycleService {

    private final TenantRepository repository;
    private final TransactionTemplate transaction;

    public TenantLifecycleService(TenantRepository repository,
                                  @Qualifier("authTransactionManager") PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** 409 se a Empresa não estiver ACTIVE ou FAILED; 400 sem motivo (validado no DTO). */
    public Tenant suspend(UUID id, String reason, UUID changedBy) {
        return changeStatus(id, reason, tenant -> tenant.suspend(reason, changedBy));
    }

    /** 409 se não estiver SUSPENDED, ou se nunca foi provisionada. O motivo é opcional. */
    public Tenant reactivate(UUID id, String reason, UUID changedBy) {
        return changeStatus(id, reason, tenant -> tenant.reactivate(reason, changedBy));
    }

    /**
     * Lê, aplica a transição e grava, numa transação. O {@code UPDATE ... where version = ?} do
     * Hibernate não acha a linha se outra operação mudou a Empresa no meio (RN-10): a exceção sai no
     * commit, DENTRO do {@code execute}, e vira 409. A auditoria vem depois do commit: só registra o
     * que de fato foi gravado.
     */
    private Tenant changeStatus(UUID id, String reason, Consumer<Tenant> transition) {
        Change change;
        try {
            change = transaction.execute(status -> {
                Tenant tenant = repository.findById(id).orElseThrow(TenantNotFoundException::new);
                TenantStatus from = tenant.getStatus();
                transition.accept(tenant);
                return new Change(tenant, from);
            });
        } catch (OptimisticLockingFailureException e) {
            throw TenantStatusConflictException.concurrentChange(e);
        }
        TenantAudit.transition(change.tenant(), change.from(), change.tenant().getStatus(), reason);
        return change.tenant();
    }

    private record Change(Tenant tenant, TenantStatus from) {
    }
}
