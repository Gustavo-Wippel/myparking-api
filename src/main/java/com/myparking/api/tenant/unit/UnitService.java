package com.myparking.api.tenant.unit;

import com.myparking.api.shared.error.ConflictException;
import com.myparking.api.shared.persistence.ConstraintViolations;
import com.myparking.api.tenancy.TenantTransactional;
import com.myparking.api.tenant.unit.dto.CapacityRequest;
import com.myparking.api.tenant.unit.dto.UnitOccupancyResponse;
import com.myparking.api.tenant.unit.dto.UnitRequest;
import com.myparking.api.vehicle.VehicleType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Cadastro, consulta e edição de Unidades (RF-01 a RF-03; plano 002, T2.1 e T2.2). Tudo no banco da Empresa da
 * requisição: as transações são {@link TenantTransactional}, nunca o {@code @Transactional} sem
 * nome (que abriria a transação no autenticador).
 */
@Service
public class UnitService {

    private static final Logger log = LoggerFactory.getLogger(UnitService.class);

    static final String CODE_ALREADY_EXISTS = "UNIT_ALREADY_EXISTS";
    private static final String UNIQUE_NAME_INDEX = "ux_unit_name";

    private final UnitRepository repository;
    private final Clock clock;
    private final UnitScope scope;
    private final UnitCapacityRepository capacities;

    public UnitService(UnitRepository repository, Clock clock, UnitScope scope, UnitCapacityRepository capacities) {
        this.capacities = capacities;
        this.scope = scope;
        this.repository = repository;
        this.clock = clock;
    }

    /**
     * O nome único em duas camadas (RN-16, ADR 0010), como o slug da Empresa no plano 001:
     * <ol>
     *   <li>a consulta: o caso comum, com mensagem clara e sem tentar o INSERT;</li>
     *   <li>o índice {@code ux_unit_name}: duas requisições passaram juntas pela consulta, e o banco
     *       barrou a segunda. A violação vira o MESMO {@code 409}.</li>
     * </ol>
     */
    @TenantTransactional
    public UnitWithCapacity create(UnitRequest request) {
        String name = Unit.normalizeName(request.name());
        if (repository.existsByNameIgnoringCase(name)) {
            throw alreadyExists(name, null);
        }
        Unit draft = new Unit(name, request.address(), request.city(), request.state(), clock.instant());
        draft.changeOverCapacityPolicy(request.overCapacityAllowedOrDefault());
        Unit unit = save(draft);
        // As duas linhas nascem com a Unidade, na mesma transação (plano 005, T3.2): sem elas, o
        // Check-in não teria o que travar.
        CapacityRequest capacity = request.capacity();
        capacities.saveAll(List.of(
                new UnitCapacity(unit.getId(), VehicleType.CAR, capacity.car()),
                new UnitCapacity(unit.getId(), VehicleType.MOTORCYCLE, capacity.motorcycle())));
        log.atInfo().addKeyValue("unitId", unit.getId()).log("Unidade {} criada", unit.getId());
        return new UnitWithCapacity(unit, capacity.car(), capacity.motorcycle());
    }

    /**
     * Edição (RF-03, T2.2): substitui nome e endereço, com a mesma regra de nome único, ignorando a
     * própria Unidade. Renomear "Centro" para "CENTRO" passa nas duas camadas: a consulta exclui o
     * próprio id, e no índice a linha é a mesma, com o mesmo {@code lower(name)}.
     *
     * <p>Duas edições simultâneas: a última vence (D34, risco aceito: editar Unidade é raro).
     *
     * <p><b>A Capacidade (plano 005, T3.2):</b> as duas linhas são travadas ANTES de comparar com a
     * Ocupação. Sem a trava, a edição leria "7 ocupadas", um Check-in ocuparia a 8ª Vaga logo depois, e a
     * Capacidade 7 seria gravada com 8 carros no pátio. Com a trava, o Check-in espera esta edição
     * terminar (ou o contrário), e quem vem depois vê o número certo. A trava também segura a Política:
     * o Check-in a lê depois de travar a linha dele.
     */
    @TenantTransactional
    public UnitWithCapacity update(long id, UnitRequest request) {
        Unit unit = repository.findById(id).orElseThrow(UnitNotFoundException::new);
        String name = Unit.normalizeName(request.name());
        if (repository.existsByNameIgnoringCaseInAnotherUnit(name, id)) {
            throw alreadyExists(name, null);
        }
        Map<VehicleType, UnitCapacity> rows = byType(lockCapacities(id));
        CapacityRequest capacity = request.capacity();
        rows.get(VehicleType.CAR).changeCapacity(capacity.car());
        rows.get(VehicleType.MOTORCYCLE).changeCapacity(capacity.motorcycle());
        unit.update(name, request.address(), request.city(), request.state(), clock.instant());
        unit.changeOverCapacityPolicy(request.overCapacityAllowedOrDefault());
        save(unit); // o flush grava também as linhas de Capacidade (dirty checking)
        log.atInfo().addKeyValue("unitId", id).log("Unidade {} editada", id);
        return new UnitWithCapacity(unit, capacity.car(), capacity.motorcycle());
    }

    /** As duas linhas travadas; trava ocupada por mais de 3 s: {@code 409 UNIT_BUSY}, como no Check-in. */
    private List<UnitCapacity> lockCapacities(long unitId) {
        try {
            return capacities.findAllForUpdate(unitId);
        } catch (PessimisticLockingFailureException e) {
            throw new ConflictException("UNIT_BUSY", "A Unidade está em processamento; tente novamente.", e);
        }
    }

    private static Map<VehicleType, UnitCapacity> byType(Collection<UnitCapacity> rows) {
        Map<VehicleType, UnitCapacity> byType = rows.stream()
                .collect(Collectors.toMap(UnitCapacity::vehicleType, row -> row));
        if (byType.size() != VehicleType.values().length) {
            throw new IllegalStateException("Linhas de Capacidade faltando: " + byType.keySet());
        }
        return byType;
    }

    /**
     * {@code saveAndFlush}: o INSERT (ou o UPDATE) sai AGORA, dentro deste try. Com {@code save}, ele
     * poderia sair só no commit, já fora do método, e a violação escaparia da tradução abaixo.
     */
    private Unit save(Unit unit) {
        try {
            return repository.saveAndFlush(unit);
        } catch (DataIntegrityViolationException e) {
            if (!UNIQUE_NAME_INDEX.equals(ConstraintViolations.nameOf(e))) {
                throw e; // outra restrição: é bug, não duplicidade. Vira 500 no handler.
            }
            throw alreadyExists(unit.getName(), e);
        }
    }

    /**
     * As Unidades ao alcance de quem pede, por nome: todas, ou só as do Operador (RN-15). Sem nenhuma
     * atribuída, a lista vem vazia, sem consultar a tabela unit.
     */
    @TenantTransactional(readOnly = true)
    public List<UnitWithCapacity> list() {
        List<Unit> units = scope.restriction()
                .map(ids -> ids.isEmpty() ? List.<Unit>of() : repository.findAllByIdInOrderByNameAsc(ids))
                .orElseGet(repository::findAllByOrderByNameAsc);
        if (units.isEmpty()) {
            return List.of();
        }
        // Uma consulta para as Capacidades de TODAS as Unidades da lista, e não uma por Unidade (N+1).
        List<UnitCapacity> rows = capacities.findAllByUnitIds(units.stream().map(Unit::getId).toList());
        return units.stream().map(unit -> UnitWithCapacity.of(unit, rows)).toList();
    }

    /**
     * As Vagas de cada Unidade ao alcance (RF-08, RN-07): uma consulta (duas linhas por Unidade, uma por
     * tipo), agrupadas aqui na ordem do nome. Sem Unidade atribuída, o Operador recebe a lista vazia sem
     * consulta, como em {@link #list()}.
     */
    @TenantTransactional(readOnly = true)
    public List<UnitOccupancyResponse> occupancy() {
        List<UnitOccupancyRow> rows = scope.restriction()
                .map(ids -> ids.isEmpty() ? List.<UnitOccupancyRow>of() : capacities.findOccupancyByUnitIds(ids))
                .orElseGet(capacities::findAllOccupancy);
        // LinkedHashMap: mantém a ordem da consulta (nome da Unidade).
        Map<Long, List<UnitOccupancyRow>> byUnit = rows.stream()
                .collect(Collectors.groupingBy(UnitOccupancyRow::unitId, LinkedHashMap::new, Collectors.toList()));
        return byUnit.values().stream().map(UnitService::toOccupancy).toList();
    }

    private static UnitOccupancyResponse toOccupancy(List<UnitOccupancyRow> rows) {
        UnitOccupancyRow first = rows.getFirst();
        return new UnitOccupancyResponse(first.unitId(), first.name(), first.address(), first.overCapacityAllowed(),
                spotsOf(rows, VehicleType.CAR), spotsOf(rows, VehicleType.MOTORCYCLE));
    }

    private static UnitOccupancyResponse.Spots spotsOf(List<UnitOccupancyRow> rows, VehicleType type) {
        return rows.stream().filter(row -> row.vehicleType() == type).findFirst()
                .map(row -> UnitOccupancyResponse.Spots.of(row.capacity(), row.occupancy()))
                .orElseThrow(() -> new IllegalStateException(
                        "A Unidade " + rows.getFirst().unitId() + " não tem a linha de Capacidade de " + type));
    }

    /** A Unidade; {@code 404} se não existe OU se está fora do alcance do Operador (RN-15), com o mesmo corpo. */
    @TenantTransactional(readOnly = true)
    public UnitWithCapacity get(long id) {
        scope.require(id);
        Unit unit = repository.findById(id).orElseThrow(UnitNotFoundException::new);
        return UnitWithCapacity.of(unit, capacities.findAllByUnitId(id));
    }

    private static ConflictException alreadyExists(String name, Throwable cause) {
        return new ConflictException(CODE_ALREADY_EXISTS,
                "Já existe uma Unidade chamada \"" + name + "\" nesta Empresa.", cause);
    }
}
