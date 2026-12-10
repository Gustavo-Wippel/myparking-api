package com.myparking.api.tenant.stay;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface StayRepository extends JpaRepository<Stay, Long> {

    /** A primeira camada da RN-07: esta placa já tem Estadia em aberto nesta Unidade? */
    boolean existsByUnit_IdAndLicensePlateAndCheckOutAtIsNull(long unitId, LicensePlate licensePlate);

    /** As Estadias em aberto da Unidade, da mais antiga para a mais nova (RF-08); o id desempata. */
    List<Stay> findByUnit_IdAndCheckOutAtIsNullOrderByCheckInAtAscIdAsc(long unitId);
}
