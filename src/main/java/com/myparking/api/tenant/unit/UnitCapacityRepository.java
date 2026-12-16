package com.myparking.api.tenant.unit;

import com.myparking.api.vehicle.VehicleType;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** As linhas de Capacidade e Ocupação (ADR 0023). Toda mudança passa por uma das consultas que travam. */
public interface UnitCapacityRepository extends JpaRepository<UnitCapacity, UnitCapacity.Key> {

    /**
     * A linha de um tipo, travada ({@code SELECT ... FOR UPDATE}) até o fim da transação: o Check-in e o
     * Checkout. Outro Check-in da mesma Unidade e do mesmo tipo espera aqui; o de outro tipo, ou de outra
     * Unidade, não (a trava é da linha). Mesma espera máxima do Checkout: 3 s, depois
     * {@code PessimisticLockingFailureException} (409).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "3000"))
    @Query("select c from UnitCapacity c where c.id.unitId = :unitId and c.id.vehicleType = :type")
    Optional<UnitCapacity> findForUpdate(@Param("unitId") long unitId, @Param("type") VehicleType type);

    /**
     * As duas linhas da Unidade, travadas, para a edição da Capacidade: sem a trava, a edição leria uma
     * Ocupação velha enquanto um Check-in ocupa a última Vaga. Sempre na mesma ordem (CAR, MOTORCYCLE):
     * duas transações que travam as mesmas linhas na mesma ordem não fazem deadlock.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "3000"))
    @Query("select c from UnitCapacity c where c.id.unitId = :unitId order by c.id.vehicleType")
    List<UnitCapacity> findAllForUpdate(@Param("unitId") long unitId);

    /** Sem trava: a leitura para a resposta da Unidade. */
    @Query("select c from UnitCapacity c where c.id.unitId = :unitId order by c.id.vehicleType")
    List<UnitCapacity> findAllByUnitId(@Param("unitId") long unitId);

    /** As linhas de várias Unidades de uma vez: a lista de Unidades, sem uma consulta por Unidade. */
    @Query("select c from UnitCapacity c where c.id.unitId in :unitIds")
    List<UnitCapacity> findAllByUnitIds(@Param("unitIds") Collection<Long> unitIds);

    /**
     * As Vagas de todas as Unidades (RF-08): UMA consulta, com a Unidade e as duas linhas de Capacidade
     * juntas (duas linhas por Unidade, agrupadas no service). Um {@code join} com {@code on}, sem
     * associação mapeada entre as entidades: a linha de Capacidade só guarda o id da Unidade.
     */
    @Query("""
            select new com.myparking.api.tenant.unit.UnitOccupancyRow(
                u.id, u.name, u.address, u.overCapacityAllowed, c.id.vehicleType, c.capacity, c.occupancy)
              from UnitCapacity c join Unit u on u.id = c.id.unitId
             order by u.name, u.id, c.id.vehicleType""")
    List<UnitOccupancyRow> findAllOccupancy();

    /** O mesmo, só para as Unidades do Operador (RN-07; RN-15 da análise 003). */
    @Query("""
            select new com.myparking.api.tenant.unit.UnitOccupancyRow(
                u.id, u.name, u.address, u.overCapacityAllowed, c.id.vehicleType, c.capacity, c.occupancy)
              from UnitCapacity c join Unit u on u.id = c.id.unitId
             where u.id in :unitIds
             order by u.name, u.id, c.id.vehicleType""")
    List<UnitOccupancyRow> findOccupancyByUnitIds(@Param("unitIds") Collection<Long> unitIds);
}
