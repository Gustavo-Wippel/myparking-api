package com.myparking.api.tenant.pricing;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface PriceTableVersionRepository extends JpaRepository<PriceTableVersion, Long> {

    /**
     * A versão vigente: a mais recente da Unidade, com o id desempatando duas versões do mesmo segundo
     * (decisão 1A da T3.2). Mesma ordem do índice {@code ix_price_table_version_current}.
     *
     * <p>{@code Unit_Id}: o Spring Data navega até {@code unit.id}, e o Hibernate usa a própria coluna
     * {@code unit_id}, sem JOIN com a tabela {@code unit}.
     */
    Optional<PriceTableVersion> findFirstByUnit_IdOrderByValidFromDescIdDesc(long unitId);
}
