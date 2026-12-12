package com.myparking.api.tenant.stay;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface StayRepository extends JpaRepository<Stay, Long> {

    /** A primeira camada da RN-07: esta placa já tem Estadia em aberto nesta Unidade? */
    boolean existsByUnit_IdAndLicensePlateAndCheckOutAtIsNull(long unitId, LicensePlate licensePlate);

    /** As Estadias em aberto da Unidade, da mais antiga para a mais nova (RF-08); o id desempata. */
    List<Stay> findByUnit_IdAndCheckOutAtIsNullOrderByCheckInAtAscIdAsc(long unitId);

    /**
     * A Estadia para o Checkout, com trava pessimista (ADR 0010): {@code SELECT ... FOR UPDATE} no
     * Postgres. Um segundo Checkout da mesma Estadia espera aqui até o primeiro terminar e então lê a
     * Estadia já encerrada.
     *
     * <p>A espera tem limite de 3 segundos (D30). Estourou, o Postgres responde 55P03
     * ({@code lock_not_available}), que o Spring entrega como {@code PessimisticLockingFailureException}.
     *
     * <p>Sem {@code join fetch} da versão da Tabela de propósito: no Postgres, um {@code FOR UPDATE} com
     * JOIN travaria também a linha da versão, e Checkouts de Estadias diferentes da mesma versão
     * passariam a esperar uns pelos outros.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "3000"))
    @Query("select s from Stay s where s.id = :id")
    Optional<Stay> findByIdForCheckout(@Param("id") long id);
}
