package com.myparking.api.tenant.stay;

import com.myparking.api.shared.error.ApiException;
import com.myparking.api.shared.error.ConflictException;
import com.myparking.api.tenancy.TenantTransactional;
import com.myparking.api.tenant.pricing.PriceTableVersion;
import com.myparking.api.tenant.pricing.PriceTableVersionRepository;
import com.myparking.api.tenant.stay.dto.CheckInRequest;
import com.myparking.api.tenant.unit.Unit;
import com.myparking.api.tenant.unit.UnitNotFoundException;
import com.myparking.api.tenant.unit.UnitRepository;
import com.myparking.api.vehicle.VehicleCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.List;

/**
 * Check-in e consultas de Estadias (RF-06, RF-08, RF-09; plano 002, T4.2). Os logs levam os ids da
 * Unidade e da Estadia, nunca a placa (D27, LGPD).
 */
@Service
public class StayService {

    private static final Logger log = LoggerFactory.getLogger(StayService.class);

    private final UnitRepository units;
    private final PriceTableVersionRepository priceTables;
    private final StayRepository stays;
    private final VehicleCatalog catalog;
    private final Clock clock;

    public StayService(UnitRepository units, PriceTableVersionRepository priceTables, StayRepository stays,
                       VehicleCatalog catalog, Clock clock) {
        this.units = units;
        this.priceTables = priceTables;
        this.stays = stays;
        this.catalog = catalog;
        this.clock = clock;
    }

    /**
     * O Check-in. As checagens vão do erro do cliente ao estado da Unidade:
     * <ol>
     *   <li>a Unidade existe ({@code 404});</li>
     *   <li>marca e modelo estão no Catálogo ({@code 400}, RN-04); o tipo vem do modelo (RN-05);</li>
     *   <li>a Unidade tem Tabela de preços ({@code 409}, RN-02), e a vigente fica na Estadia (RN-09);</li>
     *   <li>a placa não tem Estadia em aberto nesta Unidade ({@code 409}, RN-07).</li>
     * </ol>
     *
     * <p>A checagem 4 é só a PRIMEIRA camada da RN-07: "consulta, depois grava". Duas requisições
     * simultâneas podem passar juntas pela consulta, antes de qualquer uma gravar. A segunda camada,
     * o índice único parcial, vem na T4.3, depois do experimento que mostra a corrida (P5).
     */
    @TenantTransactional
    public Stay checkIn(long unitId, CheckInRequest request) {
        Unit unit = units.findById(unitId).orElseThrow(UnitNotFoundException::new);
        VehicleCatalog.Entry vehicle = catalog.find(request.brand(), request.model())
                .orElseThrow(StayService::notInCatalog);
        PriceTableVersion priceTable = priceTables.findFirstByUnit_IdOrderByValidFromDescIdDesc(unitId)
                .orElseThrow(() -> new ConflictException("PRICE_TABLE_REQUIRED",
                        "A Unidade ainda não tem Tabela de preços."));
        LicensePlate plate = LicensePlate.of(request.licensePlate());
        if (stays.existsByUnit_IdAndLicensePlateAndCheckOutAtIsNull(unitId, plate)) {
            // Sem a placa na mensagem: o GlobalExceptionHandler registra a mensagem do 409 em WARN.
            throw new ConflictException("STAY_ALREADY_OPEN",
                    "Esta placa já tem uma Estadia em aberto nesta Unidade.");
        }
        // Os nomes do Catálogo, e não os digitados: "fiat"/"argo" ficam "Fiat"/"Argo" (RN-06).
        Stay stay = stays.save(new Stay(unit, priceTable, plate, vehicle.brand(), vehicle.model(),
                vehicle.type(), clock.instant()));
        log.atInfo().addKeyValue("unitId", unitId).addKeyValue("stayId", stay.getId())
                .addKeyValue("priceTableVersionId", priceTable.getId())
                .log("Check-in: Estadia {} na Unidade {}", stay.getId(), unitId);
        return stay;
    }

    /** As Estadias em aberto da Unidade, da mais antiga para a mais nova (RF-08). */
    @TenantTransactional(readOnly = true)
    public List<Stay> listOpen(long unitId) {
        if (!units.existsById(unitId)) {
            throw new UnitNotFoundException();
        }
        return stays.findByUnit_IdAndCheckOutAtIsNullOrderByCheckInAtAscIdAsc(unitId);
    }

    @TenantTransactional(readOnly = true)
    public Stay get(long stayId) {
        return stays.findById(stayId).orElseThrow(StayNotFoundException::new);
    }

    private static ApiException notInCatalog() {
        return new ApiException(HttpStatus.BAD_REQUEST, "VEHICLE_NOT_IN_CATALOG",
                "Marca e modelo não estão no Catálogo de veículos. Para um veículo fora do Catálogo, use o "
                        + "modelo \"Outro (carro)\" ou \"Outro (moto)\" da marca, ou a marca \"Outra\".");
    }
}
