package com.myparking.api.tenant.stay;

import com.myparking.api.shared.error.ApiException;
import com.myparking.api.shared.error.ConflictException;
import com.myparking.api.shared.persistence.ConstraintViolations;
import com.myparking.api.tenancy.TenantTransactional;
import com.myparking.api.tenant.pricing.PriceTableVersion;
import com.myparking.api.tenant.pricing.PriceTableVersionRepository;
import com.myparking.api.tenant.stay.dto.CheckInRequest;
import com.myparking.api.tenant.unit.Unit;
import com.myparking.api.tenant.unit.UnitCapacity;
import com.myparking.api.tenant.unit.UnitCapacityRepository;
import com.myparking.api.tenant.unit.UnitNotFoundException;
import com.myparking.api.tenant.unit.UnitRepository;
import com.myparking.api.tenant.unit.UnitScope;
import com.myparking.api.tenant.user.TenantUser;
import com.myparking.api.tenant.user.TenantUserRepository;
import com.myparking.api.shared.security.CurrentSession;
import org.hibernate.Hibernate;
import com.myparking.api.vehicle.VehicleCatalog;
import com.myparking.api.vehicle.VehicleType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Check-in, consultas e Checkout de Estadias (RF-06 a RF-09; plano 002, T4.2 a T4.4). Os logs levam
 * os ids da Unidade e da Estadia, nunca a placa (D27, LGPD).
 */
@Service
public class StayService {

    private static final Logger log = LoggerFactory.getLogger(StayService.class);

    /** O índice único parcial da V5: a segunda camada da RN-07. */
    private static final String OPEN_PLATE_INDEX = "ux_stay_open_plate";

    private final UnitRepository units;
    private final PriceTableVersionRepository priceTables;
    private final StayRepository stays;
    private final VehicleCatalog catalog;
    private final Clock clock;
    private final UnitScope scope;
    private final TenantUserRepository tenantUsers;
    private final UnitCapacityRepository capacities;

    public StayService(UnitRepository units, PriceTableVersionRepository priceTables, StayRepository stays,
                       VehicleCatalog catalog, Clock clock, UnitScope scope, TenantUserRepository tenantUsers,
                       UnitCapacityRepository capacities) {
        this.capacities = capacities;
        this.tenantUsers = tenantUsers;
        this.units = units;
        this.scope = scope;
        this.priceTables = priceTables;
        this.stays = stays;
        this.catalog = catalog;
        this.clock = clock;
    }

    /**
     * O Check-in. As checagens vão do erro do cliente ao estado da Unidade:
     * <ol>
     *   <li>a Unidade existe e está ao alcance de quem pede ({@code 404} nos dois casos, RN-15);</li>
     *   <li>marca e modelo estão no Catálogo ({@code 400}, RN-04); o tipo vem do modelo (RN-05);</li>
     *   <li>a Unidade tem Tabela de preços ({@code 409}, RN-02), e a vigente fica na Estadia (RN-09);</li>
     *   <li>a placa não tem Estadia em aberto nesta Unidade ({@code 409}, RN-07);</li>
     *   <li>a Unidade tem Vaga para o tipo, ou a Política de lotação permite passar ({@code 409 UNIT_FULL},
     *       análise 005, RN-02 e RN-03).</li>
     * </ol>
     *
     * <p>A checagem 4 é a PRIMEIRA camada da RN-07: "consulta, depois grava". Duas requisições
     * simultâneas podem passar juntas pela consulta (o experimento da T4.2 mostrou isso em 38 de 50
     * pares). A segunda camada é o índice único parcial {@code ux_stay_open_plate} (T4.3), traduzido
     * para o mesmo 409 em {@link #save}.
     */
    @TenantTransactional
    public Stay checkIn(long unitId, CheckInRequest request) {
        scope.require(unitId);
        Unit unit = units.findById(unitId).orElseThrow(UnitNotFoundException::new);
        VehicleCatalog.Entry vehicle = catalog.find(request.brand(), request.model())
                .orElseThrow(StayService::notInCatalog);
        PriceTableVersion priceTable = priceTables.findFirstByUnit_IdOrderByValidFromDescIdDesc(unitId)
                .orElseThrow(() -> new ConflictException("PRICE_TABLE_REQUIRED",
                        "A Unidade ainda não tem Tabela de preços."));
        LicensePlate plate = LicensePlate.of(request.licensePlate());
        if (stays.existsByUnit_IdAndLicensePlateAndCheckOutAtIsNull(unitId, plate)) {
            throw alreadyOpen(null);
        }
        occupySpot(unitId, vehicle.type());
        // Os nomes do Catálogo, e não os digitados: "fiat"/"argo" ficam "Fiat"/"Argo" (RN-06).
        Stay stay = save(new Stay(unit, priceTable, plate, vehicle.brand(), vehicle.model(),
                vehicle.type(), clock.instant(), sessionUser()));
        log.atInfo().addKeyValue("unitId", unitId).addKeyValue("stayId", stay.getId())
                .addKeyValue("priceTableVersionId", priceTable.getId())
                .log("Check-in: Estadia {} na Unidade {}", stay.getId(), unitId);
        return stay;
    }

    /** As Estadias em aberto da Unidade, da mais antiga para a mais nova (RF-08). */
    @TenantTransactional(readOnly = true)
    public List<Stay> listOpen(long unitId) {
        scope.require(unitId);
        if (!units.existsById(unitId)) {
            throw new UnitNotFoundException();
        }
        return stays.findByUnit_IdAndCheckOutAtIsNullOrderByCheckInAtAscIdAsc(unitId);
    }

    @TenantTransactional(readOnly = true)
    public Stay get(long stayId) {
        return stays.findWithPeopleById(stayId).filter(this::reachable).orElseThrow(StayNotFoundException::new);
    }

    /**
     * A Estadia de uma Unidade fora do alcance do Operador responde como uma inexistente ({@code 404
     * STAY_NOT_FOUND}, RN-15). No Checkout, a checagem vem logo depois da leitura com trava, antes de
     * qualquer regra do domínio: o Operador não descobre nem se a Estadia alheia já foi encerrada.
     */
    private boolean reachable(Stay stay) {
        return scope.restriction().map(units -> units.contains(stay.getUnit().getId())).orElse(true);
    }

    /**
     * O Checkout (RF-07, ADR 0010). A transação é curta de propósito, porque segura a trava da linha:
     * lê com {@code FOR UPDATE}, calcula em memória e grava. O UPDATE sai no commit (dirty checking).
     * <ul>
     *   <li>Estadia já encerrada, inclusive pelo outro de dois Checkouts simultâneos: {@code 409
     *       STAY_ALREADY_CLOSED}, decidido pelo domínio.</li>
     *   <li>Trava ocupada por mais de 3 s: {@code 409 STAY_BUSY} (D30), registrado em WARN pelo
     *       GlobalExceptionHandler.</li>
     *   <li>Relógio deste servidor atrás do relógio do Check-in: duração zero e WARN (RN-18).</li>
     * </ul>
     */
    @TenantTransactional
    public Stay checkOut(long stayId) {
        Stay stay;
        try {
            stay = stays.findByIdForCheckout(stayId).filter(this::reachable).orElseThrow(StayNotFoundException::new);
        } catch (PessimisticLockingFailureException e) {
            throw new ConflictException("STAY_BUSY", "A Estadia está em processamento; tente novamente.", e);
        }
        Instant now = clock.instant();
        boolean clockBehind = now.isBefore(stay.getCheckInAt());
        stay.checkOut(now, sessionUser());
        lockCapacity(stay.getUnit().getId(), stay.getVehicleType()).release();
        // A resposta mostra quem fez o Check-in: carregado aqui, dentro da transação (o open-in-view está
        // desligado), e não com join fetch na leitura com trava (que travaria a linha do tenant_user também).
        Hibernate.initialize(stay.getCheckInBy());
        if (clockBehind) {
            log.atWarn().addKeyValue("stayId", stayId)
                    .addKeyValue("behindBy", Duration.between(now, stay.getCheckInAt()))
                    .log("Checkout antes do Check-in (relógios diferentes): saída gravada igual à entrada");
        }
        log.atInfo().addKeyValue("unitId", stay.getUnit().getId()).addKeyValue("stayId", stayId)
                .addKeyValue("amount", stay.getAmount())
                .log("Checkout: Estadia {}, R$ {}", stayId, stay.getAmount());
        return stay;
    }

    /**
     * Ocupa uma Vaga do tipo (ADR 0023). A ordem importa:
     * <ol>
     *   <li>trava a linha (Unidade, tipo): outro Check-in do mesmo tipo nesta Unidade espera aqui, até o
     *       commit desta transação. É o que impede dois Check-ins de ocuparem juntos a última Vaga;</li>
     *   <li>SÓ DEPOIS lê a Política de lotação, numa consulta própria: uma edição da Unidade em andamento
     *       também trava estas linhas, então, passada a trava, a consulta vê a Política já gravada. A
     *       Unidade carregada no começo do Check-in podia estar velha.</li>
     * </ol>
     * Se o INSERT da Estadia falhar depois (a placa em aberto na corrida), o rollback desfaz a ocupação.
     */
    private void occupySpot(long unitId, VehicleType type) {
        UnitCapacity capacity = lockCapacity(unitId, type);
        capacity.occupy(units.isOverCapacityAllowed(unitId));
    }

    /**
     * A linha travada da Capacidade. Faltar é bug (o cadastro da Unidade cria as duas; a V10 criou as das
     * Unidades antigas): {@code 500}. Trava ocupada por mais de 3 s: {@code 409 UNIT_BUSY}, como o
     * {@code STAY_BUSY} do Checkout.
     */
    private UnitCapacity lockCapacity(long unitId, VehicleType type) {
        try {
            return capacities.findForUpdate(unitId, type).orElseThrow(() -> new IllegalStateException(
                    "A Unidade " + unitId + " não tem a linha de Capacidade de " + type));
        } catch (PessimisticLockingFailureException e) {
            throw new ConflictException("UNIT_BUSY", "A Unidade está em processamento; tente novamente.", e);
        }
    }

    /**
     * O cadastro, nesta Empresa, de quem está na Sessão (RN-17). Sempre existe: o login só abre a Sessão
     * de quem tem cadastro ativo, e o Admin ganha o dele ao entrar (T4.1). Faltar é bug: {@code 500}.
     */
    private TenantUser sessionUser() {
        UUID id = CurrentSession.userId()
                .orElseThrow(() -> new IllegalStateException("Check-in ou Checkout sem Sessão"));
        return tenantUsers.findById(id)
                .orElseThrow(() -> new IllegalStateException("O Usuário " + id + " não tem cadastro nesta Empresa"));
    }

    /**
     * {@code saveAndFlush}: o INSERT sai AGORA, dentro deste try (o mesmo padrão da Unidade, T2.1). Na
     * corrida, o INSERT da segunda requisição espera o da primeira terminar e falha com 23505 no índice
     * {@code ux_stay_open_plate}; a resposta é a mesma da consulta.
     */
    private Stay save(Stay stay) {
        try {
            return stays.saveAndFlush(stay);
        } catch (DataIntegrityViolationException e) {
            if (!OPEN_PLATE_INDEX.equals(ConstraintViolations.nameOf(e))) {
                throw e; // outra restrição: é bug, não corrida. Vira 500 no handler.
            }
            throw alreadyOpen(e);
        }
    }

    /** Sem a placa na mensagem: o GlobalExceptionHandler registra a mensagem do 409 em WARN (D27). */
    private static ConflictException alreadyOpen(Throwable cause) {
        return new ConflictException("STAY_ALREADY_OPEN", "Esta placa já tem uma Estadia em aberto nesta Unidade.",
                cause);
    }

    private static ApiException notInCatalog() {
        return new ApiException(HttpStatus.BAD_REQUEST, "VEHICLE_NOT_IN_CATALOG",
                "Marca e modelo não estão no Catálogo de veículos. Para um veículo fora do Catálogo, use o "
                        + "modelo \"Outro (carro)\" ou \"Outro (moto)\" da marca, ou a marca \"Outra\".");
    }
}
