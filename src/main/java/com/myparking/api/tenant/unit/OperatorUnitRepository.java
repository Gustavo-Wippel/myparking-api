package com.myparking.api.tenant.unit;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Set;
import java.util.UUID;

public interface OperatorUnitRepository extends JpaRepository<OperatorUnit, OperatorUnit.Key> {

    /** As Unidades do Operador: o escopo de cada requisição dele (pela chave primária, que começa no user_id). */
    @Query("select o.id.unitId from OperatorUnit o where o.id.userId = :userId")
    Set<Long> findUnitIdsByUserId(@Param("userId") UUID userId);

    /** Todas as atribuições, para a lista da equipe (uma consulta só). */
    @Query("select o from OperatorUnit o order by o.id.unitId")
    List<OperatorUnit> findAllOrdered();

    /** Apaga as atribuições do Operador: um DELETE só, sem carregar as linhas antes. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from OperatorUnit o where o.id.userId = :userId")
    int deleteByUserId(@Param("userId") UUID userId);
}
