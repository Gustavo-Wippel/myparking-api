package com.myparking.api.tenant.unit;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface UnitRepository extends JpaRepository<Unit, Long> {

    /**
     * A primeira camada do nome único (RN-16). {@code lower()} dos dois lados, o MESMO do índice
     * {@code ux_unit_name}: o {@code existsByNameIgnoreCase} gerado pelo Spring Data usaria
     * {@code upper()}, e para alguns caracteres (o "ß" alemão, por exemplo) maiúscula e minúscula
     * não são simétricas. Assim, a consulta e o índice concordam sempre sobre o que é "o mesmo nome".
     */
    @Query("select count(u) > 0 from Unit u where lower(u.name) = lower(:name)")
    boolean existsByNameIgnoringCase(@Param("name") String name);

    /**
     * A mesma regra na edição (T2.2): outra Unidade, que não esta, com o nome. Sem o {@code id <> :id},
     * renomear "Centro" para "CENTRO" conflitaria com ela mesma.
     */
    @Query("select count(u) > 0 from Unit u where lower(u.name) = lower(:name) and u.id <> :id")
    boolean existsByNameIgnoringCaseInAnotherUnit(@Param("name") String name, @Param("id") long id);

    List<Unit> findAllByOrderByNameAsc();

    /** As Unidades do Operador (RN-15), na mesma ordem da lista completa. */
    List<Unit> findAllByIdInOrderByNameAsc(Collection<Long> ids);

    /** Quantas destas Unidades existem: para recusar uma atribuição com uma Unidade inexistente. */
    long countByIdIn(Collection<Long> ids);

    /**
     * A Política de lotação lida na hora, numa consulta só dela (ADR 0023): é uma projeção escalar, então
     * vai ao banco mesmo com a Unidade já carregada na transação (o cache de primeiro nível do Hibernate
     * guarda entidades, não resultados de consulta). O Check-in a lê depois de travar a linha da Capacidade.
     */
    @Query("select u.overCapacityAllowed from Unit u where u.id = :id")
    boolean isOverCapacityAllowed(@Param("id") long id);
}
