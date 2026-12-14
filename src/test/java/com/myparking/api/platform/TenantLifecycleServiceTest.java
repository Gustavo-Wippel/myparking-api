package com.myparking.api.platform;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A orquestração do ciclo de vida, sem banco: o repositório e o gerenciador de transações são
 * simulados. O travamento otimista de verdade (o {@code where version = ?}) foi verificado contra o
 * Postgres; aqui se prova o que o serviço faz quando o commit o denuncia.
 */
class TenantLifecycleServiceTest {

    private static final UUID ADMIN = UUID.randomUUID();

    private final TenantRepository repository = mock(TenantRepository.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final TenantLifecycleService service = new TenantLifecycleService(repository, transactionManager);

    private final UUID id = UUID.randomUUID();
    private final Tenant tenant = new Tenant("centro", "Estacionamento Centro", "11222333000181",
            "localhost", 5433, "parking_centro", "parking_centro_user", ADMIN);

    @BeforeEach
    void setUp() {
        tenant.activate(new byte[] {1});
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(repository.findById(id)).thenReturn(Optional.of(tenant));
    }

    @Test
    void suspendsInsideATransaction() {
        Tenant result = service.suspend(id, "Fatura em atraso", ADMIN);

        assertThat(result.getStatus()).isEqualTo(TenantStatus.SUSPENDED);
        verify(transactionManager).commit(any(TransactionStatus.class));
    }

    @Test
    void aStaleVersionAtCommitBecomesAStatusConflict() {
        // Outra operação mudou a Empresa entre a leitura e a gravação: o UPDATE não acha a versão lida.
        doThrow(new ObjectOptimisticLockingFailureException(Tenant.class, id))
                .when(transactionManager).commit(any(TransactionStatus.class));

        assertThatThrownBy(() -> service.suspend(id, "Fatura em atraso", ADMIN))
                .isInstanceOfSatisfying(TenantStatusConflictException.class, ex -> {
                    assertThat(ex.getCode()).isEqualTo("TENANT_STATUS_CONFLICT");
                    assertThat(ex.getMessage()).contains("alterada por outra operação");
                });
    }

    @Test
    void aTransitionOutsideTheDiagramRollsBack() {
        assertThatThrownBy(() -> service.reactivate(id, null, ADMIN)).isInstanceOf(TenantStatusConflictException.class);

        verify(transactionManager).rollback(any(TransactionStatus.class));
        verify(transactionManager, never()).commit(any(TransactionStatus.class));
    }

    @Test
    void anUnknownIdIsNotFound() {
        UUID unknown = UUID.randomUUID();
        when(repository.findById(unknown)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.suspend(unknown, "x", ADMIN)).isInstanceOf(TenantNotFoundException.class);
    }
}
