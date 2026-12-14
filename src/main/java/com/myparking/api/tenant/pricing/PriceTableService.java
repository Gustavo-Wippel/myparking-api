package com.myparking.api.tenant.pricing;

import com.myparking.api.tenancy.TenantTransactional;
import com.myparking.api.tenant.pricing.dto.PriceTableRequest;
import com.myparking.api.tenant.unit.Unit;
import com.myparking.api.tenant.unit.UnitNotFoundException;
import com.myparking.api.tenant.unit.UnitRepository;
import com.myparking.api.tenant.unit.UnitScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;

/**
 * A Tabela de preços versionada de cada Unidade (RF-04, RF-05, RN-10, ADR 0008; plano 002, T3.2).
 * Mudar a Tabela é sempre gravar uma versão nova; nada aqui altera uma versão existente.
 */
@Service
public class PriceTableService {

    private static final Logger log = LoggerFactory.getLogger(PriceTableService.class);

    private final UnitRepository units;
    private final PriceTableVersionRepository versions;
    private final Clock clock;
    private final UnitScope scope;

    public PriceTableService(UnitRepository units, PriceTableVersionRepository versions, Clock clock,
                             UnitScope scope) {
        this.scope = scope;
        this.units = units;
        this.versions = versions;
        this.clock = clock;
    }

    /** Uma versão nova, vigente a partir de agora. {@code 404} se a Unidade não existe. */
    @TenantTransactional
    public PriceTableVersion replace(long unitId, PriceTableRequest request) {
        Unit unit = units.findById(unitId).orElseThrow(UnitNotFoundException::new);
        PriceTableVersion version = versions.save(new PriceTableVersion(unit,
                request.car().toRates(), request.motorcycle().toRates(), clock.instant()));
        log.atInfo().addKeyValue("unitId", unitId).addKeyValue("priceTableVersionId", version.getId())
                .log("Tabela de preços da Unidade {}: versão {}", unitId, version.getId());
        return version;
    }

    /**
     * A versão vigente. Primeiro a Unidade, para distinguir os dois {@code 404}: "essa Unidade não
     * existe" e "ela existe, mas ainda não tem Tabela".
     */
    @TenantTransactional(readOnly = true)
    public PriceTableVersion current(long unitId) {
        if (!units.existsById(unitId) || !scope.reaches(unitId)) {
            throw new UnitNotFoundException(); // a alheia do Operador, como a inexistente (RN-15)
        }
        return versions.findFirstByUnit_IdOrderByValidFromDescIdDesc(unitId)
                .orElseThrow(PriceTableNotFoundException::new);
    }
}
